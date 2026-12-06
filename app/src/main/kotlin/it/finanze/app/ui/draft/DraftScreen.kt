package it.finanze.app.ui.draft

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonBalance
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.ReceiptPlan
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.label
import it.finanze.app.domain.shownBalance
import it.finanze.app.ui.accounts.balanceColor
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.MonetaMotion
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val UNKNOWN = "?"
private val ORA = DateTimeFormatter.ofPattern("H:mm")
private val GIORNO = DateTimeFormatter.ofPattern("d MMM", Locale.ITALIAN)

/**
 * "Conferma" è attiva appena la bozza è pronta, anche con campi incerti (decide l'utente), purché ci sia almeno una
 * transazione da registrare.
 */
fun confirmEnabled(ui: DraftUi): Boolean =
    ui.phase == DraftPhase.Ready && ui.draft != null && ui.plan?.txs?.isNotEmpty() == true

/** Avviso quando le righe non tornano con il totale dello scontrino; [cents] è il totale meno la somma delle righe. */
fun mismatchText(cents: Long): String =
    if (cents > 0) "Mancano ${formatCents(cents)} al totale dello scontrino" else "Le righe superano il totale di ${formatCents(cents)}"

/** Nome e saldo dell'etichetta del piano ("Nicola" e "−5,00 € · ti deve 5,00 €"), per colorarli a parte. */
fun personParts(p: PersonBalance): Pair<String, String> = p.label().split(" · ", limit = 2).let { it[0] to it[1] }

/** Giorno e ora della spesa: "oggi 9:38", "ieri 21:05", "1 dic 9:38". */
fun whenText(timeMs: Long, nowMs: Long, zone: ZoneId): String {
    val t = Instant.ofEpochMilli(timeMs).atZone(zone)
    val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    val day = when (t.toLocalDate()) {
        today -> "oggi"
        today.minusDays(1) -> "ieri"
        else -> GIORNO.format(t).replace(".", "")
    }
    return "$day ${ORA.format(t)}"
}

/** Testo della conferma dopo il salvataggio, come in "+ Importo": luogo e quanto esce dall'utente. */
fun draftSaveMessage(draft: Draft, plan: ReceiptPlan): String =
    "${draft.place?.takeIf { it.isNotBlank() } ?: "Scontrino"} · ${formatCents(plan.outOfPocketCents)}"

/**
 * Attesa e riepilogo della bozza. Durante l'attesa: foto con la scansione, anello e diario, righe che entrano una alla
 * volta, e "Annulla" sempre visibile. A bozza pronta: righe con il chip del ruolo, la scheda con la spesa, la barra
 * divisa, le persone, luogo e tag, poi Modifica e Conferma. Con la bozza in attesa del PC di casa: "Riprova ora"
 * ([onRetry]), "Analizza sul telefono" ([onPhone]), "Scarta" ([onCancel]); "Chiudi" ([onClose]) la lascia in attesa.
 */
