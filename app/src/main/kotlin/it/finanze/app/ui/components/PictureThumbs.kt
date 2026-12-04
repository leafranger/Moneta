package it.finanze.app.ui.components

import androidx.compose.foundation.background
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
import androidx.compose.ui.unit.dp

/** Quanti segnaposto mostrare al massimo prima del "+N". */
internal const val MAX_FOTO_VISIBILI = 4

/**
 * Quanti segnaposto disegnare e quante foto restano fuori ("+N", null se nessuna) per [count] foto.
 * Con più di [MAX_FOTO_VISIBILI] foto restano visibili solo i primi segnaposto e il resto va nel "+N".
 */
internal fun fotoVisibili(count: Int): Pair<Int, Int?> {
    val n = count.coerceAtLeast(0)
    return minOf(n, MAX_FOTO_VISIBILI) to (n - MAX_FOTO_VISIBILI).takeIf { it > 0 }
}

/**
 * Le foto di una transazione, in sola lettura: un riquadro grigio per foto (fino a 4, poi "+N") e la nota
 * che si vedono nella web UI. Il server serve i byte delle foto solo con un token non API, quindi l'app
 * non le scarica.
 */
@Composable
fun PictureThumbs(count: Int) {
    val (visibili, altre) = fotoVisibili(count)
    val cs = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            repeat(visibili) {
                Box(
                    Modifier.size(54.dp).background(cs.surfaceContainerHigh, RoundedCornerShape(12.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Image, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(24.dp))
                }
            }
            altre?.let { Text("+$it", style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant) }
        }
        Text("Visibili nella web UI", style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}
