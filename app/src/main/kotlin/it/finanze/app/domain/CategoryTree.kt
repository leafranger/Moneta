package it.finanze.app.domain

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.TransactionEntity

/** Voce del selettore: icona e colore sono già risolti (le sottocategorie ereditano dal genitore). */
data class CategoryNode(
    val id: String,
    val name: String,
    val icon: EzbGlyph?,
    val color: Long?,
    val children: List<CategoryNode>,
)

/**
 * Albero delle categorie del tipo dato: solo non nascoste, ordinate per ordine di visualizzazione;
 * le principali senza figlie visibili sono escluse. Una figlia senza icona o colore propri usa
 * quelli della principale.
 */
fun buildTree(categories: List<CategoryEntity>, categoryType: Int): List<CategoryNode> {
    val visibili = categories.filter { !it.hidden && it.type == categoryType }
    val figliPerPadre = visibili.filter { it.parentId != "0" }.groupBy { it.parentId }
    return visibili.filter { it.parentId == "0" }
        .sortedBy { it.displayOrder }
        .mapNotNull { padre ->
            val figlie = figliPerPadre[padre.id].orEmpty().sortedBy { it.displayOrder }
            if (figlie.isEmpty()) return@mapNotNull null
            val iconaPadre = EzbIcons.category(padre.icon, padre.iconType)
            val colorePadre = EzbIcons.color(padre.color)
            CategoryNode(
                id = padre.id,
                name = padre.name,
                icon = iconaPadre,
                color = colorePadre,
                children = figlie.map { f ->
                    CategoryNode(
                        id = f.id,
                        name = f.name,
                        icon = if (f.icon.isBlank()) iconaPadre else EzbIcons.category(f.icon, f.iconType),
                        color = EzbIcons.color(f.color) ?: colorePadre,
                        children = emptyList(),
                    )
                },
            )
        }
}

/**
 * Icona e colore già risolti di ogni categoria, per id: come [buildTree] ma senza escludere le nascoste,
 * perché un movimento vecchio può usarne una. Le principali senza figlie non compaiono.
 */
fun categoryNodes(categories: List<CategoryEntity>): Map<String, CategoryNode> {
    val tutte = categories.map { it.copy(hidden = false) }
    return tutte.map { it.type }.distinct()
        .flatMap { tipo -> buildTree(tutte, tipo) }
        .flatMap { listOf(it) + it.children }
        .associateBy { it.id }
}

/**
 * Le ultime sottocategorie distinte usate per il tipo di movimento, dalla più recente; si saltano
 * le principali (non si scelgono) e quelle nascoste o sconosciute.
 */
fun recentCategories(
    history: List<TransactionEntity>,
    categories: List<CategoryEntity>,
    txType: Int,
    limit: Int = 3,
): List<CategoryEntity> {
    val perId = categories.filter { !it.hidden && it.parentId != "0" && it.type == categoryTypeFor(txType) }.associateBy { it.id }
    return history.filter { it.type == txType }
        .sortedByDescending { it.time }
        .map { it.categoryId }
        .distinct()
        .mapNotNull { perId[it] }
        .take(limit)
}

/** Le categorie recenti come nodi dell'albero (con icona e colore ereditati); quelle fuori albero cadono. */
fun recentNodes(recent: List<CategoryEntity>, tree: List<CategoryNode>): List<CategoryNode> {
    val foglie = tree.flatMap { it.children }.associateBy { it.id }
    return recent.mapNotNull { foglie[it.id] }
}