@Composable
fun DraftScreen(
    ui: DraftUi,
    photo: ByteArray?,
    onCancel: () -> Unit,
    onEdit: () -> Unit,
    onConfirm: () -> Unit,
    onRole: (Int, RoleChoice) -> Unit,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit = {},
    onPhone: () -> Unit = {},
    onClose: () -> Unit = onCancel,
) {
    val waiting = ui.phase != DraftPhase.Ready
    val draft = ui.draft
    val plan = ui.plan
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Bozza", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            if (ui.waiting) TextButton(onClick = onClose) { Text("Chiudi") } else TextButton(onClick = onCancel) { Text("Annulla") }
        }
        if (ui.waiting) {
            Text(ui.diary.lastOrNull()?.text.orEmpty(), modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth()) { Text("Riprova ora") }
            OutlinedButton(onClick = onPhone, modifier = Modifier.fillMaxWidth()) { Text("Analizza sul telefono") }
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Scarta") }
            return@Column
        }
        if (waiting) {
            if (photo != null) {
                ReceiptScan(
                    photo, ui.ocrLines, ui.lit,
                    scanning = ui.phase == DraftPhase.Reading,
                    compact = ui.lines.isNotEmpty(),
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                )
            }
            ProgressDiary(ui.percent, ui.diary, Modifier.padding(vertical = 8.dp))
        } else {
            ReadyHeader()
        }
        if (!waiting && draft == null) {
            Text(ui.notice ?: "Analisi non riuscita", color = MonetaColors.DebtText, modifier = Modifier.padding(vertical = 12.dp))
            Button(onClick = onCancel, modifier = Modifier.fillMaxWidth()) { Text("Chiudi") }
            return@Column
        }
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(22.dp))
                .padding(horizontal = 16.dp, vertical = 14.dp),
        ) {
            if (!waiting) {
                Text("RIGHE · ${ui.lines.size}", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val people = remember(ui.catalog, ui.lines) { knownPeople(ui.catalog, ui.lines) }
            ui.lines.forEachIndexed { i, line ->
                key(i) {
                    LineRow(line, uncertain = plan?.uncertainLines?.contains(i) == true, people, enabled = !waiting) {
                        onRole(i, it)
                    }
                }
            }
            if (draft != null && plan != null && !waiting) {
                Summary(draft, plan, ui.catalog, Modifier.padding(top = 10.dp))
            }
        }
        if (draft != null && plan != null && !waiting) {
            plan.mismatchCents?.let { Alert(mismatchText(it)) }
            ui.notice?.let { Alert(it) }
            Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = onEdit,
                    modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                ) { Text("Modifica", color = MonetaColors.Accent, maxLines = 1, softWrap = false) }
                Button(onClick = onConfirm, enabled = confirmEnabled(ui), modifier = Modifier.weight(1f)) { Text("Conferma") }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** Le persone fra cui scegliere nel menu del ruolo: quelle dell'elenco e quelle nuove già nelle righe. */
private fun knownPeople(catalog: Catalog?, lines: List<DraftLine>): List<PersonRef> =
    ((catalog?.people.orEmpty().map { PersonRef(it.id, it.name) }) + lines.flatMap { it.people + listOfNotNull(it.paidBy) })
        .distinctBy { it.accountId ?: "nuova:${it.name}" }

@Composable
private fun ReadyHeader() {
    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(16.dp).background(MaterialTheme.colorScheme.secondary, CircleShape), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.Check, null, Modifier.size(11.dp), tint = MaterialTheme.colorScheme.onSecondary)
        }
        Text("Pronto · 100%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Una riga della bozza: entra dal basso (con le animazioni ridotte, solo in dissolvenza) e mostra il chip del ruolo. */
@Composable
private fun LineRow(line: DraftLine, uncertain: Boolean, people: List<PersonRef>, enabled: Boolean, onPick: (RoleChoice) -> Unit) {
    val reduced = LocalReducedMotion.current
    val visible = remember { MutableTransitionState(false).apply { targetState = true } }
    val ignored = line.role == LineRole.IGNORED
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val strike = if (ignored) TextDecoration.LineThrough else null
    AnimatedVisibility(
        visibleState = visible,
        enter = if (reduced) fadeIn(tween(MonetaMotion.Fast)) else fadeIn() + slideInVertically { it / 2 },
    ) {
        Column {
            Row(Modifier.padding(vertical = 7.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    line.text, Modifier.weight(1f), fontSize = 13.sp, textDecoration = strike,
                    color = if (ignored) muted else MaterialTheme.colorScheme.onSurface,
                )
                RoleChipMenu(line, people, enabled, onPick)
                Text(
                    line.amountCents?.let { formatCents(it) } ?: UNKNOWN,
                    fontSize = 13.sp,
                    textDecoration = strike,
                    color = when {
                        uncertain || line.amountCents == null -> MonetaColors.DebtText
                        ignored -> muted
                        else -> MaterialTheme.colorScheme.onSurface
                    },
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Summary(draft: Draft, plan: ReceiptPlan, catalog: Catalog?, modifier: Modifier = Modifier) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val uncertain = draft.uncertain
    val accountId = draft.accountId ?: catalog?.defaultAccountId
    val account = catalog?.accounts?.firstOrNull { it.id == accountId }?.name.takeUnless { DraftField.ACCOUNT in uncertain }
    val category = catalog?.categories?.firstOrNull { it.id == draft.categoryId }?.name.takeUnless { DraftField.CATEGORY in uncertain }
    val place = draft.place?.takeIf { it.isNotBlank() }.takeUnless { DraftField.PLACE in uncertain }
    val time = draft.time?.let { whenText(it, System.currentTimeMillis(), ZoneId.systemDefault()) }
        .takeUnless { DraftField.TIME in uncertain }
    Column(modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(18.dp)).padding(14.dp)) {
        Text("LA TUA SPESA", fontSize = 10.5.sp, letterSpacing = 0.4.sp, color = muted)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
            Text(formatCents(plan.outOfPocketCents), fontSize = 30.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
            Text(withUnknown("da ", account), fontSize = 12.sp, color = muted, modifier = Modifier.alignByBaseline())
        }
        if (plan.segments.isNotEmpty()) SplitBar(plan.segments)
        for (p in plan.people) PersonRow(p)
        HorizontalDivider(Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.2f), RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Rounded.ShoppingCart, null, tint = MonetaColors.Accent) }
            Column(Modifier.weight(1f)) {
                Text(withUnknown("", place), fontSize = 14.sp, fontWeight = FontWeight.Bold)
                Text(
                    buildAnnotatedString {
                        append(withUnknown("", category))
                        append(" · ")
                        append(withUnknown("", time))
                    },
                    fontSize = 11.5.sp,
                    color = muted,
                )
            }
        }
        val names = draft.lines.flatMap { it.people + listOfNotNull(it.paidBy) }
            .distinctBy { it.accountId ?: "nuova:" + it.name }.map(::personLabel)
        val tags = draft.tagIds.mapNotNull { id -> catalog?.tags?.firstOrNull { it.id == id }?.name }
        if (names.isNotEmpty() || tags.isNotEmpty()) {
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                names.forEach { TagChip("👥 $it") }
                tags.forEach { TagChip("🏷 $it") }
            }
        }
    }
}

/** [prefix] e il valore, o "?" arancio se il valore è incerto o manca. */
private fun withUnknown(prefix: String, value: String?): AnnotatedString = buildAnnotatedString {
    append(prefix)
    if (value != null) append(value) else withStyle(SpanStyle(color = MonetaColors.DebtText)) { append(UNKNOWN) }
}

/** "Nicola · −5,00 € · ti deve 5,00 €" con i colori della scheda Debiti: ti deve lime, gli devi arancio, in pari neutro. */
@Composable
private fun PersonRow(p: PersonBalance) {
    val (name, balance) = personParts(p)
    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(name, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        Text("·", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(balance, fontSize = 13.sp, color = balanceColor(shownBalance(p.cents)))
    }
}

@Composable
private fun TagChip(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp)).padding(horizontal = 9.dp, vertical = 3.dp),
    )
}

@Composable
private fun Alert(text: String) {
    Text(
        text,
        color = MonetaColors.AlertText,
        fontSize = 13.sp,
        modifier = Modifier.fillMaxWidth().padding(top = 10.dp).background(MonetaColors.AlertBg, RoundedCornerShape(12.dp)).padding(12.dp),
    )
}
