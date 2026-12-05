package it.finanze.app

import it.finanze.app.draft.LineRole
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.buildPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PromptTest {
    private val catalog = Catalog(
        categories = listOf(Named("c-77", "Bar e caffè")),
        accounts = listOf(Named("a-88", "Contanti")),
        people = listOf(Named("p-99", "Nicola")),
        places = listOf(Named("l-11", "Bar Centrale")),
        tags = listOf(Named("t-22", "Colazione")),
        defaultAccountId = "a-88",
    )

    @Test
    fun promptContieneRuoliElencoEDati() {
        val p = buildPrompt(listOf(OcrLine("Caffè 1,20", null)), "ho pagato io", 1_784_116_800_000L, catalog)
        LineRole.entries.forEach { assertTrue(it.name, it.name in p) }
        listOf("c-77", "a-88", "p-99", "l-11", "t-22", "Caffè 1,20", "ho pagato io").forEach { assertTrue(it, it in p) }
        assertFalse(p.contains("\$"))
        assertEquals(p.count { it == '{' }, p.count { it == '}' })
    }

    @Test
    fun esempiConPersoneFuoriElencoESenzaId() {
        val withUgo = catalog.copy(people = listOf(Named("p-99", "Ugo")))
        val p = buildPrompt(emptyList(), "", 0L, withUgo)
        assertFalse("ex-persona" in p)
        // Negli esempi le persone hanno solo il nome e non sono mai quelle dell'elenco
        assertEquals(1, Regex("\\bUgo\\b").findAll(p).count())
        assertFalse(Regex("\"people\":\\[\\{\"accountId\"").containsMatchIn(p.substringAfter("Esempi").substringBefore("Elenchi")))
    }

    @Test
    fun personeDegliEsempiSempreFuoriElencoAncheConTuttiINomiPresi() {
        val names = listOf("Ugo", "Ada", "Ivo", "Eva", "Teo", "Lia", "Ugo1", "Ada1")
        val crowded = catalog.copy(people = names.mapIndexed { i, n -> Named("p$i", n) })
        val p = buildPrompt(emptyList(), "", 0L, crowded)
        val examples = p.substringAfter("Esempi").substringBefore("Elenchi")
        val used = Regex("\"name\":\"([^\"]+)\"").findAll(examples).map { it.groupValues[1] }.toSet()
        assertEquals(2, used.size)
        assertTrue(used.none { it in names })
    }

    @Test
    fun importiInEuroComeScritti() {
        val p = buildPrompt(emptyList(), "", 0L, catalog)
        assertFalse("amountCents" in p)
        assertFalse("centesimi" in p)
        assertTrue("\"amount\":\"3,00\"" in p)
    }

    @Test
    fun schemaSenzaSegnapostoDaCopiare() {
        val p = buildPrompt(emptyList(), "", 0L, catalog)
        assertFalse("…" in p)
    }

    @Test
    fun elenchiDopoGliEsempi() {
        val p = buildPrompt(emptyList(), "", 0L, catalog)
        val firstExample = p.indexOf("{\"lines\":[{\"text\"")
        assertTrue(firstExample >= 0)
        assertTrue(p.indexOf("p-99") > firstExample)
        assertTrue(p.indexOf("c-77") > firstExample)
    }

    @Test
    fun esempiNonUsanoIdPlausibili() {
        val p = buildPrompt(emptyList(), "", 0L, catalog)
        assertFalse(Regex("\"accountId\":\"\\d").containsMatchIn(p))
    }
}
