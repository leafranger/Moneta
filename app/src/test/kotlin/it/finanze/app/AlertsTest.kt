package it.finanze.app

import it.finanze.app.sync.SyncState
import it.finanze.app.ui.shell.Alert
import it.finanze.app.ui.shell.alertFor
import it.finanze.app.ui.shell.alertText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// La striscia di avviso compare solo per token rifiutato o movimenti da controllare
class AlertsTest {

    @Test
    fun tokenRifiutatoHaLaPrecedenza() {
        assertEquals(Alert.TokenRejected("x"), alertFor(SyncState.TokenInvalid("x"), errorCount = 3, conflictCount = 1))
    }

    @Test
    fun erroriEConflittiSiSommano() {
        assertEquals(Alert.SyncProblems(2), alertFor(SyncState.Done(1), errorCount = 2, conflictCount = 0))
        assertEquals(Alert.SyncProblems(3), alertFor(SyncState.Idle, errorCount = 1, conflictCount = 2))
    }

    @Test
    fun soloConflittiAvvisano() {
        assertEquals(Alert.SyncProblems(2), alertFor(SyncState.Idle, errorCount = 0, conflictCount = 2))
    }

    @Test
    fun offlineSenzaErroriNonAvvisa() {
        assertNull(alertFor(SyncState.Offline, errorCount = 0, conflictCount = 0))
    }

    @Test
    fun testiDellAvviso() {
        assertEquals("Il server ha rifiutato il token. Le spese restano qui." to "Rinnova", alertText(Alert.TokenRejected("")))
        assertEquals("1 movimento da controllare" to "Vedi", alertText(Alert.SyncProblems(1)))
        assertEquals("4 movimenti da controllare" to "Vedi", alertText(Alert.SyncProblems(4)))
    }
}
