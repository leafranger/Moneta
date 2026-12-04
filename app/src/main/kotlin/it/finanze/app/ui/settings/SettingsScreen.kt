package it.finanze.app.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.ZoneId
import it.finanze.app.domain.QuickEntry
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.session.SessionStatus
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.components.tileAmountText
import it.finanze.app.ui.components.vector
import it.finanze.app.ui.formatLocal
import it.finanze.app.ui.status.statusUi
import it.finanze.app.ui.theme.MonetaColors

/**
 * Impostazioni (spec §8.8): sicurezza, inserimento, sincronizzazione, intelligenza, aspetto e
 * cancellazione dei dati. Assorbe la vecchia scheda Stato.
 */
@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    syncState: SyncState,
    tokenFingerprint: String?,
    onBack: () -> Unit,
    onSyncNow: () -> Unit,
    onReplaceToken: () -> Unit,
    onWipe: () -> Unit,
    onLogin: () -> Unit,
    onLoggedOut: () -> Unit,
    modifier: Modifier = Modifier,
    scrollToSync: Boolean = false,
    onOpenProblem: (SyncProblem) -> Unit = {},
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var confermaCancella by rememberSaveable { mutableStateOf(false) }
    var confermaEsci by rememberSaveable { mutableStateOf(false) }
    var confermaFoto by rememberSaveable { mutableStateOf(false) }
    val scroll = rememberScrollState()
    var sincronizzazioneY by remember { mutableStateOf<Int?>(null) }
    // Aperta dal menu "Sincronizzazione": scorre alla sezione appena se ne conosce la posizione
    LaunchedEffect(scrollToSync, sincronizzazioneY) {
        val y = sincronizzazioneY
        if (scrollToSync && y != null) scroll.scrollTo(y)
    }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            MonetaTopBar("Impostazioni", TopBarNav.BACK, onBack)
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
            ) {
                Sezione("Sicurezza")
                Voce("Blocca dopo", "senza usare l'app")
                Opzioni(UserPrefs.LOCK_OPTIONS, ui.lockSeconds, ::etichettaBlocco, vm::setLockTimeout)

                Sezione("Inserimento")
                Voce("Spese abituali", "fissa in cima o togli il salvataggio con un tocco")
                if (ui.entries.isEmpty()) {
                    Text(
                        "Nessuna abituale per ora",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                ui.entries.forEach { voce ->
                    RigaAbituale(voce, onTogglePin = { vm.togglePinned(voce.key) }, onDirectSave = { vm.setDirectSave(voce.key, it) })
                }
                Voce("Conto predefinito", ui.accounts.firstOrNull { it.id == ui.defaultAccountId }?.name ?: "non scelto")
                ui.accounts.forEach { conto ->
                    RigaScelta(conto.name, selected = conto.id == ui.defaultAccountId) { vm.setDefaultAccount(conto.id) }
                }
                Voce("Annulla disponibile per", "${ui.undoSeconds} secondi")
                Opzioni(UserPrefs.UNDO_OPTIONS, ui.undoSeconds, { "$it s" }, vm::setUndoSeconds)
                RigaInterruttore("Mostra il fuso orario nei moduli", "nella modifica e nei Dettagli", ui.showTimeZone, vm::setShowTimeZone)

                Sezione("Account web")
                Voce("Stato", accountLine(ui.session, ZoneId.systemDefault()))
                if (ui.session is SessionStatus.Valid) {
                    OutlinedButton(onClick = { confermaEsci = true }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Esci") }
                } else {
                    Button(onClick = onLogin, modifier = Modifier.padding(vertical = 8.dp)) { Text("Accedi") }
                }
                Voce("Tieni le foto per", if (ui.photoDays == 0) "sempre" else "${ui.photoDays} giorni")
                Opzioni(UserPrefs.PHOTO_DAYS_OPTIONS, ui.photoDays, { if (it == 0) "Sempre" else "$it giorni" }, vm::setRetention)
                Voce("Spazio delle foto", formatBytes(ui.photoBytes))
                OutlinedButton(onClick = { confermaFoto = true }, modifier = Modifier.padding(vertical = 8.dp)) { Text("Libera spazio") }

                Sezione("Sincronizzazione", Modifier.onGloballyPositioned { sincronizzazioneY = it.positionInParent().y.toInt() })
                Voce("Stato", statusUi(syncState, ui.lastPull).message)
                Voce("Ultimo aggiornamento", ui.lastPull?.let(::formatLocal) ?: "mai")
                Voce("In coda", if (ui.pending == 0) "nessuna spesa da inviare" else "${ui.pending} da inviare")
                if (ui.pendingPlaces > 0) Voce("Negozi in coda", "${ui.pendingPlaces} da creare sul server")
                ui.lastPushError?.let { Voce("Ultimo errore", it) }
                if (ui.problemList.isNotEmpty()) {
                    Text(
                        "Da controllare",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    ui.problemList.forEach { RigaProblema(it, onClick = { p -> onOpenProblem(p) }) }
                }
                Button(onClick = onSyncNow, enabled = syncState != SyncState.Running, modifier = Modifier.padding(vertical = 8.dp)) {
                    Text("Sincronizza ora")
                }
                Voce("Token del telefono", tokenFingerprint?.let { "impronta $it" } ?: "non caricato")
                OutlinedButton(onClick = onReplaceToken, modifier = Modifier.padding(vertical = 8.dp)) { Text("Sostituisci token") }

                Sezione("Intelligenza")
                Voce("Modello per testo e scontrini", "In arrivo", Modifier.alpha(0.5f))

                Sezione("Aspetto")
                RigaInterruttore("Animazioni ridotte", "solo dissolvenze brevi", ui.reducedMotion, vm::setReducedMotion)

                HorizontalDivider(Modifier.padding(vertical = 16.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh)
                TextButton(onClick = { confermaCancella = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text("Cancella tutti i dati dal telefono", color = MaterialTheme.colorScheme.tertiary, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }

    if (confermaEsci) {
        AlertDialog(
            onDismissRequest = { confermaEsci = false },
            title = { Text("Uscire dall'account web?") },
            text = { Text("Le foto già salvate restano.") },
            confirmButton = { TextButton(onClick = { confermaEsci = false; vm.logout(onLoggedOut) }) { Text("Esci") } },
            dismissButton = { TextButton(onClick = { confermaEsci = false }) { Text("Annulla") } },
        )
    }

    if (confermaFoto) {
        AlertDialog(
            onDismissRequest = { confermaFoto = false },
            title = { Text("Cancellare le foto salvate?") },
            text = { Text("Si riscaricano alla prossima sincronizzazione da casa.") },
            confirmButton = { TextButton(onClick = { confermaFoto = false; vm.clearPictures() }) { Text("Cancella") } },
            dismissButton = { TextButton(onClick = { confermaFoto = false }) { Text("Annulla") } },
        )
    }

    if (confermaCancella) {
        AlertDialog(
            onDismissRequest = { confermaCancella = false },
            title = { Text("Cancellare i dati locali?") },
            text = { Text(wipeWarning(ui.pending)) },
            confirmButton = { TextButton(onClick = { confermaCancella = false; onWipe() }) { Text("Cancella") } },
            dismissButton = { TextButton(onClick = { confermaCancella = false }) { Text("Annulla") } },
        )
    }
}

private fun etichettaBlocco(secondi: Int) = if (secondi < 60) "$secondi s" else "${secondi / 60} min"

@Composable
private fun Sezione(titolo: String, modifier: Modifier = Modifier) {
    Text(
        titolo,
        style = MaterialTheme.typography.labelLarge,
        color = MonetaColors.Accent,
        modifier = modifier.padding(top = 24.dp, bottom = 4.dp),
    )
}

@Composable
private fun Voce(titolo: String, dettaglio: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp)) {
        Text(titolo, style = MaterialTheme.typography.bodyLarge)
        Text(dettaglio, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Una transazione ferma in coda: titolo e motivo; toccarla apre il conflitto o il dettaglio. */
@Composable
private fun RigaProblema(problema: SyncProblem, onClick: (SyncProblem) -> Unit) {
    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable { onClick(problema) }.padding(vertical = 8.dp)) {
        Text(problema.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            problema.reason,
            style = MaterialTheme.typography.bodySmall,
            color = if (problema.conflict) MonetaColors.Waiting else MaterialTheme.colorScheme.error,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Opzioni(valori: List<Int>, scelto: Int, etichetta: (Int) -> String, onScegli: (Int) -> Unit) {
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        valori.forEach { v ->
            MonetaChip(etichetta(v), icon = null, selected = v == scelto, onClick = { onScegli(v) }, modifier = Modifier.heightIn(min = 48.dp))
        }
    }
}

@Composable
private fun RigaAbituale(voce: QuickEntry, onTogglePin: () -> Unit, onDirectSave: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(voce.icon.vector(), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(listOfNotNull(voce.label, voce.place).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, maxLines = 1)
            Text(
                tileAmountText(voce) + if (voce.directSave) " · si salva con un tocco" else " · apre il tastierino",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        IconButton(onClick = onTogglePin) {
            Icon(
                Icons.Rounded.PushPin,
                contentDescription = if (voce.pinned) "Sblocca ${voce.label}" else "Fissa ${voce.label}",
                tint = if (voce.pinned) MonetaColors.Accent else MaterialTheme.colorScheme.outline,
            )
        }
        // Senza importo fisso il tocco apre sempre il tastierino: niente da scegliere
        Switch(checked = voce.directSave, onCheckedChange = onDirectSave, enabled = voce.amountCents != null)
    }
}

@Composable
private fun RigaScelta(testo: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .selectable(selected = selected, onClick = onClick, role = Role.RadioButton),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Spacer(Modifier.width(12.dp))
        Text(testo, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun RigaInterruttore(titolo: String, dettaglio: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Switch) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(titolo, style = MaterialTheme.typography.bodyLarge)
            Text(dettaglio, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

/**
 * Testo della conferma "Cancella tutti i dati dal telefono". In questa fase le spese inserite sul
 * telefono restano solo qui finché non vengono inviate: se ce ne sono in coda, si dice che si perdono.
 */
fun wipeWarning(pending: Int): String {
    val base = "Token e copia dei dati su questo telefono verranno cancellati. I dati sul server restano."
    return when {
        pending <= 0 -> base
        pending == 1 -> "$base 1 spesa non ancora inviata al server andrà persa."
        else -> "$base $pending spese non ancora inviate al server andranno perse."
    }
}
