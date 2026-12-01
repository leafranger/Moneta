package it.finanze.app.ui.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import it.finanze.app.ui.components.SaveSnackbarState

/**
 * Stato della shell che deve sopravvivere a rotazione, lingua o dimensione del testo, legato però
 * alla sessione sbloccata. Vive nell'archivio dell'activity.
 *
 * Tiene gli archivi di ViewModel per "posto" (la sessione, la pagina aperta): ogni posto ha una
 * chiave (il database aperto, l'istanza della pagina) e al cambio di chiave l'archivio precedente
 * viene svuotato, così dopo blocco e sblocco i ViewModel ripartono con il database nuovo.
 */
class ShellState : ViewModel() {

    private class Posto(val key: Any, val store: ViewModelStore)

    private val posti = mutableMapOf<String, Posto>()

    /** Pagina aperta sopra le schede; QuickEntry non è salvabile in un Bundle, per questo sta qui. */
    var overlay: Overlay? by mutableStateOf(null)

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
     */
    fun release(posto: String, key: Any) {
        if (posti[posto]?.key === key) posti.remove(posto)?.store?.clear()
    }

    /** Conferma con "Annulla" condivisa; si ricrea solo se cambia la durata scelta. */
    fun snackbar(undoSeconds: Int): SaveSnackbarState =
        conferma?.takeIf { it.undoSeconds == undoSeconds } ?: SaveSnackbarState(undoSeconds).also { conferma = it }

    override fun onCleared() {
        posti.values.forEach { it.store.clear() }
        posti.clear()
    }

    companion object {
        const val SESSIONE = "sessione"
        const val PAGINA = "pagina"
    }
}
