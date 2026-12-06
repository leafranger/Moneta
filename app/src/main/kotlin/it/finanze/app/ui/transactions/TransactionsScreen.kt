package it.finanze.app.ui.transactions

import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Notes
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.CreditCard
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxFilter
import it.finanze.app.domain.TxRow
import it.finanze.app.data.local.LocalChange
import it.finanze.app.ui.components.CategoryIcon
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.PictureThumbs
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.TxKind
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

/**
 * Movimenti dal database locale (anche offline), per giorno, con filtri, ricerca, dettaglio ed eliminazione
 * con conferma. [onEdit] apre il modulo di modifica, [onResolve] la risoluzione di un conflitto.
 * Con [openLocalId] apre subito il dettaglio di quella transazione; [onOpened] avvisa che è stato aperto.
 */
@Composable
fun TransactionsScreen(
    vm: TransactionsViewModel,
    onOpenMenu: () -> Unit,
    onEdit: (localId: String) -> Unit,
    onResolve: (localId: String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenGallery: (paths: List<String>, start: Int) -> Unit = { _, _ -> },
    /** La galleria è aperta sopra: il foglio del dettaglio (una finestra a parte) resta nascosto e torna alla chiusura. */
    galleryOpen: Boolean = false,
    openLocalId: String? = null,
    onOpened: () -> Unit = {},
) {
    val ui by vm.ui.collectAsState()
    var searching by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var daEliminare by remember { mutableStateOf<TxDetail?>(null) }
    val messaggio by vm.message.collectAsState()
    val messaggi = remember { SnackbarHostState() }

    // Eliminazione o annullamento non riusciti: un messaggio breve
    LaunchedEffect(messaggio) {
        messaggio?.let {
            vm.messageShown()
            messaggi.showSnackbar(it)
        }
    }

    // Arrivati da un errore in Impostazioni: il dettaglio si apre una volta sola
    LaunchedEffect(openLocalId) {
        if (openLocalId != null) {
            selectedId = openLocalId
            onOpened()
        }
    }

    // "Oggi" e "Ieri" cambiano a mezzanotte
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            vm.refresh()
        }
    }

    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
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
                            Row(
                                Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(g.label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(g.totalText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        items(g.rows, key = { it.tx.localId }) { row -> TxRowItem(row, onClick = { selectedId = row.tx.localId }) }
                    }
                }
            }
        }
        SnackbarHost(messaggi, Modifier.align(Alignment.BottomCenter))
    }

    selectedId?.takeUnless { galleryOpen }?.let { id ->
        val detail by remember(id) { vm.detail(id) }.collectAsState()
        // Se la transazione sparisce (eliminata, annullata) il foglio si chiude da solo
        detail?.let { d ->
            DetailSheet(
                d,
                onDismiss = { selectedId = null },
                onEdit = { onEdit(id); selectedId = null },
                onDelete = { daEliminare = d },
                onRetry = { vm.retry(id); selectedId = null },
                onRevert = { vm.revert(id); selectedId = null },
                onSendAnyway = { vm.sendAnyway(id); selectedId = null },
                onResolve = { onResolve(id); selectedId = null },
                onOpenGallery = onOpenGallery,
            )
        }
    }

    daEliminare?.let { d ->
        DeleteDialog(
            d,
            onConfirm = {
                vm.delete(d.row.tx.localId)
                daEliminare = null
                selectedId = null
            },
            onDismiss = { daEliminare = null },
        )
    }
}

/** Conferma dell'eliminazione di [d], con quello che succede sul server. */
@Composable
internal fun DeleteDialog(d: TxDetail, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val row = d.row
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Eliminare «${row.title}»?") },
        text = {
            // Con esito sconosciuto la spesa potrebbe essere già sul server: non è persa
            val forseSulServer = row.status == RowStatus.REVIEW || row.maybeOnServer
            val coda = when {
                row.tx.remoteId != null -> " Verrà cancellata anche dal server."
                forseSulServer -> " Se è già sul server, tornerà con la prossima sincronizzazione."
                else -> ""
            }
            Text("${row.amountText} · ${d.whenText}.$coda")
        },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text("Elimina", color = TxKind.EXPENSE.colors().text) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
    )
}

/** Colore dell'importo: quello del tipo del movimento, il colore del testo se il tipo è sconosciuto. */
@Composable
private fun amountColor(row: TxRow): Color =
    TxKind.entries.firstOrNull { it.code == row.tx.type }?.colors()?.text ?: MaterialTheme.colorScheme.onSurface

/** Nome del tipo di movimento. */
private fun tipoDi(row: TxRow): String = when (row.tx.type) {
    TxKind.EXPENSE.code -> "Uscita"
    TxKind.INCOME.code -> "Entrata"
    TxKind.TRANSFER.code -> "Trasferimento"
    else -> "Correzione di saldo"
}

/** Icona di categoria da sola (senza cerchio), nel colore della categoria. */
@Composable
private fun RowCategoryIcon(row: TxRow, size: Dp) {
    CategoryIcon(row.categoryIcon ?: EzbIcons.FALLBACK, row.categoryColor?.let { Color(it) }, size)
}

@Composable
private fun TxRowItem(row: TxRow, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.width(28.dp), horizontalArrangement = Arrangement.Center) { RowCategoryIcon(row, 24.dp) }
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
            // L'ora, o lo stato se la riga non è a posto
            if (row.status == RowStatus.OK) {
                Text(row.timeText, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            } else {
                StatusLabel(row.status)
            }
        }
    }
}

