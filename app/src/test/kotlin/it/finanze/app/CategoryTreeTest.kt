package it.finanze.app

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.buildTree
import it.finanze.app.domain.recentCategories
import it.finanze.app.domain.recentNodes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryTreeTest {
    private fun cat(id: String, parent: String, type: Int = 2, order: Int = 0, hidden: Boolean = false, icon: String = "", color: String = "") =
        CategoryEntity(id, parent, "Cat$id", type, hidden, order, icon, color)

    private fun tx(id: String, type: Int, cat: String, time: Long) = TransactionEntity(
        localId = id, remoteId = null, type = type, categoryId = cat, time = time, utcOffset = 0,
        sourceAccountId = "a", destinationAccountId = null, sourceAmount = 100, destinationAmount = null,
        hideAmount = false, tagIds = "", comment = "", syncStatus = "pending", baseHash = null, localUpdatedAt = time,
    )

    private val categorie = listOf(
        cat("1", "0", order = 2), cat("2", "0", order = 1),
        cat("11", "1", order = 2), cat("12", "1", order = 1), cat("13", "1", hidden = true),
        cat("21", "2"),
        cat("3", "0"), // senza figli
        cat("4", "0", type = 1), cat("41", "4", type = 1), // altro tipo
    )

    @Test
    fun alberoPerTipoEscludeNascosteESenzaFigli() {
        val albero = buildTree(categorie, 2)
        assertEquals(listOf("2", "1"), albero.map { it.id })
        assertEquals(listOf("12", "11"), albero.first { it.id == "1" }.children.map { it.id })
    }

    @Test
    fun principaleNascostaEsclusa() {
        val albero = buildTree(categorie.map { if (it.id == "2") it.copy(hidden = true) else it }, 2)
        assertEquals(listOf("1"), albero.map { it.id })
    }

    @Test
    fun sottocategoriaSenzaIconaEreditaDalPadre() {
        val albero = buildTree(
            listOf(cat("1", "0", icon = "31", color = "FF6B00"), cat("11", "1", color = "000000"), cat("12", "1", icon = "40", color = "00FF00")),
            2,
        )
        val figli = albero.single().children
        assertEquals(EzbIcons.category("31"), figli[0].icon)
        assertEquals(0xFFFF6B00L, figli[0].color)
        assertEquals(EzbIcons.category("40"), figli[1].icon)
        assertEquals(0xFF00FF00L, figli[1].color)
    }

    @Test
    fun coloreNonValidoResta_null() {
        val albero = buildTree(listOf(cat("1", "0", color = "000000"), cat("11", "1", color = "")), 2)
        assertNull(albero.single().color)
    }

    @Test
    fun recentiSonoLeUltimeTreDistinteDelTipo() {
        val storia = listOf(
            tx("a", 3, "11", 10), tx("b", 3, "12", 20), tx("c", 3, "11", 30),
            tx("d", 2, "41", 40), // altro tipo di movimento
            tx("e", 3, "21", 5), tx("f", 3, "13", 50), // 13 nascosta
            tx("g", 3, "99", 60), // categoria sconosciuta
            tx("h", 3, "1", 70), // principale: non occupa un posto fra le recenti
        )
        assertEquals(listOf("11", "12", "21"), recentCategories(storia, categorie, 3).map { it.id })
        assertEquals(listOf("11"), recentCategories(storia, categorie, 3, limit = 1).map { it.id })
    }

    @Test
    fun recentiComeNodiDellAlbero() {
        val albero = buildTree(categorie, 2)
        val nodi = recentNodes(listOf("21", "11").map { id -> categorie.first { it.id == id } }, albero)
        assertEquals(listOf("21", "11"), nodi.map { it.id })
    }

    @Test
    fun iconaPersonalizzataEreditata() {
        val lista = listOf(
            cat("1", "0").copy(icon = "123456789012", iconType = 1),
            cat("11", "1"),
        )
        val figlia = buildTree(lista, 2).first().children.first()
        assertEquals("123456789012", figlia.icon?.customIconId)
    }
}
