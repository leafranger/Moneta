package it.finanze.app.ui.amount

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.domain.Items
import it.finanze.app.ui.components.CategoryBadge
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.badge
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.MonetaColors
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

/** Etichetta del tipo per l'intestazione dei Dettagli. */
private fun nomeTipo(kind: TxKind): String = when (kind) {
    TxKind.EXPENSE -> "Uscita"
    TxKind.INCOME -> "Entrata"
    TxKind.TRANSFER -> "Trasferimento"
}

/** Altezza della fascia trasparente sopra il foglio, dove si disegna l'ombra del bordo superiore. */
private val OMBRA = 28.dp
private val FormaFoglio = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)

/**
 * Foglio Dettagli di "+ Importo" (spec §14.5): parte al 33% dell'altezza, sfondo oscurato, ombra sul
 * bordo superiore. In testa tipo · importo, il "Cosa" in grande e "Fatto"; poi Categoria e Dove
 * (aprono il selettore e la ricerca dei negozi), Quando (Adesso / Ieri / Scegli…), Conto (Da e A
 * nei trasferimenti) e Note.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DetailsSheet(
    ui: AmountUi,
    choices: AmountChoices,
    zone: ZoneId,
    now: () -> Long,
    onTime: (Long?) -> Unit,
    onYesterday: () -> Unit,
    onAccount: (String) -> Unit,
    onDestination: (String) -> Unit,
    onOpenCategory: () -> Unit,
    onOpenPlace: () -> Unit,
    onNote: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var sceltaData by rememberSaveable { mutableStateOf(false) }
    var giornoScelto by rememberSaveable { mutableStateOf<Long?>(null) }
    val cs = MaterialTheme.colorScheme
    val altezza = LocalConfiguration.current.screenHeightDp.dp * 0.67f

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        // Il foglio lo disegna il contenuto: così l'ombra può stare sopra il bordo
        shape = RectangleShape,
        containerColor = Color.Transparent,
        scrimColor = Color.Black.copy(alpha = 0.55f),
        dragHandle = null,
        contentWindowInsets = { WindowInsets(0, 0, 0, 0) },
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(OMBRA)
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.45f)))),
        )
        Column(
            Modifier
                .fillMaxWidth()
                .height(altezza)
                .background(cs.surfaceContainerLow, FormaFoglio)
                .navigationBarsPadding()
                .padding(horizontal = 16.dp),
        ) {
            Box(
                Modifier
                    .padding(top = 8.dp, bottom = 10.dp)
                    .size(width = 36.dp, height = 4.dp)
                    .background(cs.outline, RoundedCornerShape(2.dp))
                    .align(Alignment.CenterHorizontally),
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "${nomeTipo(ui.kind)} · ${formatCents(ui.input.cents)}",
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.onSurfaceVariant,
                    )
                    Text(
                        ui.item.trim().ifEmpty { ui.categoryName ?: "Senza nome" },
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(onClick = onDismiss, shape = MaterialTheme.shapes.medium) {
                    Text("Fatto", fontWeight = FontWeight.SemiBold)
                }
            }

            Column(
                Modifier
                    .weight(1f)
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(top = 14.dp, bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Gruppo("Categoria") {
                    val (icona, colore) = ui.category.badge()
                    RigaScelta(
                        icona = { CategoryBadge(icona, colore) },
                        titolo = ui.categoryName ?: "Scegli la categoria",
                        sotto = ui.categoryParentName ?: "Obbligatoria per salvare",
                        onClick = onOpenCategory,
                    )
                }
                if (ui.kind == TxKind.EXPENSE) {
                    Gruppo("Dove") {
                        RigaScelta(
                            icona = { CategoryBadge(Icons.Rounded.Storefront, cs.surfaceContainerHighest) },
                            titolo = ui.placeName ?: "Nessun negozio",
                            sotto = if (ui.placeName == null) "Tocca per sceglierne uno" else usi(ui.placeUses),
                            onClick = onOpenPlace,
                        )
                    }
                }
                Gruppo("Quando") {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MonetaChip("Adesso", Icons.Rounded.Schedule, selected = ui.time == null && !ui.yesterday, onClick = { onTime(null) })
                        MonetaChip("Ieri", null, selected = ui.yesterday, onClick = onYesterday)
                        MonetaChip(
                            if (ui.time == null) "Scegli…" else whenText(ui.time, now(), zone),
                            Icons.Rounded.CalendarMonth,
                            selected = ui.time != null,
                            onClick = { sceltaData = true },
                        )
                    }
                }
                if (ui.kind == TxKind.TRANSFER) {
                    Gruppo("Da") { Scelte(choices.accounts, ui.accountId, onAccount) }
                    Gruppo("A") { Scelte(choices.accounts.filter { it.id != ui.accountId }, ui.destinationAccountId, onDestination) }
                } else {
                    Gruppo("Conto") { Scelte(choices.accounts, ui.accountId, onAccount) }
                }
                Gruppo("Note") {
                    OutlinedTextField(
                        value = ui.note,
                        onValueChange = onNote,
                        placeholder = { Text("Aggiungi una nota…") },
                        // Il limite vale per tutta la descrizione: "Cosa — nota"
                        supportingText = { Text("${Items.compose(ui.item, ui.note).length}/${Items.MAX_DESCRIZIONE}") },
                        maxLines = 3,
                        shape = MaterialTheme.shapes.medium,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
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

private fun usi(n: Int): String = when (n) {
    0 -> "Non usato negli ultimi 90 giorni"
    1 -> "Usato 1 volta"
    else -> "Usato $n volte"
}

/** Gruppo dei Dettagli con la sua etichetta. */
@Composable
private fun Gruppo(etichetta: String, contenuto: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            etichetta.uppercase(Locale.ITALIAN),
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.6.sp,
            color = MonetaColors.Accent,
        )
        contenuto()
    }
}

/** Riga toccabile con icona, titolo, sottotitolo e freccia: apre una scelta a parte. */
@Composable
private fun RigaScelta(icona: @Composable () -> Unit, titolo: String, sotto: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(onClick = onClick, shape = RoundedCornerShape(14.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            icona()
            Column(Modifier.weight(1f)) {
                Text(titolo, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sotto, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant, maxLines = 1)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant)
        }
    }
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