/** "in coda", "errore", "da controllare" o "conflitto"; niente se la riga è a posto. */
@Composable
internal fun StatusLabel(status: RowStatus) {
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

/** Una riga del dettaglio: icona, etichetta piccola e valore. */
@Composable
private fun InfoRow(icon: ImageVector, label: String, content: @Composable () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
            content()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun DetailSheet(
    d: TxDetail,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onRetry: () -> Unit,
    onRevert: () -> Unit,
    onSendAnyway: () -> Unit,
    onResolve: () -> Unit,
    onOpenGallery: (paths: List<String>, start: Int) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val row = d.row
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(Modifier.width(28.dp), horizontalArrangement = Arrangement.Center) { RowCategoryIcon(row, 24.dp) }
                Column(Modifier.weight(1f)) {
                    Text(row.title, style = MaterialTheme.typography.titleMedium)
                    Text(tipoDi(row), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
            }
            Text(
                row.amountText,
                style = AmountStyle.copy(fontSize = 32.sp),
                color = amountColor(row),
                modifier = Modifier.padding(vertical = 6.dp),
            )
            StatusLabel(row.status)
            when (row.status) {
                RowStatus.ERROR -> row.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = cs.error) }
                RowStatus.REVIEW -> Text(
                    "Non sappiamo ancora se è arrivata: si potrà modificare dopo il controllo.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.error,
                )
                else -> Unit
            }
            d.categoryPath?.let { InfoRow(Icons.Rounded.Category, "Categoria") { Text(it) } }
            d.place?.let { InfoRow(Icons.Rounded.Storefront, "Negozio") { Text(it) } }
            if (d.destination != null) {
                InfoRow(Icons.Rounded.SwapHoriz, "Da → A") {
                    Text("${d.account} → ${d.destination}")
                    d.destinationAmountText?.let { Text("Arrivano $it", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
                }
            } else {
                InfoRow(Icons.Rounded.CreditCard, "Conto") { Text(d.account) }
            }
            InfoRow(Icons.Rounded.Schedule, "Quando") { Text(d.whenText) }
            if (d.tags.isNotEmpty()) {
                InfoRow(Icons.Rounded.Sell, "Tag") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        d.tags.forEach { MonetaChip(it, null, selected = false, onClick = {}) }
                    }
                }
            }
            d.note?.let { InfoRow(Icons.AutoMirrored.Rounded.Notes, "Nota") { Text(it) } }
            if (d.receipt.isNotEmpty()) {
                // Le transazioni dello stesso scontrino, ognuna con il suo stato; questa in grassetto
                InfoRow(Icons.AutoMirrored.Rounded.ReceiptLong, "Scontrino") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        d.receipt.forEach { r ->
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(
                                    r.title + " · " + r.subtitle,
                                    fontWeight = if (r.tx.localId == d.row.tx.localId) FontWeight.SemiBold else null,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                Text(r.amountText, color = amountColor(r))
                                StatusLabel(r.status)
                            }
                        }
                    }
                }
            }
            if (d.pictures.isNotEmpty()) {
                InfoRow(Icons.Rounded.Image, "Foto") { PictureThumbs(d.pictures, d.retentionDays) { onOpenGallery(d.pictures.map { p -> p.path }, it) } }
            }

            // Azioni dello stato: riprovare, annullare, inviare comunque, risolvere
            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (row.status) {
                    RowStatus.ERROR -> {
                        Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Riprova") }
                        when (row.pendingChange) {
                            LocalChange.MODIFY -> AnnullaButton("Annulla la modifica", onRevert)
                            LocalChange.DELETE -> AnnullaButton("Annulla l'eliminazione", onRevert)
                        }
                    }
                    RowStatus.REVIEW ->
                        Button(onClick = onSendAnyway, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Invia comunque") }
                    RowStatus.CONFLICT ->
                        Button(onClick = onResolve, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Risolvi") }
                    // Una modifica ancora in coda si può annullare finché non parte (spec §6.2)
                    RowStatus.PENDING -> if (!row.sending) {
                        when (row.pendingChange) {
                            LocalChange.MODIFY -> AnnullaButton("Annulla la modifica", onRevert)
                            LocalChange.DELETE -> AnnullaButton("Annulla l'eliminazione", onRevert)
                        }
                    }
                    else -> Unit
                }
                // In invio adesso non si può togliere: l'esito arriva a fine chiamata
                if (row.sending) {
                    Text("Invio in corso: si potrà eliminare tra poco.", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                }
                // In conflitto prima si risolve: eliminare non sarebbe accettato
                val puoiEliminare = row.canDelete && row.status != RowStatus.CONFLICT
                if (puoiEliminare || row.canEdit) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (puoiEliminare) {
                            Button(
                                onClick = onDelete,
                                colors = ButtonDefaults.buttonColors(containerColor = TxKind.EXPENSE.colors().fill, contentColor = TxKind.EXPENSE.colors().onFill),
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                            ) {
                                Icon(Icons.Rounded.Delete, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Elimina", modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                        if (row.canEdit) {
                            Button(onClick = onEdit, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                                Icon(Icons.Rounded.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("Modifica", modifier = Modifier.padding(start = 8.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AnnullaButton(testo: String, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text(testo) }
}
