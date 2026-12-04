package it.finanze.app

import it.finanze.app.update.NoteBlock
import it.finanze.app.update.Span
import it.finanze.app.update.parseNotes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import it.finanze.app.ui.updates.releaseTitle
import it.finanze.app.update.parseReleases
import java.time.ZoneId

class ReleaseNotesTest {

    @Test fun titoliElenchiEParagrafi() {
        assertEquals(
            listOf(
                NoteBlock.Heading(listOf(Span("Novità", false))),
                NoteBlock.Bullet(listOf(Span("Foto ", false), Span("offline", true))),
                NoteBlock.Bullet(listOf(Span("Icone", false))),
                NoteBlock.Paragraph(listOf(Span("testo", false))),
            ),
            parseNotes("### Novità\r\n- Foto **offline**\n\n* Icone\ntesto"),
        )
    }

    @Test fun titoloConDataItaliana() {
        val (nuova, vecchia) = parseReleases(RELEASES_JSON)
        assertEquals("0.3.1 · 10 dic 2026", releaseTitle(nuova, ZoneId.of("Europe/Rome")))
        assertEquals("0.3.0 · 4 dic 2026", releaseTitle(vecchia, ZoneId.of("Europe/Rome")))
        assertEquals("0.3.0", releaseTitle(vecchia.copy(publishedAt = null)))
    }

    @Test fun vuoto() {
        assertTrue(parseNotes("").isEmpty())
        assertTrue(parseNotes("\n  \n").isEmpty())
    }

    @Test fun grassettoNonChiusoRestaTesto() {
        assertEquals(listOf(NoteBlock.Paragraph(listOf(Span("a **b", false)))), parseNotes("a **b"))
    }

    @Test fun piuGrassettiNellaRiga() {
        assertEquals(
            listOf(NoteBlock.Bullet(listOf(Span("a", true), Span(" e ", false), Span("b", true)))),
            parseNotes("- **a** e **b**"),
        )
    }
}
