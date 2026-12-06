package it.finanze.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import it.finanze.app.SessionHooks
import it.finanze.app.ui.components.SaveSnackbarState

/**
 * Stato della shell che deve sopravvivere a rotazione, lingua o dimensione del testo, legato però
 * alla sessione sbloccata. Vive nell'archivio dell'activity.
 *
 * Tiene gli archivi di ViewModel per "posto" (la sessione, la pagina aperta): ogni posto ha una
 * chiave (il database aperto, l'istanza della pagina) e al cambio di chiave l'archivio precedente
 * viene svuotato, così dopo blocco e sblocco i ViewModel ripartono con il database nuovo.
 *
 * Con [session] gli archivi si svuotano anche al blocco, prima che il database si chiuda: in
 * background Compose può non smontare la shell fino al ritorno in primo piano.
 */
class ShellState(private val session: SessionHooks? = null) : ViewModel() {

    private val alBlocco: () -> Unit = ::closeSession

    init {
        session?.add(alBlocco)
    }

    private class Posto(val key: Any, val store: ViewModelStore)

    private val posti = mutableMapOf<String, Posto>()

    /** Pagina aperta sopra le schede; QuickEntry non è salvabile in un Bundle, per questo sta qui. */
    var overlay: Overlay? by mutableStateOf(null)

    /** Ultima versione annunciata con l'avviso di aggiornamento: una volta per versione finché il processo vive. */
    var updateToastShown: it.finanze.app.update.SemVer? = null

    /** Avviso di aggiornamento visibile ora (la versione annunciata). */
    var updateToast: it.finanze.app.update.SemVer? by mutableStateOf(null)

    /** Vero se si può sostituire la schermata senza perdere lavoro: nessuna pagina di inserimento, modifica o conflitto. */
    val atSafePoint: Boolean
        get() = when (overlay) {
            // Gallery è sicura: solo lettura. La pagina della persona può avere aperto il foglio Debito/Credito
            is Overlay.Amount, is Overlay.Edit, is Overlay.Conflict, is Overlay.Draft, is Overlay.Person, is Overlay.PersonEdit -> false
            else -> true
        }

    private var conferma: SaveSnackbarState? = null

    /** Archivio del [posto] per [key] (confronto per identità); una chiave nuova svuota il precedente. */
    fun storeFor(posto: String, key: Any): ViewModelStore {
        posti[posto]?.let { if (it.key === key) return it.store }
        posti.remove(posto)?.store?.clear()
        if (posto == SESSIONE) {
            // Sessione nuova: si riparte da Inserisci senza pagine né conferme della sessione prima
            overlay = null
            conferma = null
        }
        return ViewModelStore().also { posti[posto] = Posto(key, it) }
    }

    /**
     * Svuota l'archivio del [posto] se appartiene ancora a [key] (uscita vera, non un cambio di
     * configurazione). Una pagina che finisce l'animazione di uscita non tocca quella appena aperta.
     * Se [store] non è più fra quelli tenuti (svuotato dal blocco), si svuota comunque: un ViewModel
     * creato lì nel frattempo non deve restare vivo.
     */
    fun release(posto: String, key: Any, store: ViewModelStore? = null) {
        if (posti[posto]?.key === key) posti.remove(posto)?.store?.clear()
        if (store != null && posti.values.none { it.store === store }) store.clear()
    }

    /**
     * Blocco: svuota tutti gli archivi (sessione e pagina) e chiude pagine e conferme. Chi chiede
     * di nuovo un archivio ne riceve uno nuovo, legato al database del prossimo sblocco.
     */
    fun closeSession() {
        posti.values.forEach { it.store.clear() }
        posti.clear()
        overlay = null
        conferma = null
    }

    /** Conferma con "Annulla" condivisa; si ricrea solo se cambia la durata scelta. */
    fun snackbar(undoSeconds: Int): SaveSnackbarState =
        conferma?.takeIf { it.undoSeconds == undoSeconds } ?: SaveSnackbarState(undoSeconds).also { conferma = it }

    override fun onCleared() {
        session?.remove(alBlocco)
        posti.values.forEach { it.store.clear() }
        posti.clear()
    }

    companion object {
        const val SESSIONE = "sessione"
        const val PAGINA = "pagina"
    }
}
