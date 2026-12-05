package it.finanze.app

import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.images.PictureMissing
import it.finanze.app.ui.images.pictureMissing
import it.finanze.app.ui.images.pictureThumbs
import it.finanze.app.ui.components.fotoVisibili
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import it.finanze.app.ui.images.puoEntrareInMemoria
import it.finanze.app.ui.images.sampleSizeFor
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
    fun miniatureConMotivoEPercorsiVuotiScartati() {
        val valida = SessionStatus.Valid("u", "n", 1)
        val ora = 1_796_047_500L
        val giorno = 86_400L
        val foto = pictureThumbs(listOf("pictures/a.jpg", "", "pictures/b.jpg"), setOf("pictures/a.jpg"), valida, ora - 100 * giorno, ora, 60)
        assertEquals(listOf("pictures/a.jpg", "pictures/b.jpg"), foto.map { it.path })
        assertNull(foto[0].missing)
        assertEquals(PictureMissing.OUT_OF_WINDOW, foto[1].missing)
        assertEquals(PictureMissing.NO_SESSION, pictureThumbs(listOf("pictures/b.jpg"), emptySet(), SessionStatus.None, ora, ora, 60).single().missing)
        // "Sempre" (0 giorni): mai fuori finestra
        assertEquals(PictureMissing.OFFLINE, pictureThumbs(listOf("pictures/b.jpg"), emptySet(), valida, 1L, ora, 0).single().missing)
    }

    @Test
    fun motivoMancante() {
        val valida = SessionStatus.Valid("u", "n", 1)
        // salvata: niente motivo, qualunque sia il resto
        assertNull(pictureMissing(true, SessionStatus.None, false))
        // stato non valido: serve l'accesso
        assertEquals(PictureMissing.NO_SESSION, pictureMissing(false, SessionStatus.None, true))
        assertEquals(PictureMissing.NO_SESSION, pictureMissing(false, SessionStatus.Expired, false))
        // sessione valida: fuori finestra o semplicemente non ancora scaricata
        assertEquals(PictureMissing.OUT_OF_WINDOW, pictureMissing(false, valida, false))
        assertEquals(PictureMissing.OFFLINE, pictureMissing(false, valida, true))
        assertEquals("Accedi per vederla", PictureMissing.NO_SESSION.text(60))
        assertEquals("Si scarica a casa", PictureMissing.OFFLINE.text(60))
        assertEquals("Oltre i 60 giorni", PictureMissing.OUT_OF_WINDOW.text(60))
    }

    @Test
    fun decodificaInVoloDopoIlBloccoNonEntraInMemoria() {
        assertTrue(puoEntrareInMemoria(3, 3))
        // close() fa crescere la versione: la decodifica partita prima non si salva
        assertFalse(puoEntrareInMemoria(3, 4))
    }

    @Test
    fun sottocampionamento() {
        assertEquals(1, sampleSizeFor(1000, 800, 1000))
        assertEquals(4, sampleSizeFor(4000, 3000, 1000))
        assertEquals(1, sampleSizeFor(1500, 900, 1000))
    }

    @Test
    fun conteggioNegativoComeZero() {
        assertEquals(0 to null, fotoVisibili(-3))
    }
}
