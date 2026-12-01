package it.finanze.app

import it.finanze.app.security.AppLock
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Dopo 5 minuti in background serve di nuovo lo sblocco
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class AppLockTest {

    private var ora = 0L
    private val lock = AppLock(clock = { ora })

    private fun secondi(s: Long) {
        ora += s * 1000
    }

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
    fun bloccoAnchePrimaDiTornare() = kotlinx.coroutines.test.runTest {
        // In background il blocco scatta dopo 5 minuti anche senza che l'utente torni:
        // così il database si chiude e il token esce dalla memoria
        val l = AppLock(clock = { ora }, scope = backgroundScope)
        l.unlocked()
        l.onBackground()
        testScheduler.advanceTimeBy(299_000)
        testScheduler.runCurrent()
        assertFalse(l.locked.value)
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        assertTrue(l.locked.value)
    }

    @Test
    fun ritornoAnnullaIlTimer() = kotlinx.coroutines.test.runTest {
        val l = AppLock(clock = { ora }, scope = backgroundScope)
        l.unlocked()
        l.onBackground()
        testScheduler.advanceTimeBy(60_000)
        l.onForeground()
        testScheduler.advanceTimeBy(200_000)
        // Il timer di background (scadenza a 300 s) è annullato; quello di inattività riparte da qui
        l.onUserActivity()
        testScheduler.advanceTimeBy(200_000)
        testScheduler.runCurrent()
        assertFalse(l.locked.value)
    }

    @Test
    fun dopoIlRitornoSenzaAttivitaBloccaAllaScadenza() = kotlinx.coroutines.test.runTest {
        val l = AppLock(clock = { ora }, timeoutMs = { 60_000 }, scope = backgroundScope)
        l.unlocked()
        l.onBackground()
        l.onForeground()
        testScheduler.advanceTimeBy(59_000)
        testScheduler.runCurrent()
        assertFalse(l.locked.value)
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        assertTrue(l.locked.value)
    }

    @Test
    fun inattivitaInPrimoPianoBlocca() = kotlinx.coroutines.test.runTest {
        val l = AppLock(clock = { ora }, timeoutMs = { 60_000 }, scope = backgroundScope)
        l.unlocked()
        testScheduler.advanceTimeBy(59_000)
        testScheduler.runCurrent()
        assertFalse(l.locked.value)
        testScheduler.advanceTimeBy(2_000)
        testScheduler.runCurrent()
        assertTrue(l.locked.value)
    }

    @Test
    fun attivitaRimandaIlBlocco() = kotlinx.coroutines.test.runTest {
        val l = AppLock(clock = { ora }, timeoutMs = { 60_000 }, scope = backgroundScope)
        l.unlocked()
        testScheduler.advanceTimeBy(50_000)
        l.onUserActivity()
        testScheduler.advanceTimeBy(50_000)
        testScheduler.runCurrent()
        assertFalse(l.locked.value)
        testScheduler.advanceTimeBy(11_000)
        testScheduler.runCurrent()
        assertTrue(l.locked.value)
    }

    @Test
    fun timeoutLettoOgniVolta() {
        var timeout = 300_000L
        val l = AppLock(clock = { ora }, timeoutMs = { timeout })
        timeout = 30_000L
        l.unlocked()
        l.onBackground()
        secondi(31)
        l.onForeground()
        assertTrue(l.locked.value)
    }

    @Test
    fun attivitaInBackgroundNonRiavviaIlTimerDiInattivita() = kotlinx.coroutines.test.runTest {
        val l = AppLock(clock = { ora }, timeoutMs = { 60_000 }, scope = backgroundScope)
        l.unlocked()
        l.onBackground()
        l.onUserActivity()
        testScheduler.advanceTimeBy(61_000)
        testScheduler.runCurrent()
        assertTrue(l.locked.value)
    }

    @Test
    fun lockManuale() {
        lock.unlocked()
        lock.lock()
        assertTrue(lock.locked.value)
    }
}
