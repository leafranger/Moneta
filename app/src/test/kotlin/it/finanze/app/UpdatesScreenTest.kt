package it.finanze.app

import it.finanze.app.ui.updates.expiryLine
import it.finanze.app.ui.updates.statusLine
import it.finanze.app.update.SemVer
import it.finanze.app.update.UpdateStatus
import it.finanze.app.update.UpdateUi
import it.finanze.app.update.parseReleases
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdatesScreenTest {

    private fun ui(status: UpdateStatus) = UpdateUi(SemVer(0, 3, 0), emptyList(), status, null, null, false, true)
    private val nuova = parseReleases(RELEASES_JSON).first()

    @Test fun righeDiStato() {
        assertEquals("Aggiornamenti non configurati in questa build", statusLine(ui(UpdateStatus.NotConfigured)))
        assertEquals("È l'ultima versione", statusLine(ui(UpdateStatus.UpToDate)))
        assertEquals("Disponibile: 0.3.1", statusLine(ui(UpdateStatus.Available(nuova))))
        assertEquals("Scarico la 0.3.1… 42%", statusLine(ui(UpdateStatus.Downloading(nuova, 0.42f))))
        assertEquals("La 0.3.1 è pronta da installare", statusLine(ui(UpdateStatus.Ready(nuova, File("x.apk")))))
        assertEquals("Sei offline", statusLine(ui(UpdateStatus.Error("Sei offline"))))
    }

    @Test fun scadenzaDelToken() {
        val oggi = LocalDate.of(2026, 12, 4)
        assertEquals("Accesso a GitHub valido fino al 4 dicembre 2027", expiryLine(LocalDate.of(2027, 12, 4), oggi))
        assertEquals("Accesso a GitHub valido fino al 4 dicembre 2026", expiryLine(oggi, oggi))
        assertNull(expiryLine(null, oggi))
    }

    @Test fun tokenGiaScaduto() {
        assertEquals(
            "Accesso a GitHub scaduto il 3 dicembre 2026: installa a mano una versione con un token nuovo",
            expiryLine(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4)),
        )
    }
}
