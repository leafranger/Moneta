package it.finanze.app

import it.finanze.app.ui.components.fotoVisibili
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureThumbsTest {
    @Test
    fun finoAQuattroNessunPiu() {
        assertEquals(0 to null, fotoVisibili(0))
        assertEquals(1 to null, fotoVisibili(1))
        assertEquals(4 to null, fotoVisibili(4))
    }

    @Test
    fun oltreQuattroIlResto() {
        assertEquals(4 to 1, fotoVisibili(5))
        assertEquals(4 to 8, fotoVisibili(12))
    }

    @Test
    fun conteggioNegativoComeZero() {
        assertEquals(0 to null, fotoVisibili(-3))
    }
}
