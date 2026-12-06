package it.finanze.app.ui.people

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.PersonMove
import it.finanze.app.ui.amount.whenText
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.Keypad
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.form.SceltaDataOra
import java.time.ZoneId

/** Titolo del foglio: "Debito con Alberto" o "Credito da Alberto". */
fun moveTitle(move: PersonMove, personName: String): String = when (move) {
    PersonMove.DEBITO -> "Debito con $personName"
    PersonMove.CREDITO -> "Credito da $personName"
}

/**
 * Foglio Debito/Credito (spec 3b.2 §5.3): importo con il tastierino di "+ Importo", il conto dell'utente, quando
 * (adesso, o data e ora scelte) e una nota facoltativa. Salva resta spento finché l'importo è 0.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PersonMoveSheet(
    personName: String,
    ui: MoveUi,
    zone: ZoneId,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onAccount: (String) -> Unit,
    onTime: (Long) -> Unit,
    onNote: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
) {
    var sceltaData by rememberSaveable { mutableStateOf(false) }
    val adesso = System.currentTimeMillis() / 1000
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(moveTitle(ui.move, personName), style = MaterialTheme.typography.titleMedium)
            AmountDisplay(ui.input.display, ui.input.isZero)
            Keypad(onKey = onKey, onBackspace = onBackspace)
            Etichetta("Conto")
            if (ui.accounts.isEmpty()) {
                Text("Nessun conto disponibile", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ui.accounts.forEach { c -> MonetaChip(c.name, null, selected = c.id == ui.accountId, onClick = { onAccount(c.id) }) }
                }
            }
            Etichetta("Quando")
            OutlinedButton(onClick = { sceltaData = true }, shape = MaterialTheme.shapes.medium) {
                Icon(Icons.Rounded.Schedule, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(whenText(ui.time, adesso, zone))
            }
            OutlinedTextField(
                value = ui.note,
                onValueChange = onNote,
                placeholder = { Text("Nota (facoltativa), es. gelato") },
                singleLine = true,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth(),
            )
            ui.error?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = onSave,
                enabled = ui.canSave,
                shape = MaterialTheme.shapes.medium,
                modifier = Modifier.fillMaxWidth().height(52.dp),
            ) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Salva", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (sceltaData) {
        SceltaDataOra(
            start = ui.time ?: adesso,
            zone = zone,
            onPick = {
                sceltaData = false
                onTime(it)
            },
            onDismiss = { sceltaData = false },
        )
    }
}

@Composable
private fun Etichetta(testo: String) {
    Text(testo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
