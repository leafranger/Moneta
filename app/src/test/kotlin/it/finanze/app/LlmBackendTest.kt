package it.finanze.app

import it.finanze.app.draft.engine.LlmBackend
import it.finanze.app.draft.engine.loadFirst
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

// Modello sul telefono: se la GPU non lo carica si passa al processore
class LlmBackendTest {
    private val both = listOf(LlmBackend.GPU, LlmBackend.CPU)

    @Test
    fun gpuSeSiCarica() {
        val tried = mutableListOf<LlmBackend>()
        assertEquals("motore" to LlmBackend.GPU, loadFirst(both) { tried += it; "motore" })
        assertEquals(listOf(LlmBackend.GPU), tried)
    }

    @Test
    fun processoreSeLaGpuFallisce() {
        val result = loadFirst(both) { if (it == LlmBackend.GPU) error("OpenCL assente") else "motore" }
        assertEquals("motore" to LlmBackend.CPU, result)
    }

    @Test
    fun libreriaNativaMancanteSullaGpuPassaAlProcessore() {
        val result = loadFirst(both) { if (it == LlmBackend.GPU) throw UnsatisfiedLinkError("libOpenCL.so") else "motore" }
        assertEquals("motore" to LlmBackend.CPU, result)
    }

    @Test(expected = IllegalArgumentException::class)
    fun ordineVuotoRifiutato() {
        loadFirst(emptyList()) { "motore" }
    }

    @Test
    fun nessunoSiCaricaErroreConEntrambi() {
        try {
            loadFirst(both) { error("niente $it") }
            fail()
        } catch (e: IllegalStateException) {
            assertEquals("niente CPU", e.message)
            assertEquals("niente GPU", e.suppressed.single().message)
        }
    }
}
