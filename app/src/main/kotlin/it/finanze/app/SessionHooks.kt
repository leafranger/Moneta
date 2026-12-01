package it.finanze.app

import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Azioni da eseguire al blocco PRIMA che il database si chiuda (es. svuotare gli archivi di ViewModel
 * della sessione), così nessun ViewModel resta vivo a interrogare un database chiuso.
 * Le azioni girano su [dispatcher] (il thread principale in produzione: lì vivono i ViewModel).
 */
class SessionHooks(private val dispatcher: CoroutineContext = Dispatchers.Main.immediate) {

    private val azioni = CopyOnWriteArrayList<() -> Unit>()

    fun add(azione: () -> Unit) {
        azioni += azione
    }

    fun remove(azione: () -> Unit) {
        azioni -= azione
    }

    /** Esegue tutte le azioni registrate e ritorna solo quando sono finite. */
    suspend fun beforeClose() {
        withContext(dispatcher) { azioni.forEach { it() } }
    }
}
