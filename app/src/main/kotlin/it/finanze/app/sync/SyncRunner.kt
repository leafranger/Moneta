package it.finanze.app.sync

import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.MetaKeys
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.coroutines.cancellation.CancellationException

/**
 * Un giro di sincronizzazione: prima l'invio della coda, poi il download se i dati sono vecchi.
 * I giri non si sovrappongono mai: [PushSync] non è rientrante (riprende le righe `processing`),
 * quindi ogni invio e ogni download passa da qui, uno alla volta.
 *
 * Lucchetto e stato appartengono a chi crea i runner (AppContainer), non al singolo runner: un
 * runner nuovo (es. dopo un cambio di token) aspetta il giro di quello vecchio.
 *
 * @param clock ora corrente in secondi Unix.
 * @param gate lucchetto condiviso da tutti i runner dello stesso database.
 * @param sharedState stato condiviso, mostrato dalla shell.
 */
class SyncRunner(
    private val push: PushSync,
    private val pull: PullSync,
    private val db: FinanzeDatabase,
    private val clock: () -> Long,
    private val gate: Mutex = Mutex(),
    private val sharedState: MutableStateFlow<SyncState> = MutableStateFlow(SyncState.Idle),
) {
    val state: StateFlow<SyncState> = sharedState.asStateFlow()

    /**
     * Un giro alla volta (Mutex). Invio se ci sono righe attive; poi download se [force] o se
     * l'ultimo ha più di [STALE_SECONDS] secondi. Token rifiutato o server irraggiungibile durante
     * l'invio fermano il giro; altrimenti vale l'esito del download, o Done se non era dovuto.
     */
    suspend fun run(force: Boolean): SyncState = gate.withLock {
        val before = sharedState.value
        sharedState.value = SyncState.Running
        try {
            val result = try {
                round(force)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Rete di sicurezza: es. database chiuso dal blocco tra invio e download
                SyncState.Error("Sincronizzazione interrotta (${e.javaClass.simpleName})")
            }
            sharedState.value = result
            result
        } finally {
            // Giro annullato (es. blocco): non resta "in corso", torna l'esito di prima
            if (sharedState.value == SyncState.Running) sharedState.value = before
        }
    }

    private suspend fun round(force: Boolean): SyncState {
        if (db.outboxDao().countActive() > 0) {
            val pushed = push.push()
            if (pushed is SyncState.TokenInvalid || pushed == SyncState.Offline) return pushed
        } else if (db.outboxDao().countProblems() == 0) {
            // Coda vuota e nessuna spesa ferma (es. l'ultima eliminata a mano): l'ultimo errore non vale più
            db.metadataDao().delete(MetaKeys.LAST_PUSH_ERROR)
        }
        val last = db.metadataDao().get(PullSync.KEY_LAST_PULL)?.toLongOrNull()
        val now = clock()
        return if (force || last == null || now - last > STALE_SECONDS) pull.pull() else SyncState.Done(now)
    }

    companion object {
        /** Dati più vecchi di così si riscaricano a ogni avvio. */
        const val STALE_SECONDS = 300L
    }
}
