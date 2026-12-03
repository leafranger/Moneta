package it.finanze.app.ui.amount

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.form.DETAILS_ROWS
import it.finanze.app.ui.form.FormActions
import it.finanze.app.ui.form.TransactionForm
import it.finanze.app.ui.form.withTimeZone
import it.finanze.app.ui.formatCents
import java.time.Instant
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
 * Foglio Dettagli di "+ Importo" (spec §14.5, §6.5 della 2b.2): parte al 33% dell'altezza, sfondo oscurato,
 * ombra sul bordo superiore. In testa tipo · importo, il "Cosa" in grande e "Fatto"; sotto, il modulo unico
 * con le righe che la schermata non ha già ([DETAILS_ROWS]: Quando, Conto, Tag, Note, Nascondi importo e,
 * se attivo, il fuso).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DetailsSheet(
    ui: AmountUi,
    choices: AmountChoices,
    zone: ZoneId,
    now: () -> Long,
    showTimeZone: Boolean,
    actions: FormActions,
    onDismiss: () -> Unit,
) {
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

            TransactionForm(
                ui = ui,
                choices = choices,
                rows = DETAILS_ROWS.withTimeZone(showTimeZone),
                zone = zone,
                now = now,
                actions = actions,
                modifier = Modifier.weight(1f).imePadding(),
            )
        }
    }
}
