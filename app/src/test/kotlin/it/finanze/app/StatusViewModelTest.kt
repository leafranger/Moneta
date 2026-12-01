package it.finanze.app

import it.finanze.app.sync.SyncState
import it.finanze.app.ui.status.statusUi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// La schermata Stato spiega cosa succede con parole semplici
class StatusViewModelTest {

    @Test
    fun tokenRevocato() {
        val ui = statusUi(SyncState.TokenInvalid(), lastPull = null)
        assertEquals("Token non più valido: inseriscine uno nuovo", ui.message)
        assertTrue(ui.showReplaceToken)
    }

    @Test
    fun tokenRevocatoConMotivo() {
        val ui = statusUi(SyncState.TokenInvalid("codice 202001: token is invalid"), lastPull = null)
        assertEquals("Token non più valido: inseriscine uno nuovo (codice 202001: token is invalid)", ui.message)
    }

    @Test
    fun offlineConDatiLocali() {
        val ui = statusUi(SyncState.Offline, lastPull = 1796047500)
        assertEquals("Fuori casa o server spento: dati locali del 30 nov 2026, 15:05", ui.message)
        assertFalse(ui.showReplaceToken)
    }

    @Test
    fun offlineSenzaDati() {
        assertEquals(
            "Fuori casa o server spento: nessun dato scaricato",
            statusUi(SyncState.Offline, lastPull = null).message,
        )
    }

    @Test
    fun completato() {
        assertEquals("Aggiornato il 30 nov 2026, 15:05", statusUi(SyncState.Done(1796047500), null).message)
    }
}
