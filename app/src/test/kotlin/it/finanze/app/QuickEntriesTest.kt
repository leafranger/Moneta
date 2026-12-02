package it.finanze.app

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.domain.QuickEntries
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickEntriesTest {
    private val zona = ZoneId.of("Europe/Rome")
    private val categorie = listOf(
        CategoryEntity("caffe", "", "Caffè", 3, false, 0),
        CategoryEntity("spesa", "", "Spesa", 3, false, 1),
        CategoryEntity("stip", "", "Stipendio", 2, false, 2),
    )
    private val tag = listOf(TagEntity("bar", "Bar Centrale", "g", false, 0), TagEntity("conad", "Conad", "g", false, 1))
    private val luoghi = setOf("bar", "conad")

    private fun build(
        history: List<it.finanze.app.data.local.TransactionEntity>,
        templates: List<TemplateEntity> = emptyList(),
        type: Int = 3, pinned: List<String> = emptyList(), noDirect: Set<String> = emptySet(), max: Int = 8,
    ) = QuickEntries.build(templates, history, categorie, tag, luoghi, type, 9, zona, pinned, noDirect, ADESSO, max)

    private fun template(amount: Long = 120) =
        TemplateEntity("1", 1, "Caffè", 3, "caffe", "c1", null, amount, "bar", "", null, null, null, false, 0)

    private val caffe = (1..4).map { tx("a$it", it, 9, "bar", 120) }
    private val spese = listOf(2310L, 2740L, 2500L).mapIndexed { i, a -> tx("s$i", i + 1, 18, "conad", a, cat = "spesa") }

    @Test fun importoFissoEDirectSave() {
        val e = build(caffe).single()
        assertEquals(120L, e.amountCents)
        assertTrue(e.directSave)
        assertEquals("Caffè", e.label)
        assertEquals("Bar Centrale", e.place)
        assertEquals("s:caffe|bar|c1||", e.key)
    }

    @Test fun importoVariabileConMediana() {
        val e = build(spese).single()
        assertNull(e.amountCents)
        assertEquals(2500L, e.typicalCents)
        assertFalse(e.directSave)
    }

    @Test fun dueOccorrenzeNonBastano() = assertTrue(build(caffe.take(2)).isEmpty())

    @Test fun templateUgualeNonSiDuplica() {
        val e = build(caffe, listOf(template())).single()
        assertEquals("t:1", e.key)
    }

    @Test fun fissataPerPrima() {
        val l = build(caffe + spese, pinned = listOf("s:spesa|conad|c1||"))
        assertEquals("s:spesa|conad|c1||", l.first().key)
        assertTrue(l.first().pinned)
    }

    @Test fun noDirectSave() {
        assertFalse(build(caffe, noDirect = setOf("s:caffe|bar|c1||")).single().directSave)
    }

    @Test fun filtraPerTipo() {
        val entrate = (1..4).map { tx("e$it", it, 9, "", 100000, type = 2, cat = "stip") }
        assertTrue(build(caffe + entrate, type = 3).none { it.type == 2 })
        assertEquals(listOf("s:stip||c1||"), build(caffe + entrate, type = 2).map { it.key })
    }

    @Test fun alMassimoMax() {
        assertEquals(1, build(caffe + spese, max = 1).size)
    }

    @Test fun articoloUgualeSenzaMaiuscoleFaUnaVoce() {
        val tè = (1..3).map { tx("t$it", it + 1, 9, "bar", comment = "Tè al limone") } + tx("t4", 1, 9, "bar", comment = "tè al limone ")
        val e = build(tè).single()
        assertEquals("tè al limone", e.label) // come l'ultima scrittura (la più recente, 1 giorno fa)
        assertEquals("tè al limone", e.item)
        assertEquals("s:caffe|bar|c1||" + QuickEntries.itemKey("Tè al limone"), e.key)
    }

    @Test fun chiaveArticoloStabileESenzaSeparatori() {
        val k = QuickEntries.itemKey("Pane, latte")
        assertEquals(12, k.length)
        assertTrue(k.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(k, QuickEntries.itemKey("  pane, LATTE "))
        assertEquals("", QuickEntries.itemKey(null))
        assertEquals("", QuickEntries.itemKey(" "))
        assertFalse(k == QuickEntries.itemKey("Pane"))
    }

    @Test fun articoloConVirgolaFissatoESenzaTocco() {
        val pane = (1..3).map { tx("p$it", it, 9, "bar", comment = "Pane, latte") }
        val chiave = build(pane).single().key
        assertFalse(chiave.contains(','))
        // Come le salvano le Impostazioni: testo separato da virgole
        val fissate = listOf("t:9", chiave).joinToString(",").split(',')
        val e = build(pane, pinned = fissate, noDirect = fissate.toSet()).single()
        assertTrue(e.pinned)
        assertFalse(e.directSave)
    }

    @Test fun articoliDiversiNegoziDiversiVociDistinte() {
        val monster = (1..3).map { tx("m$it", it, 9, "conad", comment = "Monster") }
        val caffè = (1..3).map { tx("c$it", it, 9, "bar", comment = "Caffè") }
        assertEquals(setOf("Monster", "Caffè"), build(monster + caffè).map { it.label }.toSet())
    }

    @Test fun stessiCategoriaELuogoArticoliDiversiNessunaVoce() {
        val l = (1..2).map { tx("a$it", it, 9, "bar", comment = "Caffè") } + (1..2).map { tx("b$it", it, 9, "bar", comment = "Cornetto") }
        assertTrue(build(l).isEmpty())
    }

    @Test fun senzaArticoloEtichettaCategoria() {
        assertEquals("Caffè", build(caffe).single().label)
        assertNull(build(caffe).single().item)
    }

    @Test fun trasferimentiConDestinazioniDiverseChiaviDiverse() {
        val a = (1..3).map { tx("x$it", it, 9, "", type = 4, dest = "c2") }
        val b = (1..3).map { tx("y$it", it, 9, "", type = 4, dest = "c3") }
        val chiavi = build(a + b, type = 4).map { it.key }
        assertEquals(2, chiavi.toSet().size)
    }

    @Test fun templateConArticolo() {
        val t = template().copy(comment = "Espresso — nota")
        val e = build(emptyList(), listOf(t)).single()
        assertEquals("Espresso", e.item)
        assertEquals("Espresso", e.label)
    }
}
