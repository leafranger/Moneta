package it.finanze.app

import it.finanze.app.ui.updates.statusLine
import it.finanze.app.update.SemVer
import it.finanze.app.update.UpdateStatus
import it.finanze.app.update.UpdateUi
import it.finanze.app.update.parseReleases
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesScreenTest {

    private fun ui(status: UpdateStatus) = UpdateUi(SemVer(0, 3, 0), emptyList(), status, null, null, false, true)
    private val nuova = parseReleases(RELEASES_JSON).first()

    @Test fun righeDiStato() {
        assertEquals("Aggiornamenti non configurati in questa build", statusLine(ui(UpdateStatus.NotConfigured)))
        assertNull(statusLine(ui(UpdateStatus.UpToDate)))
        assertEquals("Disponibile la v0.3.1", statusLine(ui(UpdateStatus.Available(nuova))))
        assertEquals("Scarico la v0.3.1… 42%", statusLine(ui(UpdateStatus.Downloading(nuova, 0.42f))))
        assertEquals("La v0.3.1 è pronta da installare", statusLine(ui(UpdateStatus.Ready(nuova, File("x.apk")))))
        assertEquals("Sei offline", statusLine(ui(UpdateStatus.Error("Sei offline"))))
    }
}
