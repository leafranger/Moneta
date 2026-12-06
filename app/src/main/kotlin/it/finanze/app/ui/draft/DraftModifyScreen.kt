package it.finanze.app.ui.draft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.AmountInput
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.ui.amount.AmountChoices
import it.finanze.app.ui.amount.RicercaNegozi
import it.finanze.app.ui.category.CategoryPickerSheet
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.form.Gruppo
import it.finanze.app.ui.form.KeypadSheet
import it.finanze.app.ui.form.TransactionForm
import it.finanze.app.ui.formatCents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val ORA_MINUTI = DateTimeFormatter.ofPattern("H:mm")

/** Importo della riga come se l'avesse digitato l'utente: 250 → "2,50", 300 → "3". */
private fun testoImporto(cents: Long?): String = when {
    cents == null || cents == 0L -> ""
    cents % 100 == 0L -> "${cents / 100}"
    else -> euroInput(cents)
}

/**
 * Modifica della bozza (spec ritocchi §1): barra "Modifica bozza" con "Fatto" ([onDone]), poi il modulo dell'app con in
 * cima il gruppo "Righe" (testo, importo dal tastierino, ruolo, chi ha pagato, quote; aggiungi ed elimina; il totale
 * dello scontrino, da correggere o togliere quando non torna con le righe) e sotto
 * categoria, negozio, conto, data e tag. Categoria e negozio aprono gli stessi selettori della modifica di una
 * transazione. Ogni cambio passa da [onEdit], che salva la bozza e rifà il riepilogo.
 */
@Composable
fun DraftModifyScreen(
    ui: DraftUi,
    choices: AmountChoices,
    zone: ZoneId,
    onEdit: ((Draft) -> Draft) -> Unit,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val draft = ui.draft ?: return
    var selettore by rememberSaveable { mutableStateOf(false) }
    var ricerca by rememberSaveable { mutableStateOf(false) }
    // Riga di cui si sta correggendo l'importo, e il testo digitato nel tastierino
    var tastierino by rememberSaveable { mutableStateOf<Int?>(null) }
    var importo by rememberSaveable { mutableStateOf("") }
    // Tastierino aperto sul totale dello scontrino (usa anche lui [importo])
    var tastierinoTotale by rememberSaveable { mutableStateOf(false) }
    val people = (ui.catalog?.people.orEmpty().map { PersonRef(it.id, it.name) } + draft.lines.flatMap { it.people + listOfNotNull(it.paidBy) })
        .distinctBy { it.accountId ?: "nuova:" + it.name }
    val azioni = draftFormActions(onEdit, onOpenCategory = { selettore = true }, onOpenPlace = { ricerca = true }, zone = zone)
    // Senza un conto scelto la conferma usa quello predefinito: si mostra quello, come nel riepilogo
    val formUi = draftFormUi(draft.copy(accountId = draft.accountId ?: ui.catalog?.defaultAccountId), choices, zone = zone)

    Column(modifier.fillMaxSize().navigationBarsPadding()) {
        MonetaTopBar("Modifica bozza", TopBarNav.BACK, onDone) {
            TextButton(onClick = onDone) { Text("Fatto", fontWeight = FontWeight.SemiBold) }
        }
        TransactionForm(
            ui = formUi,
            choices = choices,
            rows = DRAFT_ROWS,
            zone = zone,
            now = { System.currentTimeMillis() / 1000 },
            actions = azioni,
            modifier = Modifier.weight(1f).padding(horizontal = 16.dp).imePadding(),
            header = {
                Gruppo("Righe") {
                    draft.lines.forEachIndexed { i, line ->
                        RigaBozza(
                            line = line,
                            people = people,
                            onEdit = { t -> onEdit { d -> if (i < d.lines.size) t(d, i) else d } },
                            onAmount = {
                                importo = testoImporto(line.amountCents)
                                tastierino = i
                            },
                        )
                    }
                    TextButton(onClick = { onEdit { it.addLine() } }) {
                        Icon(Icons.Rounded.Add, contentDescription = null)
                        Spacer(Modifier.width(6.dp))
                        Text("Aggiungi riga")
                    }
                    TotaleScontrino(
                        cents = draft.receiptTotalCents,
                        onOpen = {
                            importo = testoImporto(draft.receiptTotalCents)
                            tastierinoTotale = true
                        },
                        onRemove = { onEdit { it.withReceiptTotal(null) } },
                    )
                }
            },
        )
    }

    tastierino?.let { i ->
        val input = AmountInput(importo)
        KeypadSheet(
            titolo = "Importo",
            input = input,
            onKey = { importo = AmountInput(importo).press(it).text },
            onBackspace = { importo = AmountInput(importo).backspace().text },
            onDismiss = {
                tastierino = null
                val scritto = AmountInput(importo)
                onEdit { d -> d.lines.getOrNull(i)?.let { d.withLine(i, it.text, scritto.cents.takeUnless { scritto.isZero }) } ?: d }
            },
        )
    }

    if (tastierinoTotale) {
        KeypadSheet(
            titolo = "Totale scontrino",
            input = AmountInput(importo),
            onKey = { importo = AmountInput(importo).press(it).text },
            onBackspace = { importo = AmountInput(importo).backspace().text },
            onDismiss = {
                tastierinoTotale = false
                val scritto = AmountInput(importo)
                onEdit { it.withReceiptTotal(scritto.cents.takeUnless { scritto.isZero }) }
            },
        )
    }

    if (selettore) {
        CategoryPickerSheet(
            tree = choices.tree,
            recent = choices.recent,
            selectedId = formUi.categoryId,
            onPick = { id ->
                selettore = false
                onEdit { it.withCategory(id) }
            },
            onDismiss = { selettore = false },
        )
    }

    if (ricerca) {
        RicercaNegozi(
            suggeriti = emptyList(),
            negozi = choices.places,
            scelto = draft.placeTagId,
            ora = ORA_MINUTI.format(Instant.now().atZone(zone)),
            puoAggiungere = choices.placeGroupId != null,
            onAdd = { nome ->
                ricerca = false
                onEdit { it.withNewPlace(nome) }
            },
            onSelect = { id ->
                ricerca = false
                val nome = choices.places.firstOrNull { it.id == id }?.name
                if (nome != null) onEdit { it.withPlace(id, nome) }
            },
            onDismiss = { ricerca = false },
        )
    }
}

