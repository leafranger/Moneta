package it.finanze.app

import it.finanze.app.security.AppLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Dopo 5 minuti in background serve di nuovo lo sblocco
class AppLockTest {

    private var ora = 0L
    private val lock = AppLock(clock = { ora })

    private fun minuti(m: Long) {
        ora += m * 60_000
    }

    @Test
    fun parteBloccato() = assertTrue(lock.locked.value)

    @Test
    fun sbloccoPoiBackgroundBreveResta() {
        lock.unlocked()
        lock.onBackground()
        minuti(4)
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun backgroundLungoBlocca() {
        lock.unlocked()
        lock.onBackground()
        minuti(6)
        lock.onForeground()
        assertTrue(lock.locked.value)
    }

    @Test
    fun foregroundSenzaBackgroundNonBlocca() {
        lock.unlocked()
        minuti(60)
        lock.onForeground()
        assertFalse(lock.locked.value)
    }

    @Test
    fun lockManuale() {
        lock.unlocked()
        lock.lock()
        assertTrue(lock.locked.value)
    }
}
