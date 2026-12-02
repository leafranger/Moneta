package it.finanze.app.ui.transactions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxFilter
import it.finanze.app.domain.TxRow
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.vector
import it.finanze.app.ui.formatTime
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.colors
import kotlinx.coroutines.delay

private val FILTRI = listOf(
    TxFilter.ALL to "Tutti",
    TxFilter.EXPENSE to "Uscite",
    TxFilter.INCOME to "Entrate",
    TxFilter.TRANSFER to "Trasferimenti",
)

/** Movimenti dal database locale (anche offline), per giorno, con filtri, ricerca e dettaglio in sola lettura. */
@Composable
fun TransactionsScreen(vm: TransactionsViewModel, onOpenMenu: () -> Unit, modifier: Modifier = Modifier) {
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var selected by remember { mutableStateOf<TxRow?>(null) }
    var daEliminare by remember { mutableStateOf<TxRow?>(null) }

    // "Oggi" e "Ieri" cambiano a mezzanotte
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            vm.refresh()
        }
    }

    Column(modifier.fillMaxSize()) {
        MonetaTopBar("Movimenti", TopBarNav.MENU, onOpenMenu) {
            IconButton(onClick = {
                searching = !searching
                if (!searching) vm.setQuery("")
            }) {
                Icon(
                    if (searching) Icons.Rounded.Close else Icons.Rounded.Search,
                    contentDescription = if (searching) "Chiudi ricerca" else "Cerca",
                )
            }
        }
        if (searching) {
            OutlinedTextField(
                value = ui.query,
                onValueChange = vm::setQuery,
                singleLine = true,
                placeholder = { Text("Categoria, negozio, descrizione") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
        Row(
            Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FILTRI.forEach { (f, nome) ->
                MonetaChip(nome, null, selected = ui.filter == f, onClick = { vm.setFilter(f) })
            }
        }
        when {
            ui.total == 0 -> EmptyState(Icons.Rounded.Inbox, "Nessun movimento", "Le spese che registri e quelle scaricate compaiono qui.")
            ui.groups.isEmpty() -> EmptyState(Icons.Rounded.SearchOff, "Nessun risultato", "Prova un altro filtro o un'altra parola.")
            else -> LazyColumn(Modifier.fillMaxSize()) {
                ui.groups.forEach { g ->
                    item(key = "g-${g.label}") {
                        Text(
                            g.label,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                        )
                    }
                    items(g.rows, key = { it.tx.localId }) { row -> TxRowItem(row, onClick = { selected = row }) }
                }
            }
        }
    }

    selected?.let { row ->
        DetailSheet(
            row,
            onDismiss = { selected = null },
            onDelete = { daEliminare = row },
            onRetry = { vm.retry(row.tx.localId); selected = null },
            onSendAnyway = { vm.sendAnyway(row.tx.localId); selected = null },
        )
    }

    // La spesa in coda è l'unica copia: prima di eliminarla si chiede conferma
    daEliminare?.let { row ->
        AlertDialog(
            onDismissRequest = { daEliminare = null },
            title = { Text("Eliminare questa spesa?") },
            text = {
                val base = "Non è ancora stata inviata al server: non si potrà recuperare."
                // Con esito sconosciuto la spesa potrebbe essere già sul server: non è persa
                val forseSulServer = row.status == RowStatus.REVIEW || row.maybeOnServer
                Text(if (forseSulServer) "$base Se è già sul server, tornerà con la prossima sincronizzazione." else base)
            },
            confirmButton = {
                TextButton(onClick = {
                    vm.delete(row.tx.localId)
                    daEliminare = null
                    selected = null
                }) { Text("Elimina") }
            },
            dismissButton = { TextButton(onClick = { daEliminare = null }) { Text("Annulla") } },
        )
    }
}

/** Colore dell'importo: quello del tipo del movimento, il colore del testo se il tipo è sconosciuto. */
@Composable
private fun amountColor(row: TxRow): Color =
    TxKind.entries.firstOrNull { it.code == row.tx.type }?.colors()?.text ?: MaterialTheme.colorScheme.onSurface

@Composable
private fun TxRowItem(row: TxRow, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).background(cs.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(row.icon.vector(), contentDescription = null, tint = MonetaColors.Accent, modifier = Modifier.size(20.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(row.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (row.subtitle.isNotBlank()) {
                Text(
                    row.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                row.amountText,
                style = AmountStyle.copy(fontSize = 16.sp),
                color = amountColor(row),
            )
            StatusLabel(row.status)
        }
    }
}

/** "in coda", "errore", "da controllare" o "conflitto"; niente se la riga è a posto. */
@Composable
private fun StatusLabel(status: RowStatus) {
    val (testo, colore) = when (status) {
        RowStatus.OK -> return
        RowStatus.PENDING -> "in coda" to MonetaColors.Waiting
        RowStatus.ERROR -> "errore" to MaterialTheme.colorScheme.error
        RowStatus.REVIEW -> "da controllare" to MaterialTheme.colorScheme.error
        RowStatus.CONFLICT -> "conflitto" to MaterialTheme.colorScheme.error
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        if (status == RowStatus.PENDING) Icon(Icons.Rounded.Schedule, contentDescription = null, tint = colore, modifier = Modifier.size(12.dp))
        Text(testo, style = MaterialTheme.typography.labelSmall, color = colore)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DetailSheet(row: TxRow, onDismiss: () -> Unit, onDelete: () -> Unit, onRetry: () -> Unit, onSendAnyway: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(row.title, style = MaterialTheme.typography.titleMedium)
            Text(
                row.amountText,
                style = AmountStyle.copy(fontSize = 28.sp),
                color = amountColor(row),
            )
            Text(formatTime(row.tx.time, row.tx.utcOffset), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            if (row.subtitle.isNotBlank()) Text(row.subtitle, style = MaterialTheme.typography.bodyLarge)
            if (row.tx.comment.isNotBlank()) Text(row.tx.comment, style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
            StatusLabel(row.status)
            when (row.status) {
                RowStatus.ERROR -> row.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.error) }
                RowStatus.REVIEW -> Text(
                    "Potrebbe essere già sul server: controlla in Movimenti dopo la prossima sincronizzazione.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.error,
                )
                else -> Unit
            }
            if (row.status == RowStatus.ERROR || row.status == RowStatus.REVIEW) {
                Button(
                    onClick = if (row.status == RowStatus.ERROR) onRetry else onSendAnyway,
                    modifier = Modifier.padding(top = 12.dp).heightIn(min = 48.dp),
                ) { Text(if (row.status == RowStatus.ERROR) "Riprova" else "Invia comunque") }
            }
            if (row.status == RowStatus.PENDING || row.status == RowStatus.ERROR || row.status == RowStatus.REVIEW) {
                // In invio adesso non si può togliere: l'esito arriva a fine chiamata
                if (row.sending) {
                    Text("Invio in corso: si potrà eliminare tra poco.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                OutlinedButton(
                    onClick = onDelete,
                    enabled = !row.sending,
                    modifier = Modifier.padding(top = 4.dp).heightIn(min = 48.dp),
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("Elimina", modifier = Modifier.padding(start = 8.dp))
                }
            }
        }
    }
}
