package it.finanze.app.ui.category

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import it.finanze.app.ui.theme.LocalReducedMotion
import it.finanze.app.ui.theme.MonetaMotion
import kotlinx.coroutines.launch

private const val SLIDE_MS = 250

/**
 * Selettore di categoria a cassetto in due livelli (spec §15.5): le principali, poi le figlie della
 * principale toccata; la ricerca salta il primo livello. Scegliere una figlia (o un recente) chiama
 * [onPick]. "Indietro" dalle figlie torna alle principali.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CategoryPickerSheet(
    tree: List<CategoryNode>,
    recent: List<CategoryNode>,
    selectedId: String?,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    // La pagina si salva come id della principale: null = elenco delle principali
    var parentId by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val ridotte = LocalReducedMotion.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    // Durante la chiusura animata i tocchi e Indietro non devono scegliere o chiudere una seconda volta
    var chiudendo by remember { mutableStateOf(false) }
    val pagina: PickerPage = parentId?.let { PickerPage.Children(it) } ?: PickerPage.Root

    // Chiude con l'animazione e solo dopo avvisa il chiamante
    fun chiudi(dopo: () -> Unit) {
        if (chiudendo) return
        chiudendo = true
        scope.launch { sheetState.hide() }.invokeOnCompletion { causa ->
            // Annullato: il cassetto sta uscendo dalla composizione, resta utilizzabile
            if (causa == null) dopo() else chiudendo = false
        }
    }
    // Un solo percorso per Indietro (freccia e tasto di sistema): dalle figlie alle principali, da lì chiude
    fun vaiIndietro() {
        when (val prima = pickerBack(pagina)) {
            is PickerPage.Children -> parentId = prima.parentId
            PickerPage.Root -> parentId = null
            null -> chiudi(onDismiss)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        // Dentro il cassetto: è la sua finestra a ricevere il tasto Indietro
        BackHandler { vaiIndietro() }
        AnimatedContent(
            targetState = parentId,
            transitionSpec = {
                val avanti = targetState != null
                if (ridotte) {
                    fadeIn(tween(MonetaMotion.Fast)) togetherWith fadeOut(tween(MonetaMotion.Fast))
                } else {
                    val dir = if (avanti) 1 else -1
                    ContentTransform(
                        slideInHorizontally(tween(SLIDE_MS)) { it * dir } + fadeIn(tween(SLIDE_MS)),
                        slideOutHorizontally(tween(SLIDE_MS)) { -it * dir } + fadeOut(tween(SLIDE_MS)),
                    )
                }
            },
            label = "pagina-categorie",
            modifier = Modifier.fillMaxWidth().fillMaxHeight(0.85f).navigationBarsPadding(),
        ) { id ->
            val padre = tree.firstOrNull { it.id == id }
            if (padre == null) {
                PaginaPrincipali(
                    tree = tree,
                    recent = recent,
                    selectedId = selectedId,
                    query = query,
                    onQuery = { query = it },
                    onOpen = { parentId = it },
                    onPick = { id -> chiudi { onPick(id) } },
                    onDismiss = { chiudi(onDismiss) },
                )
            } else {
                PaginaFiglie(padre, selectedId, onBack = ::vaiIndietro, onPick = { id -> chiudi { onPick(id) } })
            }
        }
    }
}

@Composable
private fun PaginaPrincipali(
    tree: List<CategoryNode>,
    recent: List<CategoryNode>,
    selectedId: String?,
    query: String,
    onQuery: (String) -> Unit,
    onOpen: (String) -> Unit,
    onPick: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val trovate = searchCategories(tree, query)
    val scelta = parentOf(tree, selectedId)
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Categorie", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, contentDescription = "Chiudi") }
        }
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            placeholder = { Text("Cerca categoria") },
            singleLine = true,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        if (query.isNotBlank()) {
            if (trovate.isEmpty()) {
                EmptyState(Icons.Rounded.SearchOff, "Nessuna categoria", "Prova con un altro nome.")
            } else {
                LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)) {
                    items(trovate, key = { it.child.id }) { hit ->
                        Riga(
                            nodo = hit.child,
                            sotto = hit.parent.name,
                            sfondo = if (hit.child.id == selectedId) cs.primaryContainer else Color.Transparent,
                            fine = { if (hit.child.id == selectedId) Spunta() },
                            onClick = { onPick(hit.child.id) },
                        )
                    }
                }
            }
        } else {
            LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)) {
                if (recent.isNotEmpty()) item {
                    Text(
                        "Recenti",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 4.dp, bottom = 8.dp),
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        recent.forEach { Recente(it, it.id == selectedId) { onPick(it.id) } }
                    }
                    Text(
                        "Tutte",
                        style = MaterialTheme.typography.labelLarge,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(tree, key = { it.id }) { padre ->
                    val n = padre.children.size
                    Riga(
                        nodo = padre,
                        sotto = if (n == 1) "1 sottocategoria" else "$n sottocategorie",
                        sfondo = if (padre.id == scelta?.id) cs.primaryContainer else Color.Transparent,
                        fine = { Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = cs.onSurfaceVariant) },
                        onClick = { onOpen(padre.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun PaginaFiglie(padre: CategoryNode, selectedId: String?, onBack: () -> Unit, onPick: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Indietro") }
            Text(
                padre.name,
                style = MaterialTheme.typography.titleLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(Modifier.weight(1f, fill = false).padding(horizontal = 8.dp)) {
            items(padre.children, key = { it.id }) { f ->
                Riga(
                    nodo = f,
                    sotto = null,
                    sfondo = if (f.id == selectedId) cs.primaryContainer else Color.Transparent,
                    fine = { if (f.id == selectedId) Spunta() },
                    onClick = { onPick(f.id) },
                )
            }
        }
    }
}

@Composable
private fun Spunta() {
    Icon(Icons.Rounded.Check, contentDescription = "Scelta", tint = MaterialTheme.colorScheme.primary)
}

/** Riga alta almeno 56 dp: icona, nome, riga secondaria facoltativa e un elemento finale. */
@Composable
private fun Riga(
    nodo: CategoryNode,
    sotto: String?,
    sfondo: Color,
    fine: @Composable () -> Unit,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .background(sfondo, MaterialTheme.shapes.medium)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        CategoryIcon((nodo.icon ?: IconKey2.OTHER).vector(), nodo.color?.let { Color(it) }, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(nodo.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sotto != null) {
                Text(
                    sotto,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        fine()
    }
}

@Composable
private fun Recente(n: CategoryNode, selezionata: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier
            .heightIn(min = 48.dp)
            .border(1.dp, if (selezionata) cs.primary else cs.surfaceContainerHigh, MaterialTheme.shapes.small)
            .background(if (selezionata) cs.primaryContainer else Color.Transparent, MaterialTheme.shapes.small)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CategoryIcon((n.icon ?: IconKey2.OTHER).vector(), n.color?.let { Color(it) }, 24.dp)
        Text(n.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
