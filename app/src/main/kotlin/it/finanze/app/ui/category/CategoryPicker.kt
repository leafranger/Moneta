package it.finanze.app.ui.category

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.IconKey2
import it.finanze.app.ui.components.CategoryIcon
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.vector
import java.util.Locale


/**
 * Selettore di categoria a tutto schermo: ricerca, recenti, principali espandibili (una aperta
 * alla volta, all'inizio quella della selezione) con le sottocategorie in una griglia a 3 colonne.
 * Il chiamante lo mette sopra la pagina, a tutto schermo.
 */
@Composable
fun CategoryPicker(
    tree: List<CategoryNode>,
    recent: List<CategoryNode>,
    selectedId: String?,
    onPick: (String) -> Unit,
    onClose: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    // Segue la selezione anche se l'albero arriva dopo la prima composizione
    val padreScelto = tree.firstOrNull { p -> p.children.any { it.id == selectedId } }?.id
    var aperta by rememberSaveable(padreScelto) { mutableStateOf(padreScelto) }
    val cs = MaterialTheme.colorScheme
    val chiave = query.trim().lowercase(Locale.ITALIAN)

    Column(Modifier.fillMaxSize().background(cs.background)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categoria", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Chiudi") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Cerca categoria") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (chiave.isNotEmpty()) {
            val trovate = tree.flatMap { p ->
                if (p.name.lowercase(Locale.ITALIAN).contains(chiave)) p.children
                else p.children.filter { it.name.lowercase(Locale.ITALIAN).contains(chiave) }
            }
            if (trovate.isEmpty()) {
                EmptyState(Icons.Rounded.SearchOff, "Nessuna categoria", "Prova con un altro nome.")
            } else {
                LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                    item { Griglia(trovate, selectedId, onPick) }
                }
            }
        } else {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (recent.isNotEmpty()) item {
                    Text("Recenti", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(vertical = 8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        recent.forEach { Recente(it, it.id == selectedId) { onPick(it.id) } }
                    }
                    Text("Tutte", style = MaterialTheme.typography.labelLarge, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 4.dp))
                }
                items(tree, key = { it.id }) { padre ->
                    val espansa = padre.id == aperta
                    Row(
                        Modifier.fillMaxWidth().clickable { aperta = if (espansa) null else padre.id }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Badge(padre, 36)
                        Text(padre.name, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(if (espansa) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, contentDescription = if (espansa) "Chiudi" else "Apri", tint = cs.onSurfaceVariant)
                    }
                    if (espansa) Griglia(padre.children, selectedId, onPick)
                }
            }
        }
    }
}

@Composable
private fun Badge(n: CategoryNode, size: Int) {
    Box(Modifier.size(size.dp), contentAlignment = Alignment.Center) {
        CategoryIcon((n.icon ?: IconKey2.OTHER).vector(), n.color?.let { Color(it) }, (size * 0.75f).dp)
    }
}

@Composable
private fun Recente(n: CategoryNode, selezionata: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .border(1.dp, if (selezionata) cs.primary else cs.surfaceContainerHigh, MaterialTheme.shapes.small)
            .background(if (selezionata) cs.primaryContainer else Color.Transparent, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Badge(n, 24)
        Text(n.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}

/** Sottocategorie in righe da 3 colonne. */
@Composable
private fun Griglia(nodi: List<CategoryNode>, selectedId: String?, onPick: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        nodi.chunked(3).forEach { riga ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                riga.forEach { Cella(it, it.id == selectedId, Modifier.weight(1f)) { onPick(it.id) } }
                repeat(3 - riga.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Cella(n: CategoryNode, selezionata: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier
            .border(1.dp, if (selezionata) cs.primary else cs.surfaceContainerHigh, MaterialTheme.shapes.medium)
            .background(if (selezionata) cs.primaryContainer else cs.surfaceContainer, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Badge(n, 40)
        Text(n.name, style = MaterialTheme.typography.labelMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
