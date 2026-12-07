package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import it.finanze.app.domain.PeopleOrder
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
    fun dettaturaRicordaConsensoERipiego() {
        val p = nuove()
        assertFalse(p.dictationOnlineAccepted)
        assertFalse(p.onDeviceDictationFails)
        p.dictationOnlineAccepted = true
        p.onDeviceDictationFails = true
        val q = nuove()
        assertTrue(q.dictationOnlineAccepted)
        assertTrue(q.onDeviceDictationFails)
    }

    @Test
    fun giorniFoto() {
        val p = nuove()
        assertEquals(60, p.photoRetentionDays)
        p.photoRetentionDays = 0
        assertEquals(0, nuove().photoRetentionDays)
        context.getSharedPreferences("moneta_prefs", Context.MODE_PRIVATE).edit().putInt("photo_retention_days", 45).commit()
        assertEquals(60, nuove().photoRetentionDays)
        try {
            p.photoRetentionDays = 45
            org.junit.Assert.fail("atteso IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun fusoNascostoDiSerie() {
        val p = nuove()
        assertFalse(p.showTimeZone)
        p.showTimeZone = true
        assertTrue(nuove().showTimeZone)
    }

    @Test
    fun pcDiCasa() {
        val p = nuove()
        assertEquals(UserPrefs.ENGINE_PHONE, p.engine)
        assertEquals("", p.ollamaUrl)
        assertEquals("", p.ollamaModel)
        assertEquals("", p.ollamaHeaderName)
        assertFalse(p.ollamaVision)
        p.engine = UserPrefs.ENGINE_OLLAMA
        p.ollamaUrl = "https://dominio.it/ollama"
        p.ollamaModel = "qwen2.5vl:7b"
        p.ollamaHeaderName = "X-Accesso"
        p.ollamaVision = true
        val q = nuove()
        assertEquals(UserPrefs.ENGINE_OLLAMA, q.engine)
        assertEquals("https://dominio.it/ollama", q.ollamaUrl)
        assertEquals("qwen2.5vl:7b", q.ollamaModel)
        assertEquals("X-Accesso", q.ollamaHeaderName)
        assertTrue(q.ollamaVision)
    }

    @Test
    fun changesEmetteAdOgniModifica() {
        val p = nuove()
        val prima = p.changes.value
        p.reducedMotion = true
        assertTrue(p.changes.value != prima)
    }

    @Test
    fun nascondePariDiSerie() {
        val p = nuove()
        assertTrue(p.hideSettledPeople)
        p.hideSettledPeople = false
        assertFalse(p.hideSettledPeople)
        assertFalse(nuove().hideSettledPeople)
    }

    @Test
    fun ordineDellePersoneSiRicordaESiPartePerSaldo() {
        val p = nuove()
        assertEquals(PeopleOrder.BALANCE, p.peopleOrder)
        p.peopleOrder = PeopleOrder.ALPHA
        assertEquals(PeopleOrder.ALPHA, nuove().peopleOrder)
    }
}
