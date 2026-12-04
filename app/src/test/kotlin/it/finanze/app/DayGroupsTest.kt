package it.finanze.app

import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxFilter
import it.finanze.app.domain.TxRow
import it.finanze.app.domain.filterRows
import it.finanze.app.domain.groupByDay
import it.finanze.app.domain.rowStatusOf
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Test

class DayGroupsTest {
    private val roma = ZoneId.of("Europe/Rome")

    private fun row(id: String, giorniFa: Int, ora: Int = 12, type: Int = 3, titolo: String = "Caffè", negozio: String = "Bar", t: TransactionEntity? = null) =
        TxRow(t ?: tx(id, giorniFa, ora, type = type), titolo, negozio, EzbIcons.category("31"), null, "12:00", "−1,20 €", false, RowStatus.OK)

    private fun etichette(rows: List<TxRow>) = groupByDay(rows, ADESSO, roma).map { it.label }

    @Test fun oggiIeriSettimanaMeseAltroAnno() {
        val rows = listOf(
            row("a", 0), row("b", 1), row("c", 3), row("d", 6), row("e", 7), row("f", 30), row("g", 365),
        )
        assertEquals(listOf("Oggi", "Ieri", "sab 28", "mer 25", "24 nov", "1 nov", "1 dic 2025"), etichette(rows))
    }

    @Test fun ordineDecrescenteDiGruppiERighe() {
        val rows = listOf(row("v", 1, 9), row("o1", 0, 8), row("o2", 0, 11), row("v2", 1, 20))
        val g = groupByDay(rows, ADESSO, roma)
        assertEquals(listOf("Oggi", "Ieri"), g.map { it.label })
        assertEquals(listOf("o2", "o1"), g[0].rows.map { it.tx.localId })
        assertEquals(listOf("v2", "v"), g[1].rows.map { it.tx.localId })
    }

    @Test fun mezzanotteEOraDiRoma() {
        // 00:30 del 1 dicembre a Roma = 23:30 UTC del 30 novembre
        val t = ZonedDateTime.of(2026, 12, 1, 0, 30, 0, 0, roma).toEpochSecond()
        val r = row("n", 0, t = tx("n", 0, 12).copy(time = t))
        assertEquals(listOf("Oggi"), etichette(listOf(r)))
    }

    @Test fun totaleDelGiorno() {
        val rows = listOf(
            row("a", 0, type = 3, t = tx("a", 0, 9, importo = 950)),
            row("b", 0, type = 3, t = tx("b", 0, 10, importo = 2180)),
            row("t", 0, type = 4, t = tx("t", 0, 11, importo = 5000, type = 4, dest = "c2")),
            row("i", 1, type = 2, t = tx("i", 1, 9, importo = 185000, type = 2)),
        )
        val g = groupByDay(rows, ADESSO, roma)
        assertEquals(listOf("−31,30 €", "+1.850,00 €"), g.map { it.totalText })
    }

    @Test fun statiDiSincronizzazione() {
        assertEquals(RowStatus.OK, rowStatusOf(SyncStatus.SYNCED))
        assertEquals(RowStatus.PENDING, rowStatusOf(SyncStatus.PENDING))
        assertEquals(RowStatus.PENDING, rowStatusOf(SyncStatus.PROCESSING))
        assertEquals(RowStatus.ERROR, rowStatusOf(SyncStatus.FAILED))
        assertEquals(RowStatus.REVIEW, rowStatusOf(SyncStatus.NEEDS_REVIEW))
        assertEquals(RowStatus.CONFLICT, rowStatusOf(SyncStatus.CONFLICT))
    }

    @Test fun filtriERicerca() {
        val rows = listOf(
            row("s", 0, type = 3, titolo = "Spesa", negozio = "Conad"),
            row("i", 0, type = 2, titolo = "Stipendio", negozio = "PostePay"),
            row("t", 0, type = 4, titolo = "Prelievo", negozio = "PostePay → Cash"),
        )
        assertEquals(listOf("s"), filterRows(rows, TxFilter.EXPENSE, "").map { it.tx.localId })
        assertEquals(listOf("i"), filterRows(rows, TxFilter.INCOME, "").map { it.tx.localId })
        assertEquals(listOf("t"), filterRows(rows, TxFilter.TRANSFER, "").map { it.tx.localId })
        assertEquals(listOf("s"), filterRows(rows, TxFilter.ALL, " CONAD ").map { it.tx.localId })
        assertEquals(listOf("i", "t"), filterRows(rows, TxFilter.ALL, "postepay").map { it.tx.localId })
    }
}
