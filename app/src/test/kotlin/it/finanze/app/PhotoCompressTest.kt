package it.finanze.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.ui.draft.compressForDraft
import it.finanze.app.ui.draft.scaledSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoCompressTest {

    @Test
    fun ilLatoLungoNonSuperaMai2048() {
        assertEquals(2048 to 1536, scaledSize(4000, 3000, 2048))
        assertEquals(1536 to 2048, scaledSize(3000, 4000, 2048))
    }

    @Test
    fun unaFotoPiccolaNonSIngrandisce() {
        assertEquals(800 to 600, scaledSize(800, 600, 2048))
    }

    @Test
    fun lImmagineCompressaHaIlLatoLungoGiusto() {
        val grande = Bitmap.createBitmap(4000, 3000, Bitmap.Config.ARGB_8888)
        val jpeg = compressForDraft(grande, rotationDegrees = 0)
        val misure = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, misure)
        assertTrue(maxOf(misure.outWidth, misure.outHeight) <= 2048)
        assertEquals(2048, maxOf(misure.outWidth, misure.outHeight))
    }

    @Test
    fun laRotazioneScambiaLeMisure() {
        val larga = Bitmap.createBitmap(400, 300, Bitmap.Config.ARGB_8888)
        val jpeg = compressForDraft(larga, rotationDegrees = 90)
        val misure = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, misure)
        assertEquals(300, misure.outWidth)
        assertEquals(400, misure.outHeight)
    }
}
