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
    fun esempiNonUsanoIdPlausibili() {
        val p = buildPrompt(emptyList(), "", 0L, catalog)
        assertFalse(Regex("\"accountId\":\"\\d").containsMatchIn(p))
    }
}
