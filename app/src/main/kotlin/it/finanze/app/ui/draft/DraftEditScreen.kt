package it.finanze.app.ui.draft

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.CategoryNode
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.Named
import it.finanze.app.ui.amount.epochAt
import it.finanze.app.ui.category.CategoryPickerSheet
import it.finanze.app.ui.formatCents
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/** Cambia testo e importo della riga [idx]; la riga corretta a mano non è più incerta. */
fun Draft.withLine(idx: Int, text: String, amountCents: Long?): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(text = text, amountCents = amountCents, uncertain = false) else l })

/** Le quote della riga [idx]: la prima è dell'utente, poi una per persona. */
fun Draft.withShares(idx: Int, shares: List<Int>): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(shares = shares) else l })

/** Chi ha pagato la riga [idx]; null = l'utente. */
fun Draft.withPaidBy(idx: Int, person: PersonRef?): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(paidBy = person) else l })

/** Ruolo e persone della riga [idx], come scelti dal menu del ruolo. */
fun Draft.withRole(idx: Int, choice: RoleChoice): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(role = choice.role, people = choice.people, shares = choice.shares) else l })

/** Una riga vuota in fondo, dell'utente. */
fun Draft.addLine(): Draft = copy(lines = lines + DraftLine("", null, LineRole.MINE))

fun Draft.removeLine(idx: Int): Draft = copy(lines = lines.filterIndexed { i, _ -> i != idx })

/** Importo da modificare, senza separatore delle migliaia: 123450 → "1234,50". */
fun euroInput(cents: Long): String = "${cents / 100},${(cents % 100).toString().padStart(2, '0')}"

/**
 * Importo scritto in euro in centesimi; null se non è un importo. La virgola è il decimale ("1.234,50"); senza virgola
 * un punto seguito da 1 o 2 cifre è il decimale ("5.50"), altrimenti i punti separano le migliaia ("1.234").
 */
fun parseEuroCents(text: String): Long? {
    val s = text.trim()
    val decimalePunto = !s.contains(',') && Regex("""\d+\.\d{1,2}""").matches(s)
    val t = if (decimalePunto) s.replace('.', ',') else s.replace(".", "")
    if (!Regex("""\d{1,9}(,\d{0,2})?""").matches(t)) return null
    if (s.contains('.') && !decimalePunto && !Regex("""\d{1,3}(\.\d{3})+(,\d{0,2})?""").matches(s)) return null
    val (euro, cent) = t.split(',').let { it[0] to it.getOrElse(1) { "" } }
    return euro.toLong() * 100 + cent.padEnd(2, '0').toLong()
}

/**
 * Modifica della bozza completa: righe (testo, importo, ruolo, persone, quote, chi ha pagato), conto, categoria,
 * negozio, tag, data e ora. Ogni cambio passa da [onChange], che salva la bozza e rifà il piano.
 */
