package it.finanze.app.ui.draft

import android.graphics.Bitmap
import android.graphics.Matrix
import java.io.ByteArrayOutputStream

/** Cosa serve per avviare una bozza: lo scatto (già compresso) e la frase, anche vuota. */
class DraftStart(val photo: ByteArray?, val phrase: String, val resumeId: String? = null, val onPhone: Boolean = false)

const val DRAFT_PHOTO_MAX_SIDE = 2048
private const val DRAFT_PHOTO_QUALITY = 85

/** Misure con il lato lungo al massimo [max]; una foto più piccola resta com'è. */
fun scaledSize(width: Int, height: Int, max: Int = DRAFT_PHOTO_MAX_SIDE): Pair<Int, Int> {
    val lungo = maxOf(width, height)
    if (lungo <= max) return width to height
    val f = max.toDouble() / lungo
    return Math.round(width * f).toInt().coerceAtLeast(1) to Math.round(height * f).toInt().coerceAtLeast(1)
}

/** JPEG qualità 85, dritto (ruotato di [rotationDegrees]) e con il lato lungo al massimo 2048 px. */
fun compressForDraft(bitmap: Bitmap, rotationDegrees: Int): ByteArray {
    val (w, h) = scaledSize(bitmap.width, bitmap.height)
    val matrix = Matrix().apply {
        postScale(w.toFloat() / bitmap.width, h.toFloat() / bitmap.height)
        postRotate(rotationDegrees.toFloat())
    }
    val finale = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    return ByteArrayOutputStream().use { out ->
        finale.compress(Bitmap.CompressFormat.JPEG, DRAFT_PHOTO_QUALITY, out)
        out.toByteArray()
    }.also { if (finale !== bitmap) finale.recycle() }
}
