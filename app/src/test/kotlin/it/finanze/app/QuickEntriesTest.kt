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
        assertEquals("s:caffe|bar|c1", e.key)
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
        val l = build(caffe + spese, pinned = listOf("s:spesa|conad|c1"))
        assertEquals("s:spesa|conad|c1", l.first().key)
        assertTrue(l.first().pinned)
    }

    @Test fun noDirectSave() {
        assertFalse(build(caffe, noDirect = setOf("s:caffe|bar|c1")).single().directSave)
    }

    @Test fun filtraPerTipo() {
        val entrate = (1..4).map { tx("e$it", it, 9, "", 100000, type = 2, cat = "stip") }
        assertTrue(build(caffe + entrate, type = 3).none { it.type == 2 })
        assertEquals(listOf("s:stip||c1"), build(caffe + entrate, type = 2).map { it.key })
    }

    @Test fun alMassimoMax() {
        assertEquals(1, build(caffe + spese, max = 1).size)
    }
}
