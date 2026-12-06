package it.finanze.app

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.ui.people.personHistory
import it.finanze.ezb.dto.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Storico della pagina della persona: titolo, conto dell'utente ed effetto sul saldo mostrato
class PersonViewModelTest {

    private fun tx(
        id: String,
        type: TxType,
        source: String,
        destination: String? = null,
        cents: Long,
        time: Long,
        category: String = "0",
        comment: String = "",
    ) = TransactionEntity(
        id, null, type.code, category, time, 60, source, destination, cents, destination?.let { cents }, false, "", comment,
        SyncStatus.SYNCED, null, 1,
    )

    private val nomi = mapOf("70" to "Alberto", "c1" to "Cash")
    private val categorie = mapOf("cin" to CategoryEntity("cin", "sv", "Cinema", 2, false, 0))

    @Test
    fun storicoConEffettoMostrato() {
        val txs = listOf(
            tx("saldo", TxType.MODIFY_BALANCE, "70", cents = 2000, time = 1000),
            tx("cinema", TxType.EXPENSE, "70", cents = 800, time = 2000, category = "cin"),
            tx("debito", TxType.TRANSFER, "c1", "70", cents = 350, time = 3000),
            tx("credito", TxType.TRANSFER, "70", "c1", cents = 500, time = 4000, comment = "rimborso — pizza"),
            tx("altro", TxType.EXPENSE, "c1", cents = 990, time = 5000, category = "cin"),
        )

        val righe = personHistory("70", txs, nomi, categorie)

        // Dal più recente; il movimento che non tocca la persona non c'è
        assertEquals(listOf("credito", "debito", "cinema", "saldo"), righe.map { it.localId })
        val (credito, debito, cinema, saldo) = righe
        // L'articolo prima di " — " vince sulle parole
        assertEquals("rimborso", credito.title)
        assertEquals("Cash", credito.accountName)
        assertEquals(500L, credito.shownEffect)
        assertEquals("Debito", debito.title)
        assertEquals("Cash", debito.accountName)
        assertEquals(-350L, debito.shownEffect)
        assertEquals("Cinema", cinema.title)
        assertNull(cinema.accountName)
        assertEquals(800L, cinema.shownEffect)
        assertEquals("Saldo iniziale", saldo.title)
        assertEquals(-2000L, saldo.shownEffect)
        assertEquals(SyncStatus.SYNCED, saldo.syncStatus)
    }

    @Test
    fun creditoSenzaArticolo() {
        val riga = personHistory("70", listOf(tx("c", TxType.TRANSFER, "70", "c1", cents = 500, time = 1)), nomi, categorie).single()
        assertEquals("Credito", riga.title)
    }
}
