package it.finanze.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.images.PictureThumb
import it.finanze.app.ui.images.rememberCachedImage

/** Quante miniature mostrare al massimo prima del "+N". */
internal const val MAX_FOTO_VISIBILI = 4

/** Lato massimo, in pixel, con cui si decodifica una miniatura. */
private const val MINIATURA_PX = 192

/**
 * Quante miniature disegnare e quante foto restano fuori ("+N", null se nessuna) per [count] foto.
 * Con più di [MAX_FOTO_VISIBILI] foto restano visibili solo le prime miniature e il resto va nel "+N".
 */
internal fun fotoVisibili(count: Int): Pair<Int, Int?> {
    val n = count.coerceAtLeast(0)
    return minOf(n, MAX_FOTO_VISIBILI) to (n - MAX_FOTO_VISIBILI).takeIf { it > 0 }
}

/**
 * Le foto di una transazione: una miniatura per foto (fino a 4, poi "+N"). Una foto salvata sul telefono
 * mostra l'immagine, una mancante il segnaposto; sotto, il motivo della prima mancante ([retentionDays]
 * serve al testo "Oltre i N giorni"). Un tocco apre la galleria dalla foto [onOpen] (indice).
 */
@Composable
fun PictureThumbs(pictures: List<PictureThumb>, retentionDays: Int, onOpen: (Int) -> Unit) {
    val (visibili, altre) = fotoVisibili(pictures.size)
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            pictures.take(visibili).forEachIndexed { i, foto ->
                val immagine = if (foto.missing == null) rememberCachedImage(foto.path, MINIATURA_PX) else null
                val forma = RoundedCornerShape(12.dp)
                Box(
                    Modifier.size(54.dp).clip(forma).background(cs.surfaceContainerHigh, forma)
                        .semantics { contentDescription = "Foto ${i + 1} di ${pictures.size}" }
                        .clickable { onOpen(i) },
                    contentAlignment = Alignment.Center,
                ) {
                    if (immagine != null) {
                        Image(immagine, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(54.dp))
                    } else {
                        Icon(Icons.Rounded.Image, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
                    }
                }
            }
            altre?.let { Text("+$it", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
        }
        pictures.firstNotNullOfOrNull { it.missing }?.let {
            Text(it.text(retentionDays), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
        }
    }
}
