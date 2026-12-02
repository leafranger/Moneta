package it.finanze.app

import it.finanze.app.domain.IconKey
import it.finanze.app.domain.QuickEntry
import it.finanze.app.ui.components.SaveSnackbarState
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.savedAnnouncement
import it.finanze.app.ui.components.tileAmountText
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.nextKind
import it.finanze.app.ui.components.vector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ComponentsTest {

    @Test
    fun trascinoASinistraPassaAlTipoSuccessivo() {
        assertEquals(TxKind.INCOME, nextKind(TxKind.EXPENSE, -100f, 72f))
    }

    @Test
    fun trascinoADestraTornaAlTipoPrecedente() {
        assertEquals(TxKind.EXPENSE, nextKind(TxKind.INCOME, 100f, 72f))
    }

    @Test
    fun oltreLUltimoTipoNonSiVa() {
        assertEquals(TxKind.TRANSFER, nextKind(TxKind.TRANSFER, -100f, 72f))
        assertEquals(TxKind.EXPENSE, nextKind(TxKind.EXPENSE, 100f, 72f))
    }

    @Test
    fun sottoSogliaIlTipoNonCambia() {
        assertEquals(TxKind.EXPENSE, nextKind(TxKind.EXPENSE, -40f, 72f))
        assertEquals(TxKind.INCOME, nextKind(TxKind.INCOME, 71f, 72f))
    }

    @Test
    fun codiciEtichetteDeiTipi() {
        assertEquals(listOf(3, 2, 4), TxKind.entries.map { it.code })
        assertEquals(listOf("Uscita", "Entrata", "Trasferim."), TxKind.entries.map { it.label })
    }

    @Test
    fun descrizioniDellaNavigazioneInAlto() {
        assertEquals("Menu", TopBarNav.MENU.description)
        assertEquals("Indietro", TopBarNav.BACK.description)
        assertEquals("Chiudi", TopBarNav.CLOSE.description)
    }

    @Test
    fun ogniIconaHaUnVettore() {
        IconKey.entries.forEach { it.vector() }
    }

    private fun voce(type: Int, amount: Long?, typical: Long?) = QuickEntry(
        key = "k", label = "Caffè", place = null, icon = IconKey.CAFE, type = type, categoryId = "c",
        sourceAccountId = "a", destinationAccountId = null, tagIds = emptyList(),
        amountCents = amount, typicalCents = typical, directSave = amount != null, pinned = false,
    )

    @Test
    fun importoDellaTessera() {
        assertEquals("−1,20 €", tileAmountText(voce(3, 120, null)))
        assertEquals("+1.350,00 €", tileAmountText(voce(2, 135000, null)))
        assertEquals("50,00 €", tileAmountText(voce(4, 5000, null)))
        assertEquals("~25,00 €", tileAmountText(voce(3, null, 2500)))
        assertEquals("importo…", tileAmountText(voce(2, null, null)))
    }

    @Test
    fun annullaChiamaUnaVoltaEChiude() {
        val stato = SaveSnackbarState(undoSeconds = 5)
        var annullati = 0
        stato.show("Caffè · −1,20 €") { annullati++ }
        assertEquals("Caffè · −1,20 €", stato.current?.message)
        stato.undo()
        stato.undo()
        assertEquals(1, annullati)
        assertNull(stato.current)
    }

    @Test
    fun nuovaConfermaSostituisceLaPrecedente() {
        val stato = SaveSnackbarState()
        var primo = 0
        var secondo = 0
        stato.show("A") { primo++ }
        stato.show("B") { secondo++ }
        stato.undo()
        assertEquals(0, primo)
        assertEquals(1, secondo)
    }

    @Test
    fun laConfermaScadeAllOraStabilita() {
        var ora = 1_000L
        val stato = SaveSnackbarState(undoSeconds = 5, clock = { ora })
        var annullati = 0
        stato.show("Caffè · −1,20 €") { annullati++ }
        val voce = stato.current!!
        assertEquals(5_000L, stato.remainingMs(voce))
        // Cambio scheda o rotazione dopo 3 s: resta il tempo rimasto, non un conto nuovo
        ora += 3_000
        assertEquals(2_000L, stato.remainingMs(voce))
        ora += 3_000
        assertEquals(0L, stato.remainingMs(voce))
        // Scaduta: "Annulla" non annulla più
        stato.undo()
        assertEquals(0, annullati)
        assertNull(stato.current)
    }

    @Test
    fun annuncioDelSalvataggio() {
        assertEquals("Caffè · 1,20 € salvato", savedAnnouncement("Caffè · 1,20 €"))
    }
}
