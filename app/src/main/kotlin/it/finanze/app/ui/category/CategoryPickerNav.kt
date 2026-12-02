package it.finanze.app.ui.category

import it.finanze.app.domain.CategoryNode
import java.util.Locale

/** Pagina del selettore a due livelli: l'elenco delle principali o le figlie di una principale. */
sealed interface PickerPage {
    data object Root : PickerPage
    data class Children(val parentId: String) : PickerPage
}

/** Pagina a cui torna "indietro"; null = chiudere il selettore. */
fun pickerBack(page: PickerPage): PickerPage? = when (page) {
    is PickerPage.Children -> PickerPage.Root
    PickerPage.Root -> null
}

/** Una sottocategoria trovata, con la sua principale. */
data class SearchHit(val parent: CategoryNode, val child: CategoryNode)

/**
 * Cerca nei nomi: se combacia la principale valgono tutte le sue figlie, altrimenti le figlie che
 * combaciano. Ordine dell'albero, ricerca vuota = nessun risultato.
 */
fun searchCategories(tree: List<CategoryNode>, query: String): List<SearchHit> {
    val chiave = query.trim().lowercase(Locale.ITALIAN)
    if (chiave.isEmpty()) return emptyList()
    return tree.flatMap { padre ->
        val tutte = padre.name.lowercase(Locale.ITALIAN).contains(chiave)
        padre.children
            .filter { tutte || it.name.lowercase(Locale.ITALIAN).contains(chiave) }
            .map { SearchHit(padre, it) }
    }
}

/** La principale che contiene la figlia [childId]; null se non c'è o non è scelta. */
fun parentOf(tree: List<CategoryNode>, childId: String?): CategoryNode? =
    if (childId == null) null else tree.firstOrNull { p -> p.children.any { it.id == childId } }
