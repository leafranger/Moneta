package it.finanze.app.draft.engine

import android.graphics.BitmapFactory
import android.media.ExifInterface
import com.google.android.gms.tasks.Task
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import it.finanze.app.ui.images.sampleSizeFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Lato lungo massimo della foto letta: abbastanza per le cifre di uno scontrino, senza decodificare 12 megapixel. */
private const val MAX_SIDE_PX = 2560

/**
 * Le righe di testo di una foto JPEG, con ML Kit (modello latino incluso nell'app, senza rete), dall'alto in basso.
 * Le parti di una stessa riga (nome a sinistra, prezzo a destra) si uniscono: vedi [mergeRows].
 */
suspend fun recognizeText(jpeg: ByteArray): List<OcrLine> = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    val options = BitmapFactory.Options().apply { inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, MAX_SIDE_PX) }
    val bitmap = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options) ?: return@withContext emptyList()
    val rotation = ExifInterface(jpeg.inputStream()).rotationDegrees
    val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        val text = recognizer.process(InputImage.fromBitmap(bitmap, rotation)).await()
        mergeRows(text.textBlocks.flatMap { block -> block.lines.map { OcrLine(it.text, it.boundingBox) } })
    } finally {
        recognizer.close()
        bitmap.recycle()
    }
}

/**
 * Riunisce in una riga le parti che stanno alla stessa altezza (il centro dell'una dentro l'altezza dell'altra),
 * da sinistra a destra, e ordina le righe dall'alto. ML Kit spesso mette nomi e prezzi in blocchi separati.
 */
internal fun mergeRows(parts: List<OcrLine>): List<OcrLine> {
    val (placed, loose) = parts.partition { it.box != null }
    val rows = mutableListOf<MutableList<OcrLine>>()
    for (part in placed.sortedBy { it.box!!.centerY() }) {
        val row = rows.lastOrNull()?.takeIf { r -> r.first().box!!.let { part.box!!.centerY() in it.top..it.bottom } }
        if (row != null) row += part else rows += mutableListOf(part)
    }
    return rows.map { row ->
        val sorted = row.sortedBy { it.box!!.left }
        val box = android.graphics.Rect(sorted.first().box).apply { sorted.forEach { union(it.box!!) } }
        OcrLine(sorted.joinToString(" ") { it.text }, box)
    } + loose
}

internal val ExifInterface.rotationDegrees: Int
    get() = when (getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
