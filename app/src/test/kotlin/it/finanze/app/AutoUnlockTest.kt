package it.finanze.app

import it.finanze.app.security.AutoUnlock
import org.junit.Test
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue

class AutoUnlockTest {
    @Test
    fun chiedeUnaSolaVoltaPerOgniBlocco() {
        val a = AutoUnlock()
        assertTrue(a.shouldPrompt(1))
        a.onPrompted(1)
        assertFalse(a.shouldPrompt(1))
        assertTrue(a.shouldPrompt(2))
    }
}