/** Una riga della bozza nello stile delle righe del modulo: testo, importo, elimina; ruolo, chi ha pagato e quote. */
@Composable
private fun RigaBozza(line: DraftLine, people: List<PersonRef>, onEdit: ((Draft, Int) -> Draft) -> Unit, onAmount: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = line.text,
                    onValueChange = { t -> onEdit { d, i -> d.withLine(i, t, line.amountCents) } },
                    placeholder = { Text("Voce") },
                    singleLine = true,
                    shape = MaterialTheme.shapes.medium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onAmount) {
                    Text(line.amountCents?.let { formatCents(it) } ?: "Importo", fontWeight = FontWeight.SemiBold)
                }
                IconButton(onClick = { onEdit { d, i -> d.removeLine(i) } }) {
                    Icon(Icons.Rounded.Delete, contentDescription = "Elimina riga", tint = cs.onSurfaceVariant)
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoleChipMenu(line, people, enabled = true) { scelta -> onEdit { d, i -> d.withRole(i, scelta) } }
                Spacer(Modifier.width(12.dp))
                if (line.role != LineRole.IGNORED && line.role != LineRole.OFFERED_BY) {
                    PagatoDa(line.paidBy, people) { p -> onEdit { d, i -> d.withPaidBy(i, p) } }
                }
            }
            if (line.role == LineRole.SPLIT && line.people.isNotEmpty()) {
                val quote = line.shares.takeIf { it.size == line.people.size + 1 } ?: List(line.people.size + 1) { 1 }
                (listOf("Tu") + line.people.map(::personLabel)).forEachIndexed { k, nome ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(nome, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = { onEdit { d, i -> d.withShares(i, quote.mapIndexed { j, q -> if (j == k) q - 1 else q }) } },
                            enabled = quote[k] > 0 && quote.sum() > 1,
                        ) { Icon(Icons.Rounded.Remove, contentDescription = "Meno") }
                        Text(quote[k].toString())
                        IconButton(onClick = { onEdit { d, i -> d.withShares(i, quote.mapIndexed { j, q -> if (j == k) q + 1 else q }) } }) {
                            Icon(Icons.Rounded.Add, contentDescription = "Più")
                        }
                    }
                }
            }
        }
    }
}

/** Il totale dello scontrino: un tocco lo corregge dal tastierino (vuoto = nessuno), "Togli" lo toglie. */
@Composable
private fun TotaleScontrino(cents: Long?, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Totale scontrino", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        if (cents != null) TextButton(onClick = onRemove) { Text("Togli") }
        TextButton(onClick = onOpen) {
            Text(cents?.let { formatCents(it) } ?: "Nessuno", fontWeight = FontWeight.SemiBold)
        }
    }
}

/** Chi ha pagato la riga: l'utente, una persona nota o una scritta a mano con "Nuova persona". */
@Composable
private fun PagatoDa(paidBy: PersonRef?, people: List<PersonRef>, onPick: (PersonRef?) -> Unit) {
    var aperto by remember { mutableStateOf(false) }
    var nuova by remember { mutableStateOf(false) }
    TextButton(onClick = { aperto = true }) { Text("Pagato da " + (paidBy?.let(::personLabel) ?: "te")) }
    DropdownMenu(expanded = aperto, onDismissRequest = { aperto = false }) {
        DropdownMenuItem(text = { Text("Te") }, onClick = { aperto = false; onPick(null) })
        people.forEach { p -> DropdownMenuItem(text = { Text(personLabel(p)) }, onClick = { aperto = false; onPick(p) }) }
        HorizontalDivider()
        DropdownMenuItem(text = { Text("Nuova persona") }, onClick = { aperto = false; nuova = true })
    }
    if (nuova) {
        NewPersonDialog(people, onDone = { p -> nuova = false; onPick(p) }, onDismiss = { nuova = false })
    }
}
