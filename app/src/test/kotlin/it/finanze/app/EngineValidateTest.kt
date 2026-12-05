package it.finanze.app

import it.finanze.app.draft.DraftField
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineLine
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.EnginePerson
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.lenientDecode
import it.finanze.app.draft.engine.toDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class EngineValidateTest {
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar e caffè")),
        accounts = listOf(Named("1", "Contanti")),
        people = listOf(Named("50", "Nicolo"), Named("51", "Luca Rossi"), Named("52", "Luca Bianchi")),
        places = listOf(Named("70", "Bar Centrale")),
        tags = listOf(Named("80", "Colazione")),
        defaultAccountId = "1",
    )

    private val fixedNow = LocalDateTime.of(2026, 7, 15, 12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun out(vararg lines: EngineLine, categoryId: String? = "10") =
        EngineOutput(date = "2026-07-15", categoryId = categoryId, accountId = "1", lines = lines.toList())

    @Test
    fun importiInEuroConvertitiDalCodice() {
        val cases = mapOf(
            "1,20" to 120L, "30" to 3000L, "30,5" to 3050L, "1.200,50" to 120050L, "1.200" to 120000L,
            "5.00" to 500L, "1205.50" to 120550L, "€ 2,5" to 250L, "12,00 €" to 1200L, "1,200.50" to 120050L,
        )
        for ((text, cents) in cases) {
            val l = out(EngineLine("Riga", amount = text)).toDraft(catalog, "d", null, fixedNow).lines.single()
            assertEquals(text, cents, l.amountCents)
            assertFalse(text, l.uncertain)
        }
    }

    @Test
    fun importoIllegibileORigaIncerta() {
        for (text in listOf("tanti", "-1,00", "")) {
            val l = out(EngineLine("Riga", amount = text)).toDraft(catalog, "d", null, fixedNow).lines.single()
            assertNull(text, l.amountCents)
            assertTrue(text, l.uncertain)
        }
    }

    @Test
    fun centesimiAncoraAccettatiEPrevalgono() {
        assertEquals(120L, out(EngineLine("Caffè", 120)).toDraft(catalog, "d", null, fixedNow).lines.single().amountCents)
        assertEquals(120L, out(EngineLine("Caffè", 120, amount = "9,99")).toDraft(catalog, "d", null, fixedNow).lines.single().amountCents)
    }

    @Test
    fun totaleInEuro() {
        assertEquals(1250L, EngineOutput(receiptTotal = "12,50").toDraft(catalog, "d", null, fixedNow).receiptTotalCents)
        val o = lenientDecode("""{"receiptTotal":"8","lines":[{"text":"Pizza","amount":"30","role":"SPLIT"}]}""")!!
        assertEquals(3000L, o.toDraft(catalog, "d", null, fixedNow).lines.single().amountCents)
        assertEquals(800L, o.toDraft(catalog, "d", null, fixedNow).receiptTotalCents)
    }

    @Test
    fun idInventatoScartato() {
        val d = out(EngineLine("Caffè", 120), categoryId = "999").toDraft(catalog, "d", null, fixedNow)
        assertNull(d.categoryId)
        assertTrue(DraftField.CATEGORY in d.uncertain)
    }

    @Test
    fun idValidiMantenuti() {
        val d = EngineOutput(date = "2026-07-15", categoryId = "10", accountId = "1", placeTagId = "70", tagIds = listOf("80", "999"))
            .toDraft(catalog, "d", "p.jpg", fixedNow)
        assertEquals("10", d.categoryId)
        assertEquals("70", d.placeTagId)
        assertEquals(listOf("80"), d.tagIds)
        assertEquals("p.jpg", d.photoPath)
        assertFalse(DraftField.CATEGORY in d.uncertain)
    }

    @Test
    fun personaNuova() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "Marco"))))
            .toDraft(catalog, "d", null, fixedNow).lines.single()
        assertEquals(listOf(PersonRef(null, "Marco")), l.people)
        assertFalse(l.uncertain)
    }

    @Test
    fun nomeAmbiguo() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "luca"))))
            .toDraft(catalog, "d", null, fixedNow).lines.single()
        assertTrue(l.uncertain)
    }

    @Test
    fun accentiEMaiuscole() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "nicolò"))))
            .toDraft(catalog, "d", null, fixedNow).lines.single()
        assertEquals(listOf(PersonRef("50", "Nicolo")), l.people)
    }

    @Test
    fun personaPerIdFuoriElencoDiventaNuovaSeHaNome() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(accountId = "999", name = "Marco"))))
            .toDraft(catalog, "d", null, fixedNow).lines.single()
        assertEquals(listOf(PersonRef(null, "Marco")), l.people)
    }

    @Test
    fun ruoloSconosciutoERigaIncerta() {
        val l = out(EngineLine("Caffè", 120, "BOH")).toDraft(catalog, "d", null, fixedNow).lines.single()
        assertEquals(LineRole.MINE, l.role)
        assertTrue(l.uncertain)
    }

    @Test
    fun quoteIncoerentiDiventanoUguali() {
        val l = out(EngineLine("Pizza", 3000, "SPLIT", people = listOf(EnginePerson(name = "Nicolo")), shares = listOf(1)))
            .toDraft(catalog, "d", null, fixedNow).lines.single()
        assertEquals(LineRole.SPLIT, l.role)
        assertEquals(listOf(1, 1), l.shares)
        assertTrue(l.uncertain)
    }

    @Test
    fun importoNegativoScartato() {
        val l = out(EngineLine("Caffè", -5)).toDraft(catalog, "d", null, fixedNow).lines.single()
        assertNull(l.amountCents)
        assertTrue(l.uncertain)
    }

    @Test
    fun jsonTroncato() {
        assertNull(lenientDecode("""{"lines":[{"text":"Caffè","amountCents":120}"""))
        assertNull(lenientDecode("niente json"))
    }

    @Test
    fun jsonConTestoAttornoECampiMancanti() {
        val o = lenientDecode("Ecco:\n```json\n{\"categoryId\":\"10\",\"lines\":[{\"text\":\"Caffè\",\"amountCents\":120}]}\n``` fatto")
        assertNotNull(o)
        assertEquals("10", o!!.categoryId)
        assertEquals(120L, o.lines.single().amountCents)
        assertEquals("MINE", o.lines.single().role)
    }

    private fun millis(y: Int, mo: Int, day: Int, h: Int, mi: Int) =
        LocalDateTime.of(y, mo, day, h, mi).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test
    fun dataEOraConvertiteDalCodice() {
        val d = EngineOutput(date = "2026-07-14", time = "08:30").toDraft(catalog, "d", null, fixedNow)
        assertEquals(millis(2026, 7, 14, 8, 30), d.time)
        assertFalse(DraftField.TIME in d.uncertain)
    }

    @Test
    fun soloDataSenzaOraUsaMezzogiornoOAdessoSeOggi() {
        assertEquals(millis(2026, 7, 14, 12, 0), EngineOutput(date = "2026-07-14").toDraft(catalog, "d", null, fixedNow).time)
        assertEquals(fixedNow, EngineOutput(date = "2026-07-15").toDraft(catalog, "d", null, fixedNow).time)
    }

    @Test
    fun dataLontanaOFuturaScartata() {
        for (date in listOf("2020-01-01", "2026-07-20", "ieri", "2026-13-45")) {
            val d = EngineOutput(date = date, time = "10:00").toDraft(catalog, "d", null, fixedNow)
            assertNull(date, d.time)
            assertTrue(date, DraftField.TIME in d.uncertain)
        }
    }

    @Test
    fun oraIllegibileDiventaIncerta() {
        val d = EngineOutput(date = "2026-07-14", time = "mattina").toDraft(catalog, "d", null, fixedNow)
        assertTrue(DraftField.TIME in d.uncertain)
    }
}
