package it.finanze.app

import it.finanze.app.draft.BarSegment
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonBalance
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.ReceiptPlan
import it.finanze.app.draft.label
import it.finanze.app.ui.draft.DiaryLine
import it.finanze.app.ui.draft.DraftPhase
import it.finanze.app.ui.draft.DraftUi
import it.finanze.app.ui.draft.barTip
import it.finanze.app.ui.draft.confirmEnabled
import it.finanze.app.ui.draft.diaryVisible
import it.finanze.app.ui.draft.newPersonRef
import it.finanze.app.ui.draft.personLabel
import it.finanze.app.ui.insert.keepDraftList
import it.finanze.app.draft.Kind
import it.finanze.app.draft.PersonOrAccount
import it.finanze.app.draft.PlannedTx
import org.junit.Assert.assertNull
import it.finanze.app.ui.draft.mismatchText
import it.finanze.app.ui.draft.personParts
import it.finanze.app.ui.draft.roleChipText
import it.finanze.app.ui.draft.segmentWeights
import it.finanze.app.ui.draft.whenText
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DraftPresentationTest {

    private val nicola = PersonRef("p1", "Nicola")
    private val luca = PersonRef(null, "Luca")

    @Test
    fun segmentWeights_proporzionali() {
        val w = segmentWeights(listOf(550, 500, 120))
        assertEquals(3, w.size)
        assertEquals(550f / 1170f, w[0], 0.0001f)
        assertEquals(500f / 1170f, w[1], 0.0001f)
        assertEquals(120f / 1170f, w[2], 0.0001f)
        assertEquals(1f, w.sum(), 0.0001f)
    }

    @Test
    fun segmentWeights_minimoSeiPerCentoPerUnSegmentoVisibile() {
        val w = segmentWeights(listOf(10_000, 10, 30))
        assertEquals(0.06f, w[1], 0.0001f)
        assertEquals(0.06f, w[2], 0.0001f)
        assertEquals(0.88f, w[0], 0.0001f)
    }

    @Test
    fun segmentWeights_segmentoVuotoNonSiVede() {
        assertEquals(listOf(0f, 1f), segmentWeights(listOf(0, 700)))
        assertEquals(listOf(0f, 0f), segmentWeights(listOf(0, 0)))
        assertEquals(emptyList<Float>(), segmentWeights(emptyList()))
    }

    @Test
    fun diaryVisible_mostraLeUltimeTreRighe() {
        val diary = (1..5).map { DiaryLine("passo $it", running = it == 5) }
        assertEquals(listOf("passo 3", "passo 4", "passo 5"), diaryVisible(diary).map { it.text })
        assertEquals(listOf("passo 1"), diaryVisible(diary.take(1)).map { it.text })
    }

    @Test
    fun barTip_usaLEtichettaDelPianoTaleEQuale() {
        val segs = listOf(
            BarSegment("Tu", listOf("Panino", "Acqua"), 550, ignored = false),
            BarSegment("Nicola", listOf("Spritz"), 500, ignored = false),
        )
        assertEquals("Tu · Panino, Acqua · 5,50 €", barTip(segs, 0))
        assertEquals("Nicola · Spritz · 5,00 €", barTip(segs, 1))
        assertEquals(segs[1].label(), barTip(segs, 1))
        assertEquals("Tocca la barra per vedere di chi è ogni parte", barTip(segs, null))
    }

    @Test
    fun personParts_ricompongonoLEtichettaDelPiano() {
        val credito = PersonBalance("Nicola", 500)
        val debito = PersonBalance("Nicola", -120)
        assertEquals("Nicola" to "−5,00 € · ti deve 5,00 €", personParts(credito))
        assertEquals("Nicola" to "+1,20 € · gli devi 1,20 €", personParts(debito))
        assertEquals(debito.label(), personParts(debito).let { "${it.first} · ${it.second}" })
    }

    @Test
    fun roleChipText_nomiSenzaDi() {
        fun line(role: LineRole, people: List<PersonRef> = emptyList()) = DraftLine("x", 100, role, people)
        assertEquals("Mia", roleChipText(line(LineRole.MINE)))
        assertEquals("Nicola", roleChipText(line(LineRole.OF_PERSON, listOf(nicola))))
        assertEquals("Pagata da Nicola", roleChipText(line(LineRole.PAID_BY_PERSON, listOf(nicola))))
        assertEquals("Offerta da Nicola", roleChipText(line(LineRole.OFFERED_BY, listOf(nicola))))
        assertEquals("Luca (nuovo)", roleChipText(line(LineRole.IGNORED, listOf(luca))))
        assertEquals("Ignorata", roleChipText(line(LineRole.IGNORED)))
        assertEquals("Divisa · Nicola, Luca (nuovo)", roleChipText(line(LineRole.SPLIT, listOf(nicola, luca))))
        assertEquals("Pagata da Luca (nuovo)", roleChipText(line(LineRole.MINE).copy(role = LineRole.PAID_BY_PERSON, paidBy = luca)))
    }

    @Test
    fun personLabel_personaNuovaSegnata() {
        assertEquals("Nicola", personLabel(nicola))
        assertEquals("Luca (nuovo)", personLabel(luca))
    }

    @Test
    fun newPersonRef_nomeNuovoOPersonaGiaNota() {
        val note = listOf(nicola, luca)
        assertEquals(PersonRef(null, "Marco"), newPersonRef("  Marco ", note))
        // Lo stesso nome, senza maiuscole né accenti, è la persona che c'è già
        assertEquals(nicola, newPersonRef("nìcola", note))
        assertEquals(luca, newPersonRef("LUCA", note))
        assertNull(newPersonRef("   ", note))
    }

    @Test
    fun keepDraftList_siChiudeConUnaSolaBozza() {
        assertTrue(keepDraftList(open = true, count = 2))
        assertEquals(false, keepDraftList(open = true, count = 1))
        assertEquals(false, keepDraftList(open = true, count = 0))
        assertEquals(false, keepDraftList(open = false, count = 3))
    }

    @Test
    fun mismatchText_differenzaDalTotale() {
        assertEquals("Mancano 1,20 € al totale dello scontrino", mismatchText(120))
        assertEquals("Le righe superano il totale di 0,50 €", mismatchText(-50))
    }

    @Test
    fun whenText_giornoEOra() {
        val zone = ZoneId.of("Europe/Rome")
        fun ms(d: Int, h: Int, m: Int) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()
        val now = ms(5, 12, 0)
        assertEquals("oggi 9:38", whenText(ms(5, 9, 38), now, zone))
        assertEquals("ieri 21:05", whenText(ms(4, 21, 5), now, zone))
        assertEquals("1 dic 9:38", whenText(ms(1, 9, 38), now, zone))
    }

    @Test
    fun confermaSempreAttiva_ancheConCampiIncerti() {
        val draft = Draft(
            id = "d", place = null, placeTagId = null, time = null, receiptTotalCents = 1000,
            lines = listOf(DraftLine("Caffè", null, LineRole.MINE, uncertain = true)),
            categoryId = null, accountId = "a", tagIds = emptyList(),
            uncertain = DraftField.entries.toSet(), photoPath = null,
        )
        val tx = PlannedTx(Kind.EXPENSE, null, PersonOrAccount.Account("a"), null, 100, "", listOf(0))
        val plan = ReceiptPlan(listOf(tx), emptyList(), 0, 0, emptyList(), emptyList(), mismatchCents = 1000, uncertainLines = listOf(0))
        assertTrue(confirmEnabled(DraftUi(phase = DraftPhase.Ready, draft = draft, plan = plan)))
        assertEquals(false, confirmEnabled(DraftUi(phase = DraftPhase.Thinking)))
        // Niente da registrare: Conferma spenta
        assertEquals(false, confirmEnabled(DraftUi(phase = DraftPhase.Ready, draft = draft, plan = plan.copy(txs = emptyList()))))
    }
}
