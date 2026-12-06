package it.finanze.app.ui.amount

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.PersonRow
import it.finanze.app.domain.personColor
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement

/**
 * Scelta della persona che ha pagato (chip Debito, spec 3b.2 §5.6), nello stile di [RicercaNegozi]: ricerca, in cima le
 * più usate come conto di spesa negli ultimi 90 giorni, poi tutte A–Z. Un nome che non c'è offre "+ Aggiungi" (crea la
 * persona con i valori predefiniti); "Nessuna" toglie la persona. Toccare quella scelta la toglie.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PersonSearch(
    recenti: List<PersonRow>,
    persone: List<PersonRow>,
    scelta: String?,
    onAdd: (String) -> Unit,
    onSelect: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var testo by rememberSaveable { mutableStateOf("") }
    val chiave = normalizza(testo.trim())
    val idRecenti = recenti.map { it.id }.toSet()
    val trovate = persone.filter { chiave.isEmpty() || chiave in normalizza(it.name) }
    val nuovo = testo.trim()
    val aggiungi = nuovo.isNotEmpty() && persone.none { normalizza(it.name.trim()) == chiave }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).navigationBarsPadding()) {
            OutlinedTextField(
                value = testo,
                onValueChange = { testo = it },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                placeholder = { Text("Cerca una persona") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn(Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                if (aggiungi) item(key = "aggiungi") { RigaAggiungiPersona(nuovo) { onAdd(nuovo) } }
                if (scelta != null) item(key = "nessuna") { RigaNessuna { onSelect(null) } }
                if (chiave.isEmpty() && recenti.isNotEmpty()) {
                    item(key = "t-recenti") { TitoloPersone("Le più usate") }
                    items(recenti, key = { "r-" + it.id }) { p -> RigaPersona(p, p.id == scelta, onSelect) }
                    item(key = "t-tutte") { TitoloPersone("Tutte") }
                }
                val resto = if (chiave.isEmpty()) trovate.filter { it.id !in idRecenti } else trovate
                items(resto, key = { it.id }) { p -> RigaPersona(p, p.id == scelta, onSelect) }
                if (trovate.isEmpty() && !aggiungi) {
                    item(key = "vuoto") {
                        Text(
                            "Nessuna persona trovata",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(vertical = 24.dp),
                        )
                    }
                }
            }
            Box(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun RigaAggiungiPersona(nome: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Text("+ Aggiungi «$nome»", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun RigaNessuna(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onClick).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Close, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("Nessuna", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun TitoloPersone(testo: String) {
    Text(
        testo,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp, start = 4.dp),
    )
}

@Composable
private fun RigaPersona(p: PersonRow, scelta: Boolean, onSelect: (String?) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clickable(onClickLabel = if (scelta) "Togli la persona" else null) { onSelect(if (scelta) null else p.id) }
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(Icons.Rounded.Person, contentDescription = null, tint = Color(personColor(p.colorHex)))
        Text(p.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        if (scelta) Icon(Icons.Rounded.Check, contentDescription = "Scelta", tint = MaterialTheme.colorScheme.primary)
    }
}
