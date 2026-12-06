package it.finanze.app.images

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/** Lato massimo di un'icona personalizzata accettato dal server (`user_custom_icons.go`, v2.2.0). */
const val CUSTOM_ICON_MAX_SIDE = 256

/**
 * Percorso nell'archivio immagini di un'icona scelta sul telefono e non ancora caricata: `icons/pending-<uuid>.png`.
 * Il giro delle immagini non la cancella.
 */
const val PENDING_ICON_PREFIX = "icons/pending-"

/** Inizio del campo `icon` di un conto la cui icona aspetta in coda. */
private const val PENDING_ICON_MARK = "pending:"

/**
 * Il campo `icon` (con `iconType` 1) di una persona la cui icona personalizzata aspetta in coda: indica l'immagine
 * [path] da mostrare intanto. Non arriva mai al server: l'invio aspetta il caricamento e mette l'id vero.
 */
fun pendingIcon(path: String) = PENDING_ICON_MARK + path

/** Il percorso dell'immagine in attesa indicata da [icon]; null se [icon] è un'icona normale. */
fun pendingIconPathOf(icon: String): String? =
    if (icon.startsWith(PENDING_ICON_MARK)) icon.removePrefix(PENDING_ICON_MARK) else null

/**
 * PNG di un'icona personalizzata come la vuole il server: il quadrato centrale di [source], con il lato al massimo
 * [CUSTOM_ICON_MAX_SIDE] px (un'immagine più piccola non si ingrandisce).
 */
fun iconPng(source: Bitmap): ByteArray {
    val side = minOf(source.width, source.height)
    val target = minOf(CUSTOM_ICON_MAX_SIDE, side)
    val square = Bitmap.createBitmap(source, (source.width - side) / 2, (source.height - side) / 2, side, side)
    val scaled = if (target == side) square else Bitmap.createScaledBitmap(square, target, target, true)
    return ByteArrayOutputStream().use { out ->
        scaled.compress(Bitmap.CompressFormat.PNG, 100, out)
        out.toByteArray()
    }.also {
        if (scaled !== square && scaled !== source) scaled.recycle()
        if (square !== source) square.recycle()
    }
}
