package it.finanze.app

import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.Kind
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonBalance
import it.finanze.app.draft.PersonOrAccount
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.label
import it.finanze.app.draft.planReceipt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Lo scontrino diviso: quanto esce dalla tasca, quante transazioni, chi ha un credito o un debito
class ReceiptPlanTest {
    private val nicola = PersonRef("acc-nicola", "Nicola")
    private val luca = PersonRef("acc-luca", "Luca")
    private val me = "acc-me"

    private fun draft(lines: List<DraftLine>, total: Long? = null) = Draft(
        id = "d1", place = "Bar", placeTagId = null, time = 0L, receiptTotalCents = total, lines = lines,
        categoryId = "cat", accountId = me, tagIds = emptyList(), uncertain = emptySet(), photoPath = null,
    )

    private fun line(text: String, cents: Long?, role: LineRole, vararg who: PersonRef, paidBy: PersonRef? = null,
                     shares: List<Int> = emptyList()) =
        DraftLine(text, cents, role, who.toList(), shares, paidBy)

    @Test
    fun esempioDellaSpec() {
        val plan = planReceipt(
            draft(listOf(
                line("Panino crudo", 450, LineRole.MINE),
                line("Acqua naturale", 100, LineRole.MINE),
                line("Spritz", 500, LineRole.OF_PERSON, nicola),
                line("Caffè", 120, LineRole.IGNORED, luca),
            )),
            me,
        )
        assertEquals(1050L, plan.outOfPocketCents)
        assertEquals(550L, plan.myTotalCents)
        assertEquals(2, plan.txs.size)
        val spesa = plan.txs[0]
        assertEquals(Kind.EXPENSE, spesa.kind)
        assertEquals(550L, spesa.amountCents)
        assertEquals(PersonOrAccount.Account(me), spesa.fromAccount)
        assertEquals("cat", spesa.categoryId)
        val giro = plan.txs[1]
        assertEquals(Kind.TRANSFER, giro.kind)
        assertEquals(500L, giro.amountCents)
        assertEquals(PersonOrAccount.Account("acc-nicola"), giro.toAccount)
        assertEquals(listOf(PersonBalance("Nicola", 500)), plan.people)
        assertEquals(
            listOf("Tu · Panino crudo, Acqua naturale · 5,50 €", "Nicola · Spritz · 5,00 €", "Luca · Caffè · 1,20 €"),
            plan.segments.map { it.label() },
        )
        assertEquals("Nicola → Credito 5,00 €", plan.people[0].label())
    }

    @Test
    fun pagatoDaNicola() {
        val plan = planReceipt(draft(listOf(line("Caffè", 120, LineRole.MINE, paidBy = nicola))), me)
        assertEquals(1, plan.txs.size)
        assertEquals(Kind.EXPENSE, plan.txs[0].kind)
        assertEquals(120L, plan.txs[0].amountCents)
        assertEquals(PersonOrAccount.Account("acc-nicola"), plan.txs[0].fromAccount)
        assertEquals(0L, plan.outOfPocketCents)
        assertEquals(listOf(PersonBalance("Nicola", -120)), plan.people)
        assertEquals("Nicola → Debito 1,20 €", plan.people[0].label())
    }

    @Test
    fun mettaATesta() {
        val plan = planReceipt(
            draft(listOf(line("Cena", 3000, LineRole.SPLIT, nicola, shares = listOf(1, 1)))), me,
        )
        assertEquals(2, plan.txs.size)
        assertEquals(Kind.EXPENSE, plan.txs[0].kind)
        assertEquals(1500L, plan.txs[0].amountCents)
        assertEquals(Kind.TRANSFER, plan.txs[1].kind)
        assertEquals(1500L, plan.txs[1].amountCents)
        assertEquals(3000L, plan.outOfPocketCents)
    }

    @Test
    fun terziArrotondatiAllUtente() {
        val a = PersonRef("acc-a", "A")
        val b = PersonRef("acc-b", "B")
        val plan = planReceipt(
            draft(listOf(line("Pizza", 1000, LineRole.SPLIT, a, b, shares = listOf(1, 1, 1)))), me,
        )
        assertEquals(334L, plan.myTotalCents)
        assertEquals(listOf(333L, 333L), plan.txs.filter { it.kind == Kind.TRANSFER }.map { it.amountCents })
        assertEquals(334L, plan.txs.first { it.kind == Kind.EXPENSE }.amountCents)
    }

    @Test
    fun offertaInNota() {
        val plan = planReceipt(
            draft(listOf(line("Panino", 450, LineRole.MINE), line("Acqua", 100, LineRole.OFFERED_BY, nicola))), me,
        )
        assertEquals(1, plan.txs.size)
        assertEquals(450L, plan.txs[0].amountCents)
        assertTrue(plan.txs[0].comment, plan.txs[0].comment.contains("offerto da Nicola: Acqua"))
        assertTrue(plan.people.isEmpty())
    }

    @Test
    fun descrizioneTroncata() {
        val righe = (1..40).map { line("Articolo numero $it", 100, LineRole.MINE) }
        val comment = planReceipt(draft(righe), me).txs[0].comment
        assertTrue(comment.length <= 255)
        assertTrue(comment, Regex("… \\+\\d+ righe$").containsMatchIn(comment))
    }

    @Test
    fun rigaSenzaImportoIncerta() {
        val plan = planReceipt(
            draft(listOf(line("Panino", 450, LineRole.MINE), line("Mancia", null, LineRole.MINE))), me,
        )
        assertEquals(450L, plan.myTotalCents)
        assertEquals(listOf(1), plan.uncertainLines)
    }

    @Test
    fun differenzaColTotale() {
        val righe = listOf(line("A", 1000, LineRole.MINE), line("B", 170, LineRole.MINE))
        assertEquals(30L, planReceipt(draft(righe, total = 1200), me).mismatchCents)
        assertNull(planReceipt(draft(righe, total = 1170), me).mismatchCents)
        assertNull(planReceipt(draft(righe), me).mismatchCents)
    }

    @Test
    fun personaNuova() {
        val marco = PersonRef(null, "Marco")
        val plan = planReceipt(draft(listOf(line("Birra", 400, LineRole.OF_PERSON, marco))), me)
        assertEquals(listOf("Marco"), plan.newPeople)
        assertEquals(PersonOrAccount.NewPerson("Marco"), plan.txs[0].toAccount)
    }
}
