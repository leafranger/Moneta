package it.finanze.app.ui.transactions

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.formatTime
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine

private data class Row(val tx: TransactionEntity, val category: String, val account: String)

/** Ultime 200 transazioni dal database locale: funziona anche offline. */
@Composable
fun TransactionsScreen(db: FinanzeDatabase) {
    val rows by remember(db) {
        combine(
            db.transactionDao().observeRecent(200),
            db.categoryDao().observeAll(),
            db.accountDao().observeAll(),
        ) { txs, cats, accs ->
            val catNames = cats.associate { it.id to it.name }
            val accNames = accs.associate { it.id to it.name }
            txs.map { Row(it, catNames[it.categoryId] ?: "—", accNames[it.sourceAccountId] ?: "—") }
        }.catch { emit(emptyList()) } // database chiuso dal blocco mentre la schermata se ne va
    }.collectAsState(initial = emptyList())

    if (rows.isEmpty()) {
        Text("Nessun movimento scaricato.", Modifier.padding(24.dp))
        return
    }
    LazyColumn(Modifier.fillMaxSize()) {
        items(rows, key = { it.tx.localId }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(row.category, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${formatTime(row.tx.time, row.tx.utcOffset)} · ${row.account}",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (row.tx.comment.isNotBlank()) Text(row.tx.comment, style = MaterialTheme.typography.bodySmall)
                }
                val (testo, colore) = amount(row.tx)
                Text(testo, color = colore, style = MaterialTheme.typography.bodyLarge)
            }
            HorizontalDivider()
        }
    }
}

private fun amount(tx: TransactionEntity): Pair<String, Color> = when (tx.type) {
    TxType.EXPENSE.code -> formatCents(-tx.sourceAmount, signed = true) to Color(0xFFB3261E)
    TxType.INCOME.code -> formatCents(tx.sourceAmount, signed = true) to Color(0xFF1B7F3B)
    else -> formatCents(tx.sourceAmount) to Color.Unspecified
}
