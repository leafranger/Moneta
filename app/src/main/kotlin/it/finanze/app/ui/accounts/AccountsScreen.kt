package it.finanze.app.ui.accounts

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
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.ui.formatCents
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * Saldi dei conti visibili e patrimonio totale. In ezBookkeeping i conti di debito hanno già
 * saldo negativo, quindi il totale è la semplice somma dei saldi.
 */
@Composable
fun AccountsScreen(db: FinanzeDatabase) {
    val accounts by remember(db) {
        db.accountDao().observeAll().map { list -> list.filterNot { it.hidden } }.catch { emit(emptyList()) }
    }.collectAsState(initial = emptyList())

    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Row(Modifier.fillMaxWidth().padding(16.dp)) {
                Text("Patrimonio", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                Text(formatCents(accounts.sumOf { it.balanceCents }), style = MaterialTheme.typography.titleLarge)
            }
            HorizontalDivider()
        }
        items(accounts, key = { it.id }) { acc ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Text(acc.name, Modifier.weight(1f))
                Text(formatCents(acc.balanceCents, acc.currency))
            }
            HorizontalDivider()
        }
    }
}
