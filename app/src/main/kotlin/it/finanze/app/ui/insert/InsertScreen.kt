package it.finanze.app.ui.insert

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudUpload
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import it.finanze.app.draft.Draft
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import it.finanze.app.domain.QuickEntry
import it.finanze.app.ui.draft.CaptureScreen
import it.finanze.app.ui.draft.DraftStart
import it.finanze.app.ui.draft.PhraseSheet
import it.finanze.app.ui.components.AnimatedAmount
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.QuickTile
import it.finanze.app.ui.components.SaveSnackbar
import it.finanze.app.ui.components.SaveSnackbarState
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.TypeGlow
import it.finanze.app.ui.components.TypeSelector
import it.finanze.app.ui.components.animatedKindColors
import it.finanze.app.ui.components.swipeToChangeKind
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.KindColors
import kotlinx.coroutines.delay

private const val AGGIORNA_OROLOGIO_MS = 30_000L

/**
 * Schermata iniziale (spec §8.1): totali di oggi e del mese, tipo, abituali a un tocco, "+ Importo".
 * [onOpenAmount] apre il tastierino (precompilato o no) per il tipo scelto; Scrivi, Foto e Voce
 * aprono la fotocamera o il foglio della frase e poi [onOpenDraft]; [offline] lo decide la shell.
 * [snackbar] è la conferma con "Annulla": la shell la condivide con i salvataggi da "+ Importo".
 */
/** L'elenco delle bozze in sospeso resta aperto solo se ce n'è più d'una: con una sola basta la scheda. */
fun keepDraftList(open: Boolean, count: Int): Boolean = open && count > 1

