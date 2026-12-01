package it.finanze.app

import it.finanze.app.ui.formatCents
import it.finanze.app.ui.formatLocal
import it.finanze.app.ui.formatTime
import org.junit.Assert.assertEquals
import org.junit.Test

// Importi e date come li legge una persona in Italia
class FormatTest {

    @Test
    fun importi() {
        assertEquals("12,34 €", formatCents(1234))
        assertEquals("0,05 €", formatCents(-5))
        assertEquals("−0,05 €", formatCents(-5, signed = true))
        assertEquals("+12,34 €", formatCents(1234, signed = true))
        assertEquals("1.234.567,89 €", formatCents(123456789))
        assertEquals("0,00 €", formatCents(0))
        assertEquals("1,00 USD", formatCents(100, "USD"))
    }

    @Test
    fun dataTransazioneConOffset() {
        // 1796047500 = 30/11/2026 14:05 UTC; offset +60 minuti
        assertEquals("30 nov 2026, 15:05", formatTime(1796047500, 60))
    }

    @Test
    fun dataLocaleRoma() {
        assertEquals("30 nov 2026, 15:05", formatLocal(1796047500))
    }
}
