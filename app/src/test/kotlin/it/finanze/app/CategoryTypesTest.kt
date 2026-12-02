package it.finanze.app

import it.finanze.app.domain.categoryTypeFor
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.fail

class CategoryTypesTest {
    @Test
    fun mappaITipiMovimentoSuiTipiCategoria() {
        assertEquals(1, categoryTypeFor(2))
        assertEquals(2, categoryTypeFor(3))
        assertEquals(3, categoryTypeFor(4))
    }

    @Test
    fun tipoSconosciutoLancia() {
        try { categoryTypeFor(1); fail("atteso IllegalArgumentException") } catch (_: IllegalArgumentException) {}
    }
}
