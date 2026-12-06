package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.PERSON_ACCOUNT_CATEGORY
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.ui.amount.AmountChoices
import it.finanze.app.ui.amount.Option
import it.finanze.app.ui.amount.amountChoicesFlow
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.draft.draftFormActions
import it.finanze.app.ui.draft.draftFormUi
import it.finanze.app.ui.draft.withCategory
import it.finanze.app.ui.draft.withNewPlace
import it.finanze.app.ui.draft.withPlace
import java.time.ZoneId
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Modifica della bozza con il modulo dell'app: la bozza diventa lo stato del modulo e le azioni la trasformano
@RunWith(AndroidJUnit4::class)
class DraftFormTest {
    private val roma = ZoneId.of("Europe/Rome")
    private val caffe = CategoryNode("caffe", "Caffè", null, null, emptyList())
    private val scelte = AmountChoices(
        accounts = listOf(Option("a1", "PostePay"), Option("a2", "Cash")),
        tree = listOf(CategoryNode("cibo", "Cibo", null, null, listOf(caffe))),
    )

    /** Bozza modificata dalle azioni del modulo, come farebbe DraftViewModel.edit. */
    private class Bozza(var draft: Draft) {
        fun azioni(now: () -> Long = { 0L }, zone: ZoneId = ZoneId.of("Europe/Rome")) =
            draftFormActions(edit = { t -> draft = t(draft) }, onOpenCategory = {}, onOpenPlace = {}, now = now, zone = zone)
    }

    @Test fun oraConvertitaInSecondiEIndietro() {
        val bozza = Bozza(receiptDraft().copy(time = 1_733_400_000_000))
        assertEquals(1_733_400_000L, draftFormUi(bozza.draft, scelte).time)
        bozza.azioni().onTime(1_733_486_400)
        assertEquals(1_733_486_400_000L, bozza.draft.time)
        bozza.azioni().onTime(null)
        assertNull(bozza.draft.time)
    }

    @Test fun ieriAllaStessaOraDelTelefono() {
        // 6 dicembre 2026, 09:30 a Roma (in millisecondi)
        val adesso = 1_796_545_800_000L
        val bozza = Bozza(receiptDraft().copy(uncertain = setOf(DraftField.TIME)))
        bozza.azioni(now = { adesso }, zone = roma).onYesterday()
        assertEquals(adesso - 86_400_000L, bozza.draft.time)
        assertTrue(bozza.draft.uncertain.isEmpty())
    }

    @Test fun ieriAccesoSeLOraECadeIeri() {
        // 6 dicembre 2026, 09:30 a Roma (in millisecondi)
        val adesso = 1_796_545_800_000L
        fun ieri(time: Long?) = draftFormUi(receiptDraft().copy(time = time), scelte, now = { adesso }, zone = roma).yesterday
        val bozza = Bozza(receiptDraft())
        bozza.azioni(now = { adesso }, zone = roma).onYesterday()
        assertTrue(ieri(bozza.draft.time))
        val ora = 3_600_000L
        val minuto = 60_000L
        // 5 dicembre alle 23:50 e alle 00:10: sempre ieri
        assertTrue(ieri(adesso - 9 * ora - 40 * minuto))
        assertTrue(ieri(adesso - 33 * ora - 20 * minuto))
        // 6 dicembre alle 00:10: oggi
        assertFalse(ieri(adesso - 9 * ora - 20 * minuto))
        assertFalse(ieri(adesso))
        assertFalse(ieri(adesso - 2 * 86_400_000L))
        assertFalse(ieri(null))
    }

    @Test fun categoriaDellElencoConNome() {
        val ui = draftFormUi(receiptDraft().copy(categoryId = "caffe"), scelte)
        assertEquals("caffe", ui.categoryId)
        assertEquals("Caffè", ui.categoryName)
        assertEquals("Cibo", ui.categoryParentName)
        val assente = draftFormUi(receiptDraft().copy(categoryId = "x"), scelte)
        assertNull(assente.categoryName)
        assertNull(assente.categoryParentName)
    }

    @Test fun negozioNuovoSenzaTag() {
        val d = receiptDraft().copy(uncertain = setOf(DraftField.PLACE)).withNewPlace("Bar Centrale")
        assertEquals("Bar Centrale", d.place)
        assertNull(d.placeTagId)
        assertTrue(d.uncertain.isEmpty())
        assertEquals("Bar Centrale", draftFormUi(d, scelte).placeName)
    }

