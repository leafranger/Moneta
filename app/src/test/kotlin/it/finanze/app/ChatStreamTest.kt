package it.finanze.app

import it.finanze.app.draft.engine.ChatHandle
import it.finanze.app.draft.engine.GenerationTimeout
import it.finanze.app.draft.engine.streamChat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

// Modello sul telefono: una conversazione alla volta, mai un'attesa senza fine
class ChatStreamTest {
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Semaphore(1)
    private val events = Collections.synchronizedList(mutableListOf<String>())

    private open inner class FakeChat(private val name: String, private val pieces: List<String>?) : ChatHandle {
        override fun start(prompt: String, onText: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
            events += "$name start"
            // null: il motore non risponde mai, né con onDone né con onError
            pieces ?: return
            Thread {
                pieces.forEach(onText)
                onDone()
            }.start()
        }

        override fun cancel() {
            events += "$name cancel"
        }

        override fun tokenCount(): Int = 42

        override fun close() {
            events += "$name close"
        }
    }

    private fun stream(chat: ChatHandle, timeoutMs: Long = 2_000, tokens: (Int?) -> Unit = {}) =
        streamChat({ chat }, "prompt", gate, timeoutMs, cleanup, onFinished = tokens)

    private fun awaitIdle() = runBlocking { withTimeout(2_000) { gate.acquire(); gate.release() } }

    @Test
    fun rispostaCompletaEConversazioneChiusa() = runBlocking {
        var tokens: Int? = null
        assertEquals(listOf("a", "b"), stream(FakeChat("1", listOf("a", "b"))) { tokens = it }.toList())
        awaitIdle()
        assertEquals(listOf("1 start", "1 close"), events)
        assertEquals(42, tokens)
    }

    @Test
    fun senzaRispostaScadeIlTempoEInterrompe() = runBlocking {
        try {
            withTimeout(5_000) { stream(FakeChat("1", null), timeoutMs = 100).toList() }
            fail()
        } catch (e: GenerationTimeout) {
            // atteso
        }
        awaitIdle()
        assertEquals(listOf("1 start", "1 cancel", "1 close"), events)
    }

    @Test
    fun chiusuraLentaNonBloccaEDLaProssimaAspetta() = runBlocking {
        val release = CountDownLatch(1)
        val slow = object : FakeChat("1", listOf("a")) {
            override fun close() {
                release.await(5, TimeUnit.SECONDS)
                super.close()
            }
        }
        assertEquals(listOf("a"), withTimeout(1_000) { stream(slow).toList() })
        val second = Thread { runBlocking { stream(FakeChat("2", listOf("b"))).toList() } }.apply { start() }
        Thread.sleep(200)
        assertEquals(listOf("1 start"), events.toList())
        release.countDown()
        second.join(5_000)
        awaitIdle()
        assertEquals(listOf("1 start", "1 close", "2 start", "2 close"), events)
    }

    @Test
    fun avvioCheFallisceChiudeERilascia() = runBlocking {
        val broken = object : FakeChat("1", listOf()) {
            override fun start(prompt: String, onText: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
                throw IllegalStateException("sessione occupata")
            }
        }
        try {
            stream(broken).toList()
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("sessione occupata", e.message)
        }
        awaitIdle()
        assertTrue("1 close" in events)
    }

    @Test
    fun erroreDelMotoreArrivaAChiLegge() = runBlocking {
        val failing = object : FakeChat("1", listOf()) {
            override fun start(prompt: String, onText: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
                Thread { onText("x"); onError(IllegalStateException("GPU persa")) }.start()
            }
        }
        try {
            stream(failing).toList()
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("GPU persa", e.message)
        }
        awaitIdle()
        assertEquals(listOf("1 close"), events.filter { it != "1 start" && it != "1 cancel" }.distinct())
    }
}