@Composable
fun InsertScreen(
    vm: InsertViewModel,
    onOpenAmount: (QuickEntry?, TxKind) -> Unit,
    onOpenDraft: (DraftStart) -> Unit,
    onOpenMenu: () -> Unit,
    offline: Boolean,
    modifier: Modifier = Modifier,
    pendingDrafts: List<Draft> = emptyList(),
    onResumeDraft: (String) -> Unit = {},
    onDiscardDraft: (String) -> Unit = {},
    waitingDrafts: Int = 0,
    onRetryWaiting: () -> Unit = {},
    onWaitingOnPhone: () -> Unit = {},
    snackbar: SaveSnackbarState = remember { SaveSnackbarState(vm.undoSeconds) },
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val conferma = snackbar
    // Salvataggi per tessera: il lampo parte solo per la tessera appena salvata
    val salvataggi = remember { mutableStateMapOf<String, Int>() }
    val tipo by rememberUpdatedState(ui.kind)
    val apriImporto by rememberUpdatedState(onOpenAmount)
    val colori = animatedKindColors(ui.kind)

    LaunchedEffect(vm) {
        vm.events.collect { e ->
            when (e) {
                is InsertEvent.Saved -> {
                    e.entryKey?.let { salvataggi[it] = (salvataggi[it] ?: 0) + 1 }
                    conferma.show(e.message) { vm.undo(e.localId) }
                }
                is InsertEvent.OpenAmount -> apriImporto(e.prefill, tipo)
            }
        }
    }
    // La scheda mostra la più recente; le altre si aprono dall'elenco
    val pendingDraft = pendingDrafts.firstOrNull()
    var elencoBozze by remember { mutableStateOf(false) }
    // Scartate o confermate le altre, l'elenco si chiude e non si riapre da solo quando le bozze tornano a essere più d'una
    LaunchedEffect(pendingDrafts.size) { elencoBozze = keepDraftList(elencoBozze, pendingDrafts.size) }
    if (keepDraftList(elencoBozze, pendingDrafts.size)) {
        AlertDialog(
            onDismissRequest = { elencoBozze = false },
            title = { Text("Bozze in sospeso") },
            text = {
                Column {
                    pendingDrafts.forEach { d ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(d.place?.takeIf { it.isNotBlank() } ?: "Bozza", maxLines = 1, modifier = Modifier.weight(1f))
                            TextButton(onClick = { onDiscardDraft(d.id) }) { Text("Scarta") }
                            TextButton(onClick = { elencoBozze = false; onResumeDraft(d.id) }) { Text("Riprendi") }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { elencoBozze = false }) { Text("Chiudi") } },
        )
    }
    var nuovaBozza by remember { mutableStateOf<DraftStart?>(null) }
    nuovaBozza?.let { start ->
        AlertDialog(
            onDismissRequest = { nuovaBozza = null },
            title = { Text("Scartare la bozza in sospeso?") },
            text = { Text("Per iniziarne una nuova, quella in sospeso si scarta.") },
            confirmButton = {
                TextButton(onClick = {
                    nuovaBozza = null
                    pendingDraft?.let { onDiscardDraft(it.id) }
                    onOpenDraft(start)
                }) { Text("Scarta") }
            },
            dismissButton = { TextButton(onClick = { nuovaBozza = null }) { Text("Annulla") } },
        )
    }
    val ingresso by vm.input.collectAsState()
    val scatto by vm.photo.collectAsState()
    when (ingresso) {
        InsertInput.PHOTO -> Dialog(
            onDismissRequest = vm::closeInput,
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) { CaptureScreen(onPhoto = vm::photoTaken, onClose = vm::closeInput) }
        InsertInput.PHRASE, InsertInput.VOICE -> PhraseSheet(
            hasPhoto = scatto != null,
            highlightVoice = ingresso == InsertInput.VOICE,
            onlineAccepted = vm.dictationOnlineAccepted,
            onDeviceFails = vm.onDeviceDictationFails,
            onOnlineAccepted = vm::rememberDictationOnline,
            onOnDeviceFailed = vm::rememberOnDeviceDictationFails,
            onAnalyze = { frase ->
                val start = DraftStart(scatto, frase)
                vm.closeInput()
                // Una sola bozza alla volta: quella in sospeso si scarta solo se l'utente lo conferma
                if (pendingDraft == null) onOpenDraft(start) else nuovaBozza = start
            },
            onDismiss = vm::closeInput,
        )
        null -> Unit
    }
    LaunchedEffect(vm) {
        while (true) {
            vm.refresh()
            delay(AGGIORNA_OROLOGIO_MS)
        }
    }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize()) {
            TypeGlow(colori.glow)
            Column(Modifier.fillMaxSize().swipeToChangeKind(ui.kind, vm::selectKind)) {
                RigaStato(offline, ui.pending, onOpenMenu)
                Column(
                    Modifier.weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Totali(ui, vm.monthName())
                    pendingDraft?.let { BozzaInSospeso(it, onResume = { onResumeDraft(it.id) }, onDiscard = { onDiscardDraft(it.id) }) }
                    if (pendingDrafts.size > 1) AltreBozze(pendingDrafts.size) { elencoBozze = true }
                    if (waitingDrafts > 0) InAttesaDelPc(waitingDrafts, onRetryWaiting, onWaitingOnPhone)
                    TypeSelector(ui.kind, vm::selectKind)
                    Box(Modifier.weight(1f).fillMaxWidth()) {
                        when {
                            // Il database non ha ancora risposto: niente messaggi che sparirebbero subito
                            !ui.loaded -> Unit
                            !ui.hasData -> EmptyState(
                                Icons.Rounded.CloudDownload,
                                "Ancora nessun dato",
                                "Scarica i dati da casa per iniziare",
                            )
                            ui.entries.isEmpty() -> EmptyState(
                                Icons.Rounded.Repeat,
                                "Nessuna abituale",
                                "Le spese che ripeti appariranno qui",
                            )
                            else -> Abituali(
                                entries = ui.entries,
                                salvataggi = salvataggi,
                                onTap = vm::tap,
                                onLongPress = { apriImporto(it, ui.kind) },
                            )
                        }
                    }
                    BarraInBasso(
                        onImporto = { onOpenAmount(null, ui.kind) },
                        colori = colori,
                        onInput = vm::open,
                    )
                }
            }
            SaveSnackbar(
                conferma,
                Modifier
                    .align(Alignment.BottomCenter)
                    .padding(start = 16.dp, end = 16.dp, bottom = 84.dp),
            )
        }
    }
}