    @Test fun tagFinoADieci() {
        val dieci = (1..10).map { "t$it" }
        val bozza = Bozza(receiptDraft().copy(place = null, placeTagId = null, tagIds = dieci))
        bozza.azioni().onToggleTag("nuovo")
        assertEquals(dieci, bozza.draft.tagIds)
        assertTrue(draftFormUi(bozza.draft, scelte).tagLimitReached)
        bozza.azioni().onToggleTag("t3")
        assertEquals(dieci - "t3", bozza.draft.tagIds)
        assertFalse(draftFormUi(bozza.draft, scelte).tagLimitReached)
        // Il negozio conta fra i 10
        val conNegozio = Bozza(receiptDraft().copy(tagIds = (1..9).map { "t$it" }))
        conNegozio.azioni().onToggleTag("nuovo")
        assertEquals(9, conNegozio.draft.tagIds.size)
        assertTrue(draftFormUi(conNegozio.draft, scelte).tagLimitReached)
    }

    @Test fun usiDelNegozioDagliElenchi() {
        val conUsi = scelte.copy(placeUses = mapOf("31" to 7))
        assertEquals(7, draftFormUi(receiptDraft().copy(placeTagId = "31"), conUsi).placeUses)
        // Un negozio nuovo, senza tag, non è mai stato usato
        assertEquals(0, draftFormUi(receiptDraft().withNewPlace("Nuovo bar"), conUsi).placeUses)
    }

    @Test fun negozioSceltoEToltoConUnSecondoTocco() {
        val d = receiptDraft().copy(place = null, placeTagId = null, uncertain = setOf(DraftField.PLACE)).withPlace("31", "Bar Centrale")
        assertEquals("Bar Centrale", d.place)
        assertEquals("31", d.placeTagId)
        assertTrue(d.uncertain.isEmpty())
        val tolto = d.withPlace("31", "Bar Centrale")
        assertNull(tolto.place)
        assertNull(tolto.placeTagId)
    }

    @Test fun categoriaSceltaNonPiuIncerta() {
        val d = receiptDraft().copy(uncertain = setOf(DraftField.CATEGORY, DraftField.ACCOUNT)).withCategory("caffe")
        assertEquals("caffe", d.categoryId)
        assertEquals(setOf(DraftField.ACCOUNT), d.uncertain)
    }

    @Test fun modificaTogliePersoIlSegnoDiIncerto() {
        val bozza = Bozza(receiptDraft().copy(uncertain = setOf(DraftField.CATEGORY, DraftField.ACCOUNT)))
        bozza.azioni().onAccount("a1")
        assertEquals("a1", bozza.draft.accountId)
        assertEquals(setOf(DraftField.CATEGORY), bozza.draft.uncertain)
        val ui = draftFormUi(bozza.draft, scelte)
        assertEquals("a1", ui.accountId)
        assertEquals("PostePay", ui.accountName)
    }

    @Test fun personeNonFraIConti() = runBlocking {
        val db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        try {
            db.accountDao().replaceAll(
                listOf(
                    AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                    AccountEntity("p1", "0", "Nicola", PERSON_ACCOUNT_CATEGORY, "EUR", 0, true, false, false, 1),
                ),
            )
            val conti = amountChoicesFlow(db, TxKind.EXPENSE).first().accounts
            assertEquals(listOf("c1"), conti.map { it.id })
        } finally {
            db.close()
        }
    }

    @Test fun usiDeiNegoziNegliUltimi90Giorni() = runBlocking {
        val db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        try {
            db.tagDao().replaceAll(
                tags = listOf(TagEntity("bar", "Bar Centrale", "g1", false, 0), TagEntity("conad", "Conad", "g1", false, 1)),
                groups = listOf(TagGroupEntity("g1", "Luogo", 0)),
            )
            fun tx(id: String, giorniFa: Int, tag: String) = TransactionEntity(
                localId = id, remoteId = null, type = TxKind.EXPENSE.code, categoryId = "caffe", time = ADESSO - giorniFa * 86_400L,
                utcOffset = 60, sourceAccountId = "c1", destinationAccountId = null, sourceAmount = 100, destinationAmount = null,
                hideAmount = false, tagIds = tag, comment = "", syncStatus = "pending", baseHash = null, localUpdatedAt = 0,
            )
            listOf(tx("b1", 1, "bar"), tx("b2", 2, "bar"), tx("b3", 120, "bar"), tx("c1", 3, "conad"))
                .forEach { db.transactionDao().insertLocal(it) }
            val usi = amountChoicesFlow(db, TxKind.EXPENSE, roma, clock = { ADESSO }).first().placeUses
            assertEquals(mapOf("bar" to 2, "conad" to 1), usi)
        } finally {
            db.close()
        }
    }
}
