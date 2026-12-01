package it.finanze.app.sync

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

/**
 * Tiene traccia delle sync in corso. Prima di chiudere o cancellare il database si chiama
 * [stopAndJoin]: annulla le sync e aspetta che siano davvero finite, così nessuna scrive su un
 * database chiuso. Dopo lo stop non parte nulla finché non si chiama [resume] (allo sblocco).
 */
class SyncJobs(private val scope: CoroutineScope) {

    private val guard = Any()
    private val running = mutableSetOf<Job>()
    private var stopped = false

    /** Avvia [block] se le sync sono permesse; restituisce null se l'app è bloccata. */
    fun launch(block: suspend () -> Unit): Job? = synchronized(guard) {
        if (stopped) return null
        val job = scope.launch { block() }
        running += job
        job.invokeOnCompletion { synchronized(guard) { running -= job } }
        job
    }

    suspend fun stopAndJoin() {
        val toStop = synchronized(guard) {
            stopped = true
            running.toList()
        }
        toStop.forEach { it.cancelAndJoin() }
    }

    fun resume() = synchronized(guard) { stopped = false }
}
