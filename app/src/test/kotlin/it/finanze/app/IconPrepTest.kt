package it.finanze.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.domain.personGlyph
import it.finanze.app.images.iconPng
import it.finanze.app.images.pendingIcon
import it.finanze.app.images.pendingIconPathOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

// L'immagine scelta come icona di una persona diventa un PNG quadrato che il server accetta (al massimo 256 px)
@RunWith(AndroidJUnit4::class)
class IconPrepTest {

    private fun misure(png: ByteArray) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also {
        BitmapFactory.decodeByteArray(png, 0, png.size, it)
    }

    @Test
    fun quadratoMassimo256() {
        val png = iconPng(Bitmap.createBitmap(800, 400, Bitmap.Config.ARGB_8888))

        val m = misure(png)
        assertEquals(256, m.outWidth)
        assertEquals(256, m.outHeight)
        // Firma PNG: il server accetta solo PNG
        assertEquals(listOf(0x89, 0x50, 0x4E, 0x47), png.take(4).map { it.toInt() and 0xFF })
        assertNotNull(BitmapFactory.decodeByteArray(png, 0, png.size))
    }

    @Test
    fun unaImmaginePiccolaNonSIngrandisce() {
        val m = misure(iconPng(Bitmap.createBitmap(90, 120, Bitmap.Config.ARGB_8888)))

        assertEquals(90, m.outWidth)
        assertEquals(90, m.outHeight)
    }

    @Test
    fun iconaInAttesaRiconosciuta() {
        val icona = pendingIcon("icons/pending-a.png")

        assertEquals("pending:icons/pending-a.png", icona)
        assertEquals("icons/pending-a.png", pendingIconPathOf(icona))
        assertNull(pendingIconPathOf("900"))
        assertNull(pendingIconPathOf("1234567890"))
        // In Debiti la persona la disegna dall'immagine in attesa
        assertEquals(icona, personGlyph(icona, 1).customIconId)
    }
}
