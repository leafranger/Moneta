package it.finanze.app.ui.people

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.domain.personColor
import it.finanze.app.domain.personGlyph
import it.finanze.app.images.pendingIcon
import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.accounts.balanceColor
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.PersonIcon
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.form.Gruppo
import it.finanze.app.ui.form.KeypadSheet
import it.finanze.app.ui.images.LocalSessionStatus

/**
 * Nuova persona o modifica (spec 3b.2 §5.4, §5.5): nome, colore, icona e, solo nella creazione, il saldo iniziale con
 * segno e parole. Salva resta spento con un nome già usato o un colore non valido. [onSaved] riceve l'id della persona.
 */
@Composable
fun PersonEditScreen(
    vm: PersonEditViewModel,
    onClose: () -> Unit,
    onSaved: (String) -> Unit,
    onDeleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tastierino by rememberSaveable { mutableStateOf(false) }
    val sessione = LocalSessionStatus.current is SessionStatus.Valid

    LaunchedEffect(ui.savedId) { ui.savedId?.let(onSaved) }
    LaunchedEffect(ui.deleted) { if (ui.deleted) onDeleted() }
    LaunchedEffect(ui.notFound) { if (ui.notFound) onClose() }

    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            MonetaTopBar(if (ui.isNew) "Nuova persona" else "Modifica persona", TopBarNav.CLOSE, onClose) {
                if (!ui.isNew) {
                    IconButton(onClick = vm::askDelete) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Elimina persona", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                TextButton(onClick = vm::save, enabled = ui.canSave) { Text("Salva", fontWeight = FontWeight.SemiBold) }
            }
            if (!ui.loaded) return@Column
            Column(
                Modifier.weight(1f).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Anteprima: come comparirà nell'elenco
                val glifo = personGlyph(ui.stagedIcon?.let(::pendingIcon) ?: ui.icon, if (ui.stagedIcon != null) 1 else ui.iconType)
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    PersonIcon(glifo, personColor(ui.color.takeIf { ui.colorValid }.orEmpty()), size = 56.dp)
                }
                Gruppo("Nome") {
                    OutlinedTextField(
                        value = ui.name,
                        onValueChange = vm::setName,
                        placeholder = { Text("Es. Alberto") },
                        singleLine = true,
                        isError = ui.nameTaken,
                        supportingText = ui.nameError?.let { { Text(it) } },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Gruppo("Colore") { ColorPicker(ui.color, vm::setColor) }
                Gruppo("Icona") {
                    PersonIconPicker(
                        icon = ui.icon,
                        iconType = ui.iconType,
                        stagedIcon = ui.stagedIcon,
                        colorArgb = personColor(ui.color.takeIf { ui.colorValid }.orEmpty()),
                        customIcons = ui.customIcons,
                        sessionValid = sessione,
                        onIcon = vm::setIcon,
                        onCustomIcon = vm::setCustomIcon,
                        onImage = vm::useImage,
                    )
                }
                if (ui.isNew) {
                    Gruppo("Saldo iniziale") {
                        Surface(onClick = { tastierino = true }, color = MaterialTheme.colorScheme.background, shape = MaterialTheme.shapes.medium) {
                            AmountDisplay(
                                ui.balance.display,
                                ui.balance.isZero,
                                Modifier.padding(vertical = 4.dp),
                                sign = segno(ui),
                                signColor = balanceColor(ui.shownBalance),
                            )
                        }
                        Text(ui.balanceWords, style = MaterialTheme.typography.bodyMedium, color = balanceColor(ui.shownBalance))
                    }
                }
                ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            }
        }
    }

    ui.deleteStep?.let { passo -> DeleteDialog(passo, ui.name, vm) }

    if (tastierino) {
        KeypadSheet(
            titolo = "Saldo iniziale",
            input = ui.balance,
            onKey = vm::balanceKey,
            onBackspace = vm::balanceBackspace,
            onDismiss = { tastierino = false },
            sign = segno(ui),
            signColor = balanceColor(ui.shownBalance),
            onToggleSign = vm::toggleSign,
        )
    }
}

/** Il segno davanti al saldo iniziale: "−" se ti deve, "+" se gli devi, niente a 0 (in pari). */
private fun segno(ui: PersonEditUi): String? = when {
    ui.negative -> "−"
    ui.balance.isZero -> null
    else -> "+"
}

/** Le finestre per eliminare la persona: senza movimenti, con movimenti, e la conferma dello storico. */
@Composable
private fun DeleteDialog(passo: DeleteStep, nome: String, vm: PersonEditViewModel) {
    val rosso = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
    val annulla: @Composable () -> Unit = { TextButton(onClick = vm::dismissDelete) { Text("Annulla") } }
    when (passo) {
        DeleteStep.Simple -> AlertDialog(
            onDismissRequest = vm::dismissDelete,
            title = { Text("Eliminare $nome?") },
            text = { Text("La persona sparisce da Moneta e da ezBookkeeping.") },
            dismissButton = annulla,
            confirmButton = { TextButton(onClick = vm::confirmDelete, colors = rosso) { Text("Elimina") } },
        )
        is DeleteStep.HasMovements -> AlertDialog(
            onDismissRequest = vm::dismissDelete,
            title = { Text("$nome ha dei movimenti") },
            text = { Text("Eliminali prima dallo storico.") },
            dismissButton = annulla,
            confirmButton = { TextButton(onClick = vm::confirmHistory) { Text("Elimina storico") } },
        )
        is DeleteStep.History -> {
            val inizio = if (passo.count > 0) {
                "Spariscono tutti i movimenti di $nome (${passo.count} sul telefono, più quelli che il telefono non mostra) e poi la persona."
            } else {
                "Spariscono tutti i movimenti di $nome, anche quelli che il telefono non mostra, e poi la persona."
            }
            AlertDialog(
                onDismissRequest = vm::dismissDelete,
                title = { Text("Eliminare lo storico di $nome?") },
                text = { Text("$inizio I saldi dei conti usati (per esempio Cash) cambiano e le spese \"Segna debito\" escono dalle uscite. Non si può annullare.") },
                dismissButton = annulla,
                confirmButton = { TextButton(onClick = vm::confirmDelete, colors = rosso) { Text("Elimina") } },
            )
        }
    }
}
