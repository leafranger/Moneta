package it.finanze.app

import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonBalance
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.planReceipt
import it.finanze.app.ui.draft.addLine
import it.finanze.app.ui.draft.euroInput
import it.finanze.app.ui.draft.parseEuroCents
import it.finanze.app.ui.draft.removeLine
import it.finanze.app.ui.draft.withLine
import it.finanze.app.ui.draft.withPaidBy
import it.finanze.app.ui.draft.withReceiptTotal
import it.finanze.app.ui.draft.withShares
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

// Modifica della bozza: ogni cambio di riga o di quota rifà il piano
class DraftEditTest {
    private val nicola = PersonRef("p1", "Nicola")
    private val base = receiptDraft(nicola = nicola)

    @Test fun importoDellaRigaRicalcolaIlSaldo() {
        val d = base.withLine(2, "Spritz grande", 600)
        assertEquals(DraftLine("Spritz grande", 600, LineRole.OF_PERSON, people = listOf(nicola)), d.lines[2])
        val piano = planReceipt(d, "2")
        assertEquals(listOf(PersonBalance("Nicola", 600)), piano.people)
        assertEquals(550L, piano.myTotalCents)
    }

    @Test fun rigaModificataNonEPiuIncerta() {
        val incerta = base.copy(lines = base.lines.mapIndexed { i, l -> if (i == 0) l.copy(amountCents = null, uncertain = true) else l })
        assertEquals(listOf(0), planReceipt(incerta, "2").uncertainLines)
        val d = incerta.withLine(0, "Panino", 450)
        assertFalse(d.lines[0].uncertain)
        assertEquals(emptyList<Int>(), planReceipt(d, "2").uncertainLines)
    }

    @Test fun quotaCambiataRicalcola() {
        // Panino diviso a metà con Nicola: 2,25 a testa
        val diviso = base.copy(
            lines = base.lines.mapIndexed { i, l -> if (i == 0) l.copy(role = LineRole.SPLIT, people = listOf(nicola), shares = listOf(1, 1)) else l },
        )
        assertEquals(listOf(PersonBalance("Nicola", 725)), planReceipt(diviso, "2").people)
        // Due parti all'utente e una a Nicola: 3,00 e 1,50
        val d = diviso.withShares(0, listOf(2, 1))
        val piano = planReceipt(d, "2")
        assertEquals(listOf(PersonBalance("Nicola", 650)), piano.people)
        assertEquals(400L, piano.myTotalCents)
    }

    @Test fun importiConMigliaia() {
        assertEquals(123_450L, parseEuroCents("1.234,50"))
        assertEquals(123_400L, parseEuroCents("1.234"))
        assertEquals(550L, parseEuroCents("5.50"))
        assertEquals(550L, parseEuroCents("5,5"))
        assertEquals(100_000_000L, parseEuroCents("1.000.000"))
        assertNull(parseEuroCents("1,2,3"))
        assertNull(parseEuroCents(""))
        assertEquals("1234,50", euroInput(123_450))
        listOf(0L, 5L, 550L, 99_999L, 123_450L, 100_000_000L).forEach { assertEquals(it, parseEuroCents(euroInput(it))) }
    }

    @Test fun chiHaPagato() {
        val d = base.withPaidBy(0, nicola)
        assertEquals(nicola, d.lines[0].paidBy)
        assertNull(d.withPaidBy(0, null).lines[0].paidBy)
    }

    @Test fun totaleCorrettoTogliLAvviso() {
        // Il motore ha capito 12 €, le righe fanno 10,50 €: avviso finché non si corregge il totale
        val sbagliato = base.copy(receiptTotalCents = 1200, uncertain = setOf(DraftField.TOTAL, DraftField.PLACE))
        assertEquals(150L, planReceipt(sbagliato, "2").mismatchCents)
        val d = sbagliato.withReceiptTotal(1050)
        assertEquals(1050L, d.receiptTotalCents)
        assertEquals(setOf(DraftField.PLACE), d.uncertain)
        assertNull(planReceipt(d, "2").mismatchCents)
    }

    @Test fun totaleTolto() {
        val d = base.copy(receiptTotalCents = 1200).withReceiptTotal(null)
        assertNull(d.receiptTotalCents)
        assertNull(planReceipt(d, "2").mismatchCents)
    }

    @Test fun aggiuntaEdEliminazioneDiRighe() {
        val d = base.addLine()
        assertEquals(4, d.lines.size)
        assertEquals(DraftLine("", null, LineRole.MINE), d.lines[3])
        val senza = d.withLine(3, "Caffè", 120).removeLine(1)
        assertEquals(listOf("Panino", "Spritz", "Caffè"), senza.lines.map { it.text })
        assertEquals(570L, planReceipt(senza, "2").myTotalCents)
    }
}
