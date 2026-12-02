package it.finanze.app.sync

import it.finanze.app.data.local.FinanzeDatabase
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
 * @param clock ora corrente in secondi Unix.
 */
class SyncRunner(
    private val push: PushSync,
    private val pull: PullSync,
    private val db: FinanzeDatabase,
    private val clock: () -> Long,
) {
    private val mutex = Mutex()
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    /**
     * Un giro alla volta (Mutex). Invio se ci sono righe attive; poi download se [force] o se
     * l'ultimo ha più di [STALE_SECONDS] secondi. Token rifiutato o server irraggiungibile durante
     * l'invio fermano il giro; altrimenti vale l'esito del download, o Done se non era dovuto.
     */
    suspend fun run(force: Boolean): SyncState = mutex.withLock {
        _state.value = SyncState.Running
        val result = try {
            round(force)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Rete di sicurezza: es. database chiuso dal blocco tra invio e download
            SyncState.Error("Sincronizzazione interrotta (${e.javaClass.simpleName})")
        }
        _state.value = result
        result
    }

    private suspend fun round(force: Boolean): SyncState {
        if (db.outboxDao().countActive() > 0) {
            val pushed = push.push()
            if (pushed is SyncState.TokenInvalid || pushed == SyncState.Offline) return pushed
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