@Composable
private fun RigaStato(offline: Boolean, pending: Int, onOpenMenu: () -> Unit) {
    MonetaTopBar("Inserisci", TopBarNav.MENU, onOpenMenu) {
        statusText(offline, pending)?.let { testo ->
            Icon(
                if (offline) Icons.Rounded.CloudOff else Icons.Rounded.CloudUpload,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(14.dp),
            )
            Spacer(Modifier.width(4.dp))
            Text(testo, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
        }
    }
}

/** "Oggi" con il contatore animato e, sotto, il mese confrontato con lo stesso tratto del precedente. */
@Composable
private fun Totali(ui: InsertUi, mese: String) {
    Column {
        Text("Oggi", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        AnimatedAmount(ui.todayCents, MaterialTheme.typography.displaySmall)
        val variazione = monthChangeText(ui.monthCents, ui.prevMonthSameSpanCents)
        val inCalo = ui.monthCents < ui.prevMonthSameSpanCents
        Text(
            buildAnnotatedString {
                append("$mese ${formatCents(ui.monthCents)}")
                if (variazione != null) {
                    append(" · ")
                    // Lime solo per la variazione favorevole; un aumento resta neutro, mai rosso
                    if (inCalo) {
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.secondary)) { append(variazione) }
                    } else {
                        append(variazione)
                    }
                    append(" sul mese scorso")
                }
            },
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Abituali(
    entries: List<QuickEntry>,
    salvataggi: Map<String, Int>,
    onTap: (QuickEntry) -> Unit,
    onLongPress: (QuickEntry) -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        items(entries, key = { it.key }) { entry ->
            // Il conteggio al momento in cui la tessera entra in composizione non va rigiocato:
            // si passa a QuickTile solo ciò che è successo dopo.
            val giaVisti = remember { salvataggi[entry.key] ?: 0 }
            QuickTile(
                entry = entry,
                onClick = { onTap(entry) },
                onLongClick = { onLongPress(entry) },
                flash = (salvataggi[entry.key] ?: 0) - giaVisti,
            )
        }
    }
}

@Composable
private fun BarraInBasso(onImporto: () -> Unit, colori: KindColors, onInput: (InsertInput) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onImporto,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colori.fill, contentColor = colori.onFill),
            modifier = Modifier.weight(1f).height(56.dp),
        ) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Importo", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        PulsanteIngresso(Icons.Rounded.Edit, "Scrivi") { onInput(InsertInput.PHRASE) }
        PulsanteIngresso(Icons.Rounded.PhotoCamera, "Foto") { onInput(InsertInput.PHOTO) }
        PulsanteIngresso(Icons.Rounded.Mic, "Voce") { onInput(InsertInput.VOICE) }
    }
}

@Composable
private fun PulsanteIngresso(icon: ImageVector, descrizione: String, onClick: () -> Unit) {
    FilledIconButton(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.size(48.dp),
    ) {
        Icon(icon, contentDescription = descrizione)
    }
}

/** "N bozze in sospeso" con Vedi, che apre l'elenco di tutte. */
@Composable
private fun AltreBozze(count: Int, onOpen: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$count bozze in sospeso", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpen) { Text("Vedi") }
        }
    }
}

/** "N bozze in attesa del PC" con Riprova ora e Analizza sul telefono (la più vecchia). */
@Composable
private fun InAttesaDelPc(count: Int, onRetry: () -> Unit, onPhone: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
        Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 4.dp)) {
            Text(
                if (count == 1) "1 bozza in attesa del PC" else "$count bozze in attesa del PC",
                style = MaterialTheme.typography.bodyMedium,
            )
            androidx.compose.foundation.layout.Row(Modifier.align(Alignment.End)) {
                TextButton(onClick = onPhone) { Text("Analizza sul telefono") }
                TextButton(onClick = onRetry) { Text("Riprova ora") }
            }
        }
    }
}

/** "Bozza in sospeso · <negozio>" con Riprendi e Scarta. */
@Composable
private fun BozzaInSospeso(draft: Draft, onResume: () -> Unit, onDiscard: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.large) {
        androidx.compose.foundation.layout.Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                listOfNotNull("Bozza in sospeso", draft.place).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onDiscard) { Text("Scarta") }
            TextButton(onClick = onResume) { Text("Riprendi") }
        }
    }
}
