package it.finanze.app

import it.finanze.app.domain.CategoryNode
import it.finanze.app.ui.category.PickerPage
import it.finanze.app.ui.category.parentOf
import it.finanze.app.ui.category.pickerBack
import it.finanze.app.ui.category.searchCategories
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CategoryPickerNavTest {
    private fun foglia(id: String, nome: String) = CategoryNode(id, nome, null, null, emptyList())

    private val tree = listOf(
        CategoryNode("cibo", "Cibo e Bevande", null, null, listOf(foglia("bar", "Bar"), foglia("drinks", "Drinks"), foglia("rist", "Ristorante"))),
        CategoryNode("trasp", "Trasporti", null, null, listOf(foglia("treno", "Treno"), foglia("carb", "Carburante"))),
    )

    @Test fun indietroDaiFigliTornaAllaRadice() {
        assertEquals(PickerPage.Root, pickerBack(PickerPage.Children("cibo")))
    }

    @Test fun indietroDallaRadiceChiude() {
        assertNull(pickerBack(PickerPage.Root))
    }

    @Test fun ricercaVuotaNonTrovaNulla() {
        assertEquals(emptyList<Any>(), searchCategories(tree, "  "))
    }

    @Test fun ricercaPerNomeDellaFiglia() {
        assertEquals(listOf("Bar"), searchCategories(tree, "BAR").map { it.child.name })
    }

    @Test fun ricercaPerNomeDellaPrincipaleDaTutteLeFiglie() {
        assertEquals(listOf("Bar", "Drinks", "Ristorante"), searchCategories(tree, "cibo").map { it.child.name })
    }

    @Test fun ricercaSenzaDoppioni() {
        val ids = searchCategories(tree, "r").map { it.child.id }
        assertEquals(listOf("bar", "drinks", "rist", "treno", "carb"), ids)
    }

    @Test fun principaleDellaFiglia() {
        assertEquals("Trasporti", parentOf(tree, "treno")?.name)
        assertNull(parentOf(tree, null))
    }
}
