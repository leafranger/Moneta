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

class EngineValidateTest {
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar e caffè")),
        accounts = listOf(Named("1", "Contanti")),
        people = listOf(Named("50", "Nicolo"), Named("51", "Luca Rossi"), Named("52", "Luca Bianchi")),
        places = listOf(Named("70", "Bar Centrale")),
        tags = listOf(Named("80", "Colazione")),
        defaultAccountId = "1",
    )

    private fun out(vararg lines: EngineLine, categoryId: String? = "10") =
        EngineOutput(time = 1L, categoryId = categoryId, accountId = "1", lines = lines.toList())

    @Test
    fun idInventatoScartato() {
        val d = out(EngineLine("Caffè", 120), categoryId = "999").toDraft(catalog, "d", null)
        assertNull(d.categoryId)
        assertTrue(DraftField.CATEGORY in d.uncertain)
    }

    @Test
    fun idValidiMantenuti() {
        val d = EngineOutput(time = 1L, categoryId = "10", accountId = "1", placeTagId = "70", tagIds = listOf("80", "999"))
            .toDraft(catalog, "d", "p.jpg")
        assertEquals("10", d.categoryId)
        assertEquals("70", d.placeTagId)
        assertEquals(listOf("80"), d.tagIds)
        assertEquals("p.jpg", d.photoPath)
        assertFalse(DraftField.CATEGORY in d.uncertain)
    }

    @Test
    fun personaNuova() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "Marco"))))
            .toDraft(catalog, "d", null).lines.single()
        assertEquals(listOf(PersonRef(null, "Marco")), l.people)
        assertFalse(l.uncertain)
    }

    @Test
    fun nomeAmbiguo() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "luca"))))
            .toDraft(catalog, "d", null).lines.single()
        assertTrue(l.uncertain)
    }

    @Test
    fun accentiEMaiuscole() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(name = "nicolò"))))
            .toDraft(catalog, "d", null).lines.single()
        assertEquals(listOf(PersonRef("50", "Nicolo")), l.people)
    }

    @Test
    fun personaPerIdFuoriElencoDiventaNuovaSeHaNome() {
        val l = out(EngineLine("Vino", 1000, "OF_PERSON", people = listOf(EnginePerson(accountId = "999", name = "Marco"))))
            .toDraft(catalog, "d", null).lines.single()
        assertEquals(listOf(PersonRef(null, "Marco")), l.people)
    }

    @Test
    fun ruoloSconosciutoERigaIncerta() {
        val l = out(EngineLine("Caffè", 120, "BOH")).toDraft(catalog, "d", null).lines.single()
        assertEquals(LineRole.MINE, l.role)
        assertTrue(l.uncertain)
    }

    @Test
    fun quoteIncoerentiDiventanoUguali() {
        val l = out(EngineLine("Pizza", 3000, "SPLIT", people = listOf(EnginePerson(name = "Nicolo")), shares = listOf(1)))
            .toDraft(catalog, "d", null).lines.single()
        assertEquals(LineRole.SPLIT, l.role)
        assertEquals(listOf(1, 1), l.shares)
        assertTrue(l.uncertain)
    }

    @Test
    fun importoNegativoScartato() {
        val l = out(EngineLine("Caffè", -5)).toDraft(catalog, "d", null).lines.single()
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
}
