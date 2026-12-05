package it.finanze.app

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.domain.PersonAccount
import it.finanze.app.domain.summarize
import org.junit.Assert.assertEquals
import org.junit.Test

class AccountsSummaryTest {

    private fun conto(
        id: String,
        cents: Long,
        hidden: Boolean = false,
        asset: Boolean = true,
        order: Int = 0,
    ) = AccountEntity(
        id = id, parentId = "0", name = id, category = 1, currency = "EUR", balanceCents = cents,
        isAsset = asset, isLiability = !asset, hidden = hidden, displayOrder = order,
    )

    private val tre = listOf(conto("Cash", 8_620, order = 0), conto("PostePay", 151_230, order = 1), conto("PayPal", 27_500, order = 2))

    @Test fun patrimonioEPercentualiColRestoMaggiore() {
        val s = summarize(tre)
        assertEquals(187_350L, s.netWorthCents)
        assertEquals(listOf("Cash", "PostePay", "PayPal"), s.accounts.map { it.name })
        // 4,60 / 80,72 / 14,68: i due punti mancanti vanno ai resti maggiori (PostePay e PayPal)
        assertEquals(listOf(4, 81, 15), s.accounts.map { it.percent })
        assertEquals(100, s.accounts.sumOf { it.percent })
        assertEquals(listOf(0, 1, 2), s.accounts.map { it.colorIndex })
    }

    @Test fun contoNascostoEscluso() {
        val s = summarize(tre + conto("Vecchio", 50_000, hidden = true))
        assertEquals(187_350L, s.netWorthCents)
        assertEquals(3, s.accounts.size)
    }

    @Test fun contoDiPassivitaEscluso() {
        val s = summarize(tre + conto("Carta", -20_000, asset = false))
        assertEquals(187_350L, s.netWorthCents)
        assertEquals(listOf("Cash", "PostePay", "PayPal"), s.accounts.map { it.name })
    }

    @Test fun saldoNegativoContaNelPatrimonioMaNonNellePercentuali() {
        val s = summarize(listOf(conto("A", 10_000), conto("B", -2_000), conto("C", 30_000)))
        assertEquals(38_000L, s.netWorthCents)
        assertEquals(listOf(25, 0, 75), s.accounts.map { it.percent })
    }

    @Test fun nessunSaldoPositivoTuttoAZero() {
        val s = summarize(listOf(conto("A", 0), conto("B", -500)))
        assertEquals(-500L, s.netWorthCents)
        assertEquals(listOf(0, 0), s.accounts.map { it.percent })
    }

    @Test fun personeEscluse() {
        // Il server dà isAsset = true anche ai conti di tipo Credito: si riconoscono dalla categoria
        val nicola = conto("Nicola", 500).copy(category = 6)
        val giulia = conto("Giulia", -120, order = 1).copy(category = 6)
        val nascosta = conto("Vecchia", 300, hidden = true).copy(category = 6)
        val s = summarize(tre + nicola + giulia + nascosta)
        assertEquals(187_350L, s.netWorthCents)
        assertEquals(listOf("Cash", "PostePay", "PayPal"), s.accounts.map { it.name })
        assertEquals(100, s.accounts.sumOf { it.percent })
        assertEquals(listOf(PersonAccount("Nicola", "Nicola", 500), PersonAccount("Giulia", "Giulia", -120)), s.people)
    }

    @Test fun nessunConto() {
        val s = summarize(emptyList())
        assertEquals(0L, s.netWorthCents)
        assertEquals(emptyList<Any>(), s.accounts)
    }
}
