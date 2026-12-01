package it.finanze.app.ui.amount

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.TxKind
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ORA = DateTimeFormatter.ofPattern("HH:mm")
private val GIORNO = DateTimeFormatter.ofPattern("d MMM", Locale.ITALIAN)
private val GIORNO_ANNO = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALIAN)

/** Testo del chip "quando": "Adesso", "Oggi, 09:30", "Ieri, 21:00", "15 lug, 21:00" o con l'anno se diverso. */
fun whenText(time: Long?, now: Long, zone: ZoneId): String {
    if (time == null) return "Adesso"
    val t = Instant.ofEpochSecond(time).atZone(zone)
    val oggi = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    val giorno = when (t.toLocalDate()) {
        oggi -> "Oggi"
        oggi.minusDays(1) -> "Ieri"
        else -> (if (t.year == oggi.year) GIORNO else GIORNO_ANNO).format(t)
    }
    return "$giorno, ${ORA.format(t)}"
}

/**
 * Istante (secondi epoch) del giorno scelto nel DatePicker alle [hour]:[minute] nel fuso [zone].
 * Il DatePicker restituisce la mezzanotte UTC del giorno: si prende solo la data.
 */
fun epochAt(dateUtcMillis: Long, hour: Int, minute: Int, zone: ZoneId): Long {
    val data = Instant.ofEpochMilli(dateUtcMillis).atZone(ZoneOffset.UTC).toLocalDate()
    return ZonedDateTime.of(data, LocalTime.of(hour, minute), zone).toEpochSecond()
}

/** Mezzanotte UTC del giorno locale di [epochSeconds]: il formato che il DatePicker si aspetta. */
private fun mezzanotteUtc(epochSeconds: Long, zone: ZoneId): Long {
    val data: LocalDate = Instant.ofEpochSecond(epochSeconds).atZone(zone).toLocalDate()
    return data.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}

/**
 * Foglio Dettagli di "+ Importo": data e ora (DatePicker poi TimePicker), conto (o Da/A nei
 * trasferimenti), categoria per gruppi e descrizione (al massimo 255 caratteri).
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsSheet(
    ui: AmountUi,
    choices: AmountChoices,
    zone: ZoneId,
    now: () -> Long,
    onTime: (Long?) -> Unit,
    onAccount: (String) -> Unit,
    onDestination: (String) -> Unit,
    onCategory: (String) -> Unit,
    onComment: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var sceltaData by rememberSaveable { mutableStateOf(false) }
    var giornoScelto by rememberSaveable { mutableStateOf<Long?>(null) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Dettagli", style = MaterialTheme.typography.titleLarge)

            Sezione("Quando")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MonetaChip("Adesso", Icons.Rounded.Schedule, selected = ui.time == null, onClick = { onTime(null) })
                MonetaChip(
                    if (ui.time == null) "Scegli data e ora" else whenText(ui.time, now(), zone),
                    Icons.Rounded.CalendarMonth,
                    selected = ui.time != null,
                    onClick = { sceltaData = true },
                )
            }

            val trasferimento = ui.kind == TxKind.TRANSFER
            Sezione(if (trasferimento) "Da" else "Conto")
            Scelte(choices.accounts, ui.accountId, onAccount)
            if (trasferimento) {
                Sezione("A")
                Scelte(choices.accounts.filter { it.id != ui.accountId }, ui.destinationAccountId, onDestination)
            }

            Sezione("Categoria")
            choices.categories.forEach { gruppo ->
                Text(gruppo.name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Scelte(gruppo.children, ui.categoryId, onCategory)
            }

            Sezione("Descrizione")
            OutlinedTextField(
                value = ui.comment,
                onValueChange = onComment,
                placeholder = { Text("Facoltativa") },
                supportingText = { Text("${ui.comment.length}/255") },
                maxLines = 3,
                modifier = Modifier.fillMaxWidth(),
            )

            Button(
                onClick = onDismiss,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp).height(52.dp),
            ) {
                Text("Fatto", fontWeight = FontWeight.SemiBold)
            }
        }
    }

    if (sceltaData) {
        val stato = rememberDatePickerState(initialSelectedDateMillis = mezzanotteUtc(ui.time ?: now(), zone))
        DatePickerDialog(
            onDismissRequest = { sceltaData = false },
            confirmButton = {
                TextButton(onClick = {
                    sceltaData = false
                    giornoScelto = stato.selectedDateMillis
                }) { Text("Avanti") }
            },
            dismissButton = { TextButton(onClick = { sceltaData = false }) { Text("Annulla") } },
        ) {
            DatePicker(stato)
        }
    }

    giornoScelto?.let { giorno ->
        val iniziale = Instant.ofEpochSecond(ui.time ?: now()).atZone(zone)
        val stato = rememberTimePickerState(initialHour = iniziale.hour, initialMinute = iniziale.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { giornoScelto = null },
            confirmButton = {
                TextButton(onClick = {
                    giornoScelto = null
                    onTime(epochAt(giorno, stato.hour, stato.minute, zone))
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { giornoScelto = null }) { Text("Annulla") } },
            text = { TimePicker(stato) },
        )
    }
}

@Composable
private fun Sezione(titolo: String) {
    Text(titolo, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 4.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Scelte(opzioni: List<Option>, scelta: String?, onSelect: (String) -> Unit) {
    if (opzioni.isEmpty()) {
        Text("Nessuna voce disponibile", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        opzioni.forEach { o -> MonetaChip(o.name, null, selected = o.id == scelta, onClick = { onSelect(o.id) }) }
    }
}
