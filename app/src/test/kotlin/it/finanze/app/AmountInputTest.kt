package it.finanze.app

import it.finanze.app.domain.AmountInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Logica del tastierino: cosa si vede e quanti centesimi rappresenta
class AmountInputTest {

    private fun digita(vararg tasti: Char) = tasti.fold(AmountInput()) { a, k -> a.press(k) }

    @Test
    fun interoConDecimali() {
        val a = digita('1', '2', ',', '5')
        assertEquals(1250L, a.cents)
        assertEquals("12,5", a.display)
    }

    @Test
    fun virgolaIniziale() {
        val a = digita(',')
        assertEquals("0,", a.display)
        assertEquals(0L, a.cents)
        assertTrue(a.isZero)
    }

    @Test
    fun secondaVirgolaIgnorata() = assertEquals("1,5", digita('1', ',', '5', ',').display)

    @Test
    fun terzoDecimaleIgnorato() {
        val a = digita('1', ',', '2', '3', '4')
        assertEquals("1,23", a.display)
        assertEquals(123L, a.cents)
    }

    @Test
    fun zeriInizialiCompressi() = assertEquals("7", digita('0', '0', '7').display)

    @Test
    fun oltreSetteCifreIntereIgnorato() =
        assertEquals("1.234.567", digita(*"12345678".toCharArray()).display)

    @Test
    fun backspaceSuVuotoResta() = assertEquals("", AmountInput().backspace().text)

    @Test
    fun backspaceTogliUltimo() = assertEquals("1", digita('1', '2').backspace().text)

    @Test
    fun separatoreMigliaia() = assertEquals("12.345", digita('1', '2', '3', '4', '5').display)

    @Test
    fun vuotoEZero() {
        assertTrue(AmountInput().isZero)
        assertEquals("0", AmountInput().display)
    }
}