@Composable
fun DraftEditScreen(
    draft: Draft,
    catalog: Catalog?,
    categoryTree: List<CategoryNode>,
    onChange: ((Draft) -> Draft) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val people = (catalog?.people.orEmpty().map { PersonRef(it.id, it.name) } + draft.lines.flatMap { it.people + listOfNotNull(it.paidBy) })
        .distinctBy { it.accountId ?: "nuova:" + it.name }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Indietro") }
            Text("Modifica bozza", style = MaterialTheme.typography.titleMedium)
        }
        Sezione("Righe")
        draft.lines.forEachIndexed { i, line ->
            RigaModifica(line, people, onChange = { t -> onChange { d -> t(d, i) } })
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
        }
        TextButton(onClick = { onChange { it.addLine() } }) {
            Icon(Icons.Rounded.Add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Aggiungi riga")
        }
        Sezione("Dettagli")
        Dettagli(draft, catalog, categoryTree, onChange, zone)
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Sezione(titolo: String) {
    Text(
        titolo,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
    )
}

@Composable
private fun RigaModifica(line: DraftLine, people: List<PersonRef>, onChange: ((Draft, Int) -> Draft) -> Unit) {
    var importo by rememberSaveable { mutableStateOf<String?>(null) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = line.text,
            onValueChange = { t -> onChange { d, i -> d.withLine(i, t, line.amountCents) } },
            label = { Text("Voce") },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        TextButton(onClick = { importo = line.amountCents?.let(::euroInput) ?: "" }) {
            Text(line.amountCents?.let { formatCents(it) } ?: "Importo")
        }
        IconButton(onClick = { onChange { d, i -> d.removeLine(i) } }) {
            Icon(Icons.Rounded.Delete, contentDescription = "Elimina riga")
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 6.dp)) {
        RoleChipMenu(line, people, enabled = true) { scelta -> onChange { d, i -> d.withRole(i, scelta) } }
        Spacer(Modifier.width(12.dp))
        if (line.role != LineRole.IGNORED && line.role != LineRole.OFFERED_BY) {
            PagatoDa(line.paidBy, people) { p -> onChange { d, i -> d.withPaidBy(i, p) } }
        }
    }
    if (line.role == LineRole.SPLIT && line.people.isNotEmpty()) {
        val quote = line.shares.takeIf { it.size == line.people.size + 1 } ?: List(line.people.size + 1) { 1 }
        (listOf("Tu") + line.people.map(::personLabel)).forEachIndexed { k, nome ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(nome, modifier = Modifier.weight(1f))
                IconButton(
                    onClick = { onChange { d, i -> d.withShares(i, quote.mapIndexed { j, q -> if (j == k) q - 1 else q }) } },
                    enabled = quote[k] > 0 && quote.sum() > 1,
                ) { Icon(Icons.Rounded.Remove, contentDescription = "Meno") }
                Text(quote[k].toString())
                IconButton(onClick = { onChange { d, i -> d.withShares(i, quote.mapIndexed { j, q -> if (j == k) q + 1 else q }) } }) {
                    Icon(Icons.Rounded.Add, contentDescription = "Più")
                }
            }
        }
    }
    importo?.let { testo ->
        var valore by remember { mutableStateOf(testo) }
        val cents = parseEuroCents(valore)
        AlertDialog(
            onDismissRequest = { importo = null },
            title = { Text("Importo") },
            text = {
                OutlinedTextField(
                    value = valore,
                    onValueChange = { valore = it },
                    singleLine = true,
                    isError = valore.isNotBlank() && cents == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onChange { d, i -> d.withLine(i, line.text, cents) }
                        importo = null
                    },
                    enabled = cents != null,
                ) { Text("Fatto") }
            },
            dismissButton = { TextButton(onClick = { importo = null }) { Text("Annulla") } },
        )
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

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun Dettagli(
    draft: Draft,
    catalog: Catalog?,
    categoryTree: List<CategoryNode>,
    onChange: ((Draft) -> Draft) -> Unit,
    zone: ZoneId,
) {
    var categorie by rememberSaveable { mutableStateOf(false) }
    var data by rememberSaveable { mutableStateOf(false) }
    var ora by rememberSaveable { mutableStateOf<Long?>(null) }
    val conti = catalog?.accounts.orEmpty()
    val contoScelto = draft.accountId ?: catalog?.defaultAccountId
    Scelta("Conto", conti.firstOrNull { it.id == contoScelto }?.name ?: "Da scegliere", conti) { c ->
        onChange { it.copy(accountId = c.id, uncertain = it.uncertain - DraftField.ACCOUNT) }
    }
    val categoria = categoryTree.flatMap { it.children }.firstOrNull { it.id == draft.categoryId }?.name
    TextButton(onClick = { categorie = true }) { Text("Categoria: " + (categoria ?: "da scegliere")) }
    OutlinedTextField(
        value = draft.place.orEmpty(),
        onValueChange = { t ->
            val noto = catalog?.places?.firstOrNull { it.name.equals(t.trim(), ignoreCase = true) }
            onChange { it.copy(place = t.ifBlank { null }, placeTagId = noto?.id, uncertain = it.uncertain - DraftField.PLACE) }
        },
        label = { Text("Negozio") },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    val tags = catalog?.tags.orEmpty()
    if (tags.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 8.dp)) {
            tags.forEach { t ->
                val scelto = t.id in draft.tagIds
                FilterChip(
                    selected = scelto,
                    onClick = { onChange { d -> d.copy(tagIds = if (scelto) d.tagIds - t.id else d.tagIds + t.id) } },
                    label = { Text(t.name) },
                )
            }
        }
    }
    TextButton(onClick = { data = true }) {
        Text("Quando: " + (draft.time?.let { whenText(it, System.currentTimeMillis(), zone) } ?: "adesso"))
    }

    if (categorie) {
        CategoryPickerSheet(
            tree = categoryTree,
            recent = emptyList(),
            selectedId = draft.categoryId,
            onPick = { id ->
                categorie = false
                onChange { it.copy(categoryId = id, uncertain = it.uncertain - DraftField.CATEGORY) }
            },
            onDismiss = { categorie = false },
        )
    }
    if (data) {
        val adesso = draft.time ?: System.currentTimeMillis()
        // Il DatePicker lavora in mezzanotti UTC: si passa il giorno locale
        val giorno = Instant.ofEpochMilli(adesso).atZone(zone).toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
        val stato = rememberDatePickerState(initialSelectedDateMillis = giorno)
        DatePickerDialog(
            onDismissRequest = { data = false },
            confirmButton = {
                TextButton(onClick = { data = false; ora = stato.selectedDateMillis ?: giorno }) { Text("Avanti") }
            },
            dismissButton = { TextButton(onClick = { data = false }) { Text("Annulla") } },
        ) { DatePicker(stato) }
    }
    ora?.let { giorno ->
        val attuale = Instant.ofEpochMilli(draft.time ?: System.currentTimeMillis()).atZone(zone)
        val stato = rememberTimePickerState(attuale.hour, attuale.minute, is24Hour = true)
        AlertDialog(
            onDismissRequest = { ora = null },
            text = { TimePicker(stato) },
            confirmButton = {
                TextButton(onClick = {
                    val ms = epochAt(giorno, stato.hour, stato.minute, zone) * 1000
                    ora = null
                    onChange { it.copy(time = ms, uncertain = it.uncertain - DraftField.TIME) }
                }) { Text("Fatto") }
            },
            dismissButton = { TextButton(onClick = { ora = null }) { Text("Annulla") } },
        )
    }
}

@Composable
private fun Scelta(etichetta: String, valore: String, opzioni: List<Named>, onPick: (Named) -> Unit) {
    var aperto by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { aperto = true }, enabled = opzioni.isNotEmpty()) { Text("$etichetta: $valore") }
        DropdownMenu(expanded = aperto, onDismissRequest = { aperto = false }) {
            opzioni.forEach { o -> DropdownMenuItem(text = { Text(o.name) }, onClick = { aperto = false; onPick(o) }) }
        }
    }
}
