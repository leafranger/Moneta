package it.finanze.app

import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.ImageKind
import it.finanze.app.images.ImagePolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Finestra delle foto da tenere e immagini salvate da cancellare
class ImagePolicyTest {

    private val ora = 1_796_047_500L

    @Test
    fun finestra() {
        assertEquals(ora - 60 * 86_400L, ImagePolicy.windowStart(ora, 60))
        assertNull(ImagePolicy.windowStart(ora, 0))
    }

    @Test
    fun soloQuelleNonPiuCercate() {
        fun img(path: String) = CachedImageEntity(path, ImageKind.PICTURE, "1", ora, 10, ora)
        val salvate = listOf(img("pictures/a.jpg"), img("pictures/b.jpg"), img("pictures/c.jpg"))
        assertEquals(listOf("pictures/b.jpg"), ImagePolicy.toDelete(salvate, setOf("pictures/a.jpg", "pictures/c.jpg", "pictures/d.jpg")))
    }
}
