package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.finanze.app.prefs.UserPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UserPrefsTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun pulisci() {
        context.getSharedPreferences("moneta_prefs", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun nuove() = UserPrefs(context.getSharedPreferences("moneta_prefs", Context.MODE_PRIVATE))

    @Test
    fun valoriDiDefault() {
        val p = nuove()
        assertEquals(300, p.lockTimeoutSeconds)
        assertEquals(5, p.undoSeconds)
        assertFalse(p.reducedMotion)
    }

    @Test
    fun timeoutFuoriDalleOpzioniLanciaEccezione() {
        val p = nuove()
        try {
            p.lockTimeoutSeconds = 600
            org.junit.Assert.fail("atteso IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(300, p.lockTimeoutSeconds)
    }

    @Test
    fun valoriPersistonoInUnaNuovaIstanza() {
        val p = nuove()
        p.lockTimeoutSeconds = 60
        p.undoSeconds = 10
        p.reducedMotion = true
        val q = nuove()
        assertEquals(60, q.lockTimeoutSeconds)
        assertEquals(10, q.undoSeconds)
        assertTrue(q.reducedMotion)
    }

    @Test
    fun fusoNascostoDiSerie() {
        val p = nuove()
        assertFalse(p.showTimeZone)
        p.showTimeZone = true
        assertTrue(nuove().showTimeZone)
    }

    @Test
    fun changesEmetteAdOgniModifica() {
        val p = nuove()
        val prima = p.changes.value
        p.reducedMotion = true
        assertTrue(p.changes.value != prima)
    }
}
