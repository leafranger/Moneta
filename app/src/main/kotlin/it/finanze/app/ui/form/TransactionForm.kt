package it.finanze.app.ui.form

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Storefront
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Button
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.Items
import it.finanze.app.ui.amount.AmountChoices
import it.finanze.app.ui.amount.AmountUi
import it.finanze.app.ui.amount.AmountViewModel
import it.finanze.app.ui.amount.CampoCosa
import it.finanze.app.ui.amount.Option
import it.finanze.app.ui.amount.SuggerimentiCosa
import it.finanze.app.ui.amount.epochAt
import it.finanze.app.ui.amount.whenText
import it.finanze.app.ui.components.AmountDisplay
import it.finanze.app.ui.components.CategoryIcon
import it.finanze.app.ui.components.Keypad
import it.finanze.app.ui.components.MonetaChip
import it.finanze.app.ui.components.PictureThumbs
import it.finanze.app.ui.images.GalleryScreen
import it.finanze.app.ui.images.LocalPhotoRetentionDays
import it.finanze.app.ui.images.LocalSessionStatus
import it.finanze.app.ui.images.pictureThumbs
import it.finanze.app.ui.images.rememberSavedPicturePaths
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.components.badge
import it.finanze.app.ui.theme.MonetaColors
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.Locale
import kotlin.math.abs

/** Righe del modulo unico (spec §6.5), nell'ordine in cui compaiono. */
enum class FormRow { ITEM, CATEGORY, PLACE, ACCOUNT, WHEN, TIME_ZONE, TAGS, NOTE, HIDE_AMOUNT, PICTURES }

/** Pagina Modifica: tutte le righe. Il fuso si aggiunge con [withTimeZone] se è attivo in Impostazioni. */
val EDIT_ROWS: Set<FormRow> = FormRow.entries.toSet() - FormRow.TIME_ZONE

/** Dettagli di "+ Importo": senza le righe già sulla schermata (Cosa, Categoria, Negozio). */
val DETAILS_ROWS: Set<FormRow> = setOf(FormRow.WHEN, FormRow.ACCOUNT, FormRow.TAGS, FormRow.NOTE, FormRow.HIDE_AMOUNT)

/** Le righe con quella del fuso, se l'impostazione "Mostra il fuso orario nei moduli" è attiva. */
fun Set<FormRow>.withTimeZone(show: Boolean): Set<FormRow> = if (show) this + FormRow.TIME_ZONE else this

/** Scarti da UTC proposti dalla riga Fuso, in minuti: da −12:00 a +14:00 a passi di 15 minuti. */
val UTC_OFFSETS: List<Int> = (-12 * 60..14 * 60 step 15).toList()

/** Scarto da UTC in minuti come testo: 60 → "UTC+01:00", −570 → "UTC-09:30". */
fun utcOffsetText(minutes: Int): String {
    val segno = if (minutes < 0) "-" else "+"
    val m = abs(minutes)
    return "UTC%s%02d:%02d".format(segno, m / 60, m % 60)
}

/**
 * Azioni delle righe del modulo: i setter di [AmountViewModel]. Categoria e negozio aprono i
 * selettori di chi ospita il modulo ([onOpenCategory], [onOpenPlace]).
 */
data class FormActions(
    val onItem: (String) -> Unit,
    val onOpenCategory: () -> Unit,
    val onOpenPlace: () -> Unit,
    /** Null dove il Debito non si sceglie (la bozza): il chip non compare. */
    val onOpenDebt: (() -> Unit)?,
    val onAccount: (String) -> Unit,
    val onDestination: (String) -> Unit,
    val onDestinationKey: (Char) -> Unit,
    val onDestinationBackspace: () -> Unit,
    val onTime: (Long?) -> Unit,
    val onYesterday: () -> Unit,
    val onUtcOffset: (Int) -> Unit,
    val onToggleTag: (String) -> Unit,
    val onNote: (String) -> Unit,
    val onHideAmount: (Boolean) -> Unit,
)

/** Le azioni del modulo collegate a [vm]. */
fun AmountViewModel.formActions(onOpenCategory: () -> Unit, onOpenPlace: () -> Unit, onOpenDebt: () -> Unit): FormActions = FormActions(
    onItem = ::setItem,
    onOpenCategory = onOpenCategory,
    onOpenPlace = onOpenPlace,
    onOpenDebt = onOpenDebt,
    onAccount = ::setAccount,
    onDestination = ::setDestination,
    onDestinationKey = ::destinationKey,
    onDestinationBackspace = ::destinationBackspace,
    onTime = ::setTime,
    onYesterday = ::setYesterday,
    onUtcOffset = ::setUtcOffset,
    onToggleTag = ::toggleTag,
    onNote = ::setNote,
    onHideAmount = ::setHideAmount,
)

