package it.finanze.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.ui.draft.loadPickedImage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.annotation.GraphicsMode
import java.io.File

// Decoder nativo: come sul telefono, decodeStream con inJustDecodeBounds restituisce null e i byte casuali non si leggono
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PickedImageTest {
    @get:Rule val tmp = TemporaryFolder()
    private val resolver get() = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver

    private fun jpeg(w: Int, h: Int, orientation: Int? = null): Uri {
        val f = File(tmp.root, "foto-$w-$h.jpg")
        f.outputStream().use { Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
        if (orientation != null) {
            ExifInterface(f.absolutePath).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
        }
        return Uri.fromFile(f)
    }

    private fun misure(bytes: ByteArray): Pair<Int, Int> {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        return o.outWidth to o.outHeight
    }

    @Test
    fun fotoRuotataArrivaDritta() = runBlocking {
        val out = loadPickedImage(resolver, jpeg(400, 200, ExifInterface.ORIENTATION_ROTATE_90))
        assertNotNull(out)
        assertEquals(200 to 400, misure(out!!))
    }

    @Test
    fun fotoGrandeRidotta() = runBlocking {
        val out = loadPickedImage(resolver, jpeg(4000, 3000))
        assertNotNull(out)
        assertEquals(2048, maxOf(misure(out!!).first, misure(out).second))
    }

    @Test
    fun fileIlleggibileDaNull() = runBlocking {
        // Un file che non si apre
        assertNull(loadPickedImage(resolver, Uri.fromFile(File(tmp.root, "non-esiste.jpg"))))
        // Un file che si apre ma non è un'immagine
        val rumore = File(tmp.root, "rumore.jpg").apply { writeBytes(kotlin.random.Random(7).nextBytes(4096)) }
        assertNull(loadPickedImage(resolver, Uri.fromFile(rumore)))
    }
}
