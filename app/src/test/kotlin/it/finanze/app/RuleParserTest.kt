package it.finanze.app

import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.RuleParser
import it.finanze.app.draft.engine.toDraft
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class RuleParserTest {
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar e caffè")),
        accounts = listOf(Named("1", "Carta"), Named("2", "Contanti")),
        people = listOf(Named("50", "Nicola")),
        places = emptyList(),
        tags = emptyList(),
        defaultAccountId = "1",
    )
    private val now = ZonedDateTime.of(2026, 7, 15, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun parse(phrase: String) = runBlocking {
        val events = RuleParser().run(null, phrase, now, catalog).toList()
        (events.last() as EngineEvent.Done).output.toDraft(catalog, "d", null, now)
    }

    @Test
    fun pizzaMetaATesta() {
        val d = parse("pizza con Nicola 30 €, ho pagato io, metà a testa")
        val l = d.lines.single()
        assertEquals(LineRole.SPLIT, l.role)
        assertEquals(3000L, l.amountCents)
        assertEquals(listOf(PersonRef("50", "Nicola")), l.people)
        assertEquals(listOf(1, 1), l.shares)
        assertEquals(null, l.paidBy)
    }

    @Test
    fun ieriCaffeContanti() {
        val d = parse("ieri caffè 1,20 contanti")
        val yesterday = ZonedDateTime.of(2026, 7, 14, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(yesterday, d.time)
        assertEquals("2", d.accountId)
        val l = d.lines.single()
        assertEquals(120L, l.amountCents)
        assertEquals(LineRole.MINE, l.role)
    }

    @Test
    fun senzaIndicazioniUsaContoAbitualeEOra() {
        val d = parse("panino 4,50")
        assertEquals("1", d.accountId)
        assertEquals(now, d.time)
        assertEquals(450L, d.lines.single().amountCents)
    }

    @Test
    fun pagatoDaNicola() {
        val l = parse("caffè 1,20 ha pagato Nicola").lines.single()
        assertEquals(LineRole.PAID_BY_PERSON, l.role)
        assertEquals(PersonRef("50", "Nicola"), l.people.single())
    }

    @Test
    fun senzaImportoNessunaRiga() {
        assertTrue(parse("caffè con Nicola").lines.isEmpty())
    }

    @Test
    fun oggiUsaOra() {
        val d = parse("oggi caffè 1 €")
        assertEquals(now, d.time)
        assertEquals(100L, d.lines.single().amountCents)
    }

    @Test
    fun importoConValutaBatteIlPrimoNumero() {
        val l = parse("2 caffè 1,20 €").lines.single()
        assertEquals(120L, l.amountCents)
        assertFalse(l.uncertain)
    }

    @Test
    fun piuNumeriSenzaValutaPrendeUltimoEIncerto() {
        val l = parse("2 caffè 1,20").lines.single()
        assertEquals(120L, l.amountCents)
        assertTrue(l.uncertain)
    }

    @Test
    fun migliaiaItaliane() {
        assertEquals(120050L, parse("cena 1.200,50 €").lines.single().amountCents)
        assertEquals(120000L, parse("rata 1.200 euro").lines.single().amountCents)
    }

    @Test
    fun decimaleNonTagliaLaDescrizione() {
        val l = parse("ieri 1,20 caffè").lines.single()
        assertEquals(120L, l.amountCents)
        assertEquals("Caffè", l.text)
    }
}
