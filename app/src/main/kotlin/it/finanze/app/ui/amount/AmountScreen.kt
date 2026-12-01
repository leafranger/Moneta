package it.finanze.app.ui.amount

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.MoreHoriz
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.Keypad
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.TypeSelector
import it.finanze.app.ui.components.swipeToChangeKind
import it.finanze.app.ui.components.vector
import java.text.Normalizer
import kotlinx.coroutines.launch

/**
 * Spesa nuova (spec §8.2): tipo, importo dal tastierino, chip suggeriti, Adesso · conto · Dettagli, Salva.
 * Dopo il salvataggio chiama [onSaved] con il localId e il testo della conferma: la shell torna a
 * Inserisci e mostra lì la conferma con "Annulla".
 */
@Composable
fun AmountScreen(
    vm: AmountViewModel,
    onClose: () -> Unit,
    onSaved: (localId: String, message: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val choices by vm.choices.collectAsStateWithLifecycle()
    var dettagli by rememberSaveable { mutableStateOf(false) }
    var ricerca by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier
                .fillMaxSize()
                .swipeToChangeKind(ui.kind, vm::selectKind)
                .padding(horizontal = 16.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, contentDescription = "Chiudi", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TypeSelector(ui.kind, vm::selectKind, Modifier.weight(1f))
            }
            AmountDisplay(ui.input.display, ui.input.isZero, Modifier.padding(top = 14.dp, bottom = 4.dp))

            if (ui.missingData) {
                DatiMancanti()
            } else {
                Text(
                    etichettaChip(ui.kind, vm.suggestedAt),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                RigaChip(ui, onSelect = vm::selectPlace, onAltro = { ricerca = true })
                RigaContesto(
                    quando = whenText(ui.time, vm.now(), vm.zone),
                    conto = ui.accountName ?: "Conto",
                    onClick = { dettagli = true },
                )
            }

            Spacer(Modifier.weight(1f))
            Keypad(onKey = vm::key, onBackspace = vm::backspace)
            missingHint(ui)?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Button(
                onClick = {
                    val messaggio = saveMessage(ui)
                    scope.launch { vm.save()?.let { onSaved(it, messaggio) } }
                },
                enabled = ui.canSave,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp).height(52.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Salva", fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }

    if (dettagli) {
        DetailsSheet(
            ui = ui,
            choices = choices,
            zone = vm.zone,
            now = vm::now,
            onTime = vm::setTime,
            onAccount = vm::setAccount,
            onDestination = vm::setDestination,
            onCategory = vm::setCategory,
            onComment = vm::setComment,
            onDismiss = { dettagli = false },
        )
    }
    if (ricerca) {
        RicercaNegozi(
            negozi = choices.places,
            onSelect = {
                ricerca = false
                if (it != ui.selectedPlaceId) vm.selectPlace(it)
            },
            onDismiss = { ricerca = false },
        )
    }
}

private fun etichettaChip(kind: TxKind, ora: String): String = when (kind) {
    TxKind.EXPENSE -> "Dove? suggeriti per le $ora"
    TxKind.INCOME -> "Categorie più usate"
    TxKind.TRANSFER -> "Da → A, i più usati"
}

@Composable
private fun DatiMancanti() {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.CloudDownload, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "Scarica i dati da casa per iniziare",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Chip suggeriti; per le uscite in fondo c'è "Altro…" che apre la ricerca fra i negozi. */
@Composable
private fun RigaChip(ui: AmountUi, onSelect: (String) -> Unit, onAltro: () -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(end = 8.dp)) {
        items(ui.places, key = { it.id }) { chip ->
            MonetaChip(chip.name, chip.icon.vector(), selected = chip.id == ui.selectedPlaceId, onClick = { onSelect(chip.id) })
        }
        if (ui.kind == TxKind.EXPENSE) {
            item(key = "altro") { MonetaChip("Altro…", Icons.Rounded.Search, selected = false, onClick = onAltro) }
        }
    }
}

/** "Adesso · conto · Dettagli": ognuno apre il foglio dei Dettagli. */
@Composable
private fun RigaContesto(quando: String, conto: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        Contesto(Icons.Rounded.Schedule, quando, onClick)
        Contesto(Icons.Rounded.AccountBalanceWallet, conto, onClick)
        Contesto(Icons.Rounded.MoreHoriz, "Dettagli", onClick)
    }
}

@Composable
private fun Contesto(icon: ImageVector, testo: String, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.heightIn(min = 48.dp),
    ) {
        Row(
            Modifier.padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp))
            Text(testo, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

private fun normalizza(s: String): String =
    Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

/** Ricerca fra i negozi esistenti (tag Luogo); crearne di nuovi arriverà con la fase 2b. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RicercaNegozi(negozi: List<PlaceChip>, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    var testo by rememberSaveable { mutableStateOf("") }
    val trovati = normalizza(testo.trim()).let { q -> negozi.filter { q.isEmpty() || q in normalizza(it.name) } }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            OutlinedTextField(
                value = testo,
                onValueChange = { testo = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Cerca un negozio") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (trovati.isEmpty()) {
                Text(
                    "Negozi nuovi in arrivo: per ora scegli o lascia vuoto",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            } else {
                LazyColumn(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                    items(trovati, key = { it.id }) { n ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { onSelect(n.id) }
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(n.icon.vector(), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(n.name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            Box(Modifier.height(16.dp))
        }
    }
}
