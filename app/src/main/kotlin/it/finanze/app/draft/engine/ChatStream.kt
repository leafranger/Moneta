package it.finanze.app.draft.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

/** Una conversazione del motore nativo, vista da [streamChat]: si avvia, si interrompe, si chiude. */
internal interface ChatHandle {
    /** Avvia la risposta; i pezzi arrivano in [onText], poi una sola volta [onDone] o [onError]. */
    fun start(prompt: String, onText: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit)
    fun cancel()
    fun tokenCount(): Int?
    fun close()
}

/** Il modello non ha finito la risposta in tempo. */
class GenerationTimeout(ms: Long) : Exception("Risposta interrotta: nessuna fine dopo ${ms} ms")

/**
 * La risposta di una conversazione aperta con [open], a pezzi:
 * - una conversazione alla volta ([gate]): la prossima si apre solo quando la precedente è chiusa;
 * - se entro [timeoutMs] non arriva né la fine né un errore, la risposta si interrompe con [GenerationTimeout];
 * - interruzione e chiusura girano in [cleanup], fuori da chi legge: se il motore si blocca a chiudere, il flusso
 *   finisce lo stesso e solo la richiesta successiva aspetta, fino al suo tempo limite;
 * - [onFinished] riceve i token della conversazione appena prima della chiusura.
 */
internal fun streamChat(
    open: () -> ChatHandle,
    prompt: String,
    gate: Semaphore,
    timeoutMs: Long,
    cleanup: CoroutineScope,
    onFinished: (Int?) -> Unit = {},
    log: (String, Throwable?) -> Unit = { _, _ -> },
): Flow<String> = callbackFlow {
    gate.acquire()
    val chat = try {
        open()
    } catch (t: Throwable) {
        gate.release()
        throw t
    }
    // ended: il flusso ha già un esito; nativeEnded: il motore ha detto da sé fine o errore
    val ended = AtomicBoolean(false)
    val nativeEnded = AtomicBoolean(false)
    val watchdog = launch {
        delay(timeoutMs)
        if (ended.compareAndSet(false, true)) {
            val timeout = GenerationTimeout(timeoutMs)
            log(timeout.message!!, null)
            close(timeout)
        }
    }
    log("Richiesta: prompt ${prompt.length} caratteri", null)
    try {
        chat.start(
            prompt,
            onText = { trySend(it) },
            onDone = {
                nativeEnded.set(true)
                if (ended.compareAndSet(false, true)) {
                    log("Risposta finita", null)
                    close()
                }
            },
            onError = { t ->
                nativeEnded.set(true)
                if (ended.compareAndSet(false, true)) {
                    log("Risposta interrotta", t)
                    close(t)
                }
            },
        )
    } catch (t: Throwable) {
        nativeEnded.set(true)
        ended.set(true)
        close(t)
    }
    awaitClose {
        watchdog.cancel()
        cleanup.launch {
            try {
                if (!nativeEnded.get()) runCatching { chat.cancel() }
                onFinished(runCatching { chat.tokenCount() }.getOrNull())
                runCatching { chat.close() }
            } finally {
                gate.release()
            }
        }
    }
}.buffer(Channel.UNLIMITED)
