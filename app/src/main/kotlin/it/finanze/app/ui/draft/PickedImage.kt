package it.finanze.app.ui.draft

import android.content.ContentResolver
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import it.finanze.app.draft.engine.rotationDegrees
import it.finanze.app.ui.images.sampleSizeFor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Una foto scelta dalla galleria, pronta per la bozza: dritta (rotazione EXIF) e con il lato lungo al massimo 2048 px.
 * Decodifica già ridotta, così una foto enorme non esaurisce la memoria. Null se il file non si legge o non è un'immagine.
 */
suspend fun loadPickedImage(resolver: ContentResolver, uri: Uri): ByteArray? = withContext(Dispatchers.Default) {
    try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        // Con inJustDecodeBounds decodeStream restituisce sempre null: le misure arrivano in bounds
        val stream = resolver.openInputStream(uri) ?: return@withContext null
        stream.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withContext null
        val options = BitmapFactory.Options().apply {
            inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, DRAFT_PHOTO_MAX_SIDE)
        }
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) } ?: return@withContext null
        val rotation = resolver.openInputStream(uri)?.use { ExifInterface(it).rotationDegrees } ?: 0
        compressForDraft(bitmap, rotation)
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }
}
