package it.finanze.app

import it.finanze.app.ui.updates.checkedLabel
import it.finanze.app.ui.updates.metaLine
import it.finanze.app.ui.updates.visibleReleases
import it.finanze.app.update.AppRelease
import it.finanze.app.update.SemVer
import it.finanze.app.update.shouldAutoCheck
import it.finanze.app.update.toastFor
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePresentationTest {

    private val roma = ZoneId.of("Europe/Rome")
    private val adesso = ZonedDateTime.of(2026, 12, 4, 10, 0, 0, 0, roma).toEpochSecond()

    @Test fun controlloAutomaticoAlMassimoOgniOra() {
        assertTrue(shouldAutoCheck(now = adesso, lastCheck = 0))
        assertFalse(shouldAutoCheck(now = adesso, lastCheck = adesso - 3599))
        assertTrue(shouldAutoCheck(now = adesso, lastCheck = adesso - 3600))
    }

    @Test fun avvisoUnaVoltaPerVersione() {
        val v = SemVer(0, 3, 2)
        assertEquals(v, toastFor(available = v, alreadyShown = null, pageOpen = false))
        assertNull(toastFor(available = v, alreadyShown = v, pageOpen = false))
        assertNull(toastFor(available = v, alreadyShown = null, pageOpen = true))
        assertNull(toastFor(available = null, alreadyShown = null, pageOpen = false))
        assertEquals(SemVer(0, 3, 3), toastFor(available = SemVer(0, 3, 3), alreadyShown = v, pageOpen = false))
    }

    @Test fun ultimaPiuDieciVecchie() {
        val tante = (0..14).map { AppRelease(SemVer(0, 3, it), null, "", null) }.reversed()
        val viste = visibleReleases(tante)
        assertEquals(11, viste.size)
        assertEquals(SemVer(0, 3, 14), viste.first().version)
        assertEquals(SemVer(0, 3, 4), viste.last().version)
        assertEquals(2, visibleReleases(tante.take(2)).size)
    }

    @Test fun etichettaDelControllo() {
        assertEquals("oggi 09:12", checkedLabel(ZonedDateTime.of(2026, 12, 4, 9, 12, 0, 0, roma).toEpochSecond(), adesso, roma))
        assertEquals("ieri 18:40", checkedLabel(ZonedDateTime.of(2026, 12, 3, 18, 40, 0, 0, roma).toEpochSecond(), adesso, roma))
        assertEquals("28 nov 08:05", checkedLabel(ZonedDateTime.of(2026, 11, 28, 8, 5, 0, 0, roma).toEpochSecond(), adesso, roma))
    }

    @Test fun rigaRiassuntiva() {
        val oggi = LocalDate.of(2026, 12, 4)
        val nove = ZonedDateTime.of(2026, 12, 4, 9, 12, 0, 0, roma).toEpochSecond()
        assertEquals("Controllato oggi 09:12 · accesso fino al 3 dic 2027", metaLine(nove, LocalDate.of(2027, 12, 3), adesso, oggi, roma))
        assertEquals("Mai controllato", metaLine(null, null, adesso, oggi, roma))
        assertEquals("Controllato oggi 09:12", metaLine(nove, null, adesso, oggi, roma))
        assertEquals("Controllato oggi 09:12 · accesso scaduto il 3 dic 2026", metaLine(nove, LocalDate.of(2026, 12, 3), adesso, oggi, roma))
    }
}