/**
 * Modulo unico (spec §4, §6.5): lo stesso nella pagina Modifica e nei Dettagli di "+ Importo", con
 * le sole righe di [rows]. Scorre da sé. Categoria e negozio aprono i selettori di chi lo ospita;
 * data, ora, fuso e importo di arrivo si scelgono qui. [header] va in cima e scorre con il modulo (le righe della bozza).
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun TransactionForm(
    ui: AmountUi,
    choices: AmountChoices,
    rows: Set<FormRow>,
    zone: ZoneId,
    now: () -> Long,
    actions: FormActions,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
) {
    var sceltaData by rememberSaveable { mutableStateOf(false) }
    var sceltaFuso by rememberSaveable { mutableStateOf(false) }
    var tastierinoArrivo by rememberSaveable { mutableStateOf(false) }
    // Le foto a schermo intero in una finestra a parte (un'altra pagina sostituirebbe il modulo e ne perderebbe i dati)
    var galleria by remember { mutableStateOf<Pair<List<String>, Int>?>(null) }
    galleria?.let { (paths, start) ->
        // SecureOn: la finestra del Dialog non eredita FLAG_SECURE dall'activity
        Dialog(
            onDismissRequest = { galleria = null },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, securePolicy = SecureFlagPolicy.SecureOn),
        ) { GalleryScreen(paths, start, onClose = { galleria = null }) }
    }

    Column(
        modifier.verticalScroll(rememberScrollState()).padding(top = 14.dp, bottom = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        header()
        if (FormRow.ITEM in rows) {
            Gruppo("Cosa") {
                CampoCosa(ui.item, actions.onItem)
                if (ui.itemSuggestions.isNotEmpty()) SuggerimentiCosa(ui.itemSuggestions, ui.item, actions.onItem)
            }
        }
        if (FormRow.CATEGORY in rows) {
            Gruppo("Categoria") {
                val (icona, colore) = ui.category.badge()
                RigaScelta(
                    icona = { CategoryIcon(icona, colore) },
                    titolo = ui.categoryName ?: "Scegli la categoria",
                    sotto = ui.categoryParentName ?: "Obbligatoria per salvare",
                    onClick = actions.onOpenCategory,
                )
            }
        }
        // In modifica il negozio già presente si vede (e si può togliere) anche in entrate e trasferimenti
        if (FormRow.PLACE in rows && (ui.kind == TxKind.EXPENSE || ui.showShop)) {
            val nome = if (ui.kind == TxKind.EXPENSE) ui.placeName else ui.shopName
            Gruppo("Dove") {
                RigaScelta(
                    icona = { CategoryIcon(Icons.Rounded.Storefront, null) },
                    titolo = nome ?: "Nessun negozio",
                    sotto = when {
                        nome == null -> "Tocca per sceglierne uno"
                        ui.kind == TxKind.EXPENSE -> usi(ui.placeUses)
                        else -> "Tocca per cambiarlo o toglierlo"
                    },
                    onClick = actions.onOpenPlace,
                )
            }
        }
        if (FormRow.ACCOUNT in rows) {
            if (ui.kind == TxKind.TRANSFER) {
                Gruppo("Da") { Scelte(choices.accounts, ui.accountId, actions.onAccount) }
                Gruppo("A") { Scelte(choices.accounts.filter { it.id != ui.accountId }, ui.destinationAccountId, actions.onDestination) }
                ui.destinationInput?.let { arrivo ->
                    Gruppo("Importo di arrivo") {
                        RigaScelta(
                            icona = {},
                            titolo = arrivo.display,
                            sotto = if (arrivo.isZero) "Conti in valute diverse: obbligatorio" else "Nella valuta del conto di arrivo",
                            onClick = { tastierinoArrivo = true },
                        )
                    }
                }
            } else {
                // Con una persona del Debito nessun conto è scelto: il conto è quello della persona
                Gruppo("Conto") {
                    Scelte(contoChoices(choices.accounts), ui.accountId.takeIf { ui.debtPersonName == null }, actions.onAccount) {
                        val apriDebito = actions.onOpenDebt
                        if (ui.kind == TxKind.EXPENSE && apriDebito != null) {
                            MonetaChip(
                                ui.debtPersonName?.let { "Debito · $it" } ?: "Debito",
                                Icons.Rounded.Person,
                                selected = ui.debtPersonName != null,
                                onClick = apriDebito,
                            )
                        }
                    }
                }
            }
        }
        if (FormRow.WHEN in rows) {
            Gruppo("Quando") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    MonetaChip("Adesso", Icons.Rounded.Schedule, selected = ui.time == null && !ui.yesterday, onClick = { actions.onTime(null) })
                    MonetaChip("Ieri", null, selected = ui.yesterday, onClick = actions.onYesterday)
                    MonetaChip(
                        if (ui.time == null) "Scegli…" else whenText(ui.time, now(), zone),
                        Icons.Rounded.CalendarMonth,
                        selected = ui.time != null,
                        onClick = { sceltaData = true },
                    )
                }
            }
        }
        if (FormRow.TIME_ZONE in rows) {
            Gruppo("Fuso orario") {
                RigaScelta(
                    icona = { CategoryIcon(Icons.Rounded.Public, null) },
                    titolo = ui.utcOffset?.let(::utcOffsetText) ?: "—",
                    sotto = "Tocca per cambiarlo",
                    onClick = { sceltaFuso = true },
                )
            }
        }
        if (FormRow.TAGS in rows && choices.tagSections.isNotEmpty()) {
            choices.tagSections.forEach { sezione ->
                Gruppo(sezione.name) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        sezione.tags.forEach { t ->
                            MonetaChip(t.name, null, selected = t.id in ui.selectedTags, onClick = { actions.onToggleTag(t.id) })
                        }
                    }
                }
            }
            if (ui.tagLimitReached) {
                Text("Al massimo 10 tag", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        if (FormRow.NOTE in rows) {
            Gruppo("Note") {
                OutlinedTextField(
                    value = ui.note,
                    onValueChange = actions.onNote,
                    placeholder = { Text("Aggiungi una nota…") },
                    // Il limite vale per tutta la descrizione: "Cosa — nota"
                    supportingText = { Text("${Items.compose(ui.item, ui.note).length}/${Items.MAX_DESCRIZIONE}") },
                    maxLines = 3,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
        if (FormRow.HIDE_AMOUNT in rows) {
            RigaInterruttore(Icons.Rounded.VisibilityOff, "Nascondi importo", ui.hideAmount, actions.onHideAmount)
        }
        if (FormRow.PICTURES in rows && ui.picturePaths.isNotEmpty()) {
            Gruppo("Foto") {
                // Stesso motivo del dettaglio per le foto che non sono sul telefono
                val salvate = rememberSavedPicturePaths()
                val sessione = LocalSessionStatus.current
                val giorni = LocalPhotoRetentionDays.current
                val adesso = now()
                val miniature = pictureThumbs(ui.picturePaths, salvate, sessione, ui.time ?: adesso, adesso, giorni)
                PictureThumbs(miniature, retentionDays = giorni) { galleria = ui.picturePaths to it }
            }
        }
    }

    if (sceltaData) {
        SceltaDataOra(
            start = ui.time ?: now(),
            zone = zone,
            onPick = {
                sceltaData = false
                actions.onTime(it)
            },
            onDismiss = { sceltaData = false },
        )
    }

    if (sceltaFuso) {
        SceltaFuso(
            scelto = ui.utcOffset,
            onSelect = {
                sceltaFuso = false
                actions.onUtcOffset(it)
            },
            onDismiss = { sceltaFuso = false },
        )
    }

    if (tastierinoArrivo) {
        KeypadSheet(
            titolo = "Importo di arrivo",
            input = ui.destinationInput ?: AmountInput(),
            onKey = actions.onDestinationKey,
            onBackspace = actions.onDestinationBackspace,
            onDismiss = { tastierinoArrivo = false },
        )
    }
}

/**
 * Scelta di data e ora in due passi, prima il giorno e poi l'ora, partendo da [start] (secondi epoch) nel fuso [zone].
 * [onPick] riceve l'istante scelto; [onDismiss] chiude senza scegliere.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SceltaDataOra(start: Long, zone: ZoneId, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    var giornoScelto by rememberSaveable { mutableStateOf<Long?>(null) }
    val giorno = giornoScelto
    if (giorno == null) {
        val stato = rememberDatePickerState(initialSelectedDateMillis = mezzanotteUtc(start, zone))
        DatePickerDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = {
                    // Senza un giorno scelto si chiude, come prima
                    stato.selectedDateMillis?.let { giornoScelto = it } ?: onDismiss()
                }) { Text("Avanti") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
        ) {
            DatePicker(stato)
        }
    } else {
        val iniziale = Instant.ofEpochSecond(start).atZone(zone)
        val stato = rememberTimePickerState(initialHour = iniziale.hour, initialMinute = iniziale.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = onDismiss,
            confirmButton = {
                TextButton(onClick = { onPick(epochAt(giorno, stato.hour, stato.minute, zone)) }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
            text = { TimePicker(stato) },
        )
    }
}

/**
 * Tastierino di "+ Importo" in un foglio, per correggere un importo nel modulo: l'importo in
 * grande, il tastierino e "Fatto".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KeypadSheet(
    titolo: String,
    input: AmountInput,
    onKey: (Char) -> Unit,
    onBackspace: () -> Unit,
    onDismiss: () -> Unit,
    sign: String? = null,
    signColor: Color = Color.Unspecified,
    /** Se c'è, un tasto "−" cambia il segno dell'importo (il saldo iniziale di una persona). */
    onToggleSign: (() -> Unit)? = null,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 16.dp).navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(titolo, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            AmountDisplay(input.display, input.isZero, sign = sign, signColor = signColor)
            if (onToggleSign != null) {
                OutlinedButton(onClick = onToggleSign, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                    Text("− / + Cambia segno", fontWeight = FontWeight.SemiBold)
                }
            }
            Keypad(onKey = onKey, onBackspace = onBackspace)
            Button(onClick = onDismiss, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth().height(52.dp)) {
                Icon(Icons.Rounded.Check, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("Fatto", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

/** Elenco degli scarti da UTC, aperto sul valore scelto. */
@Composable
private fun SceltaFuso(scelto: Int?, onSelect: (Int) -> Unit, onDismiss: () -> Unit) {
    val indice = UTC_OFFSETS.indexOf(scelto).coerceAtLeast(0)
    val lista = rememberLazyListState(initialFirstVisibleItemIndex = (indice - 3).coerceAtLeast(0))
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Annulla") } },
        title = { Text("Fuso orario") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp), state = lista) {
                items(UTC_OFFSETS, key = { it }) { m ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .selectable(selected = m == scelto, onClick = { onSelect(m) }, role = Role.RadioButton),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = m == scelto, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(utcOffsetText(m), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
    )
}

/** Mezzanotte UTC del giorno locale di [epochSeconds]: il formato che il DatePicker si aspetta. */
private fun mezzanotteUtc(epochSeconds: Long, zone: ZoneId): Long {
    val data: LocalDate = Instant.ofEpochSecond(epochSeconds).atZone(zone).toLocalDate()
    return data.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
}

private fun usi(n: Int): String = when (n) {
    0 -> "Non usato negli ultimi 90 giorni"
    1 -> "Usato 1 volta"
    else -> "Usato $n volte"
}

/** Gruppo del modulo con la sua etichetta. */
@Composable
internal fun Gruppo(etichetta: String, contenuto: @Composable () -> Unit) {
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

/** Riga con icona, titolo e interruttore; si tocca tutta. */
@Composable
private fun RigaInterruttore(icona: ImageVector, titolo: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = { onChange(!checked) },
        shape = RoundedCornerShape(14.dp),
        color = cs.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(icona, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(20.dp))
            Text(titolo, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Switch(checked = checked, onCheckedChange = null)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Scelte(
    opzioni: List<Option>,
    scelta: String?,
    onSelect: (String) -> Unit,
    finale: @Composable () -> Unit = {},
) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (opzioni.isEmpty()) {
            Text("Nessuna voce disponibile", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        opzioni.forEach { o -> MonetaChip(o.name, null, selected = o.id == scelta, onClick = { onSelect(o.id) }) }
        finale()
    }
}

/**
 * I conti della riga Conto (uscite, entrate): senza persone. Una spesa "Segna debito" in modifica tiene la persona fra
 * le scelte (serve a Da / A dei trasferimenti), ma qui si vede solo nel chip "Debito · nome".
 */
internal fun contoChoices(accounts: List<Option>): List<Option> = accounts.filterNot { it.person }
