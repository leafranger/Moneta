package it.finanze.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.EzbGlyph
import it.finanze.app.images.pendingIconPathOf
import it.finanze.app.ui.images.rememberCachedImage

/**
 * Icona di una persona nel suo colore ([colorArgb] da `personColor`); l'immagine personalizzata si disegna com'è.
 * Un'icona personalizzata ancora in coda (`pending:<percorso>`) si disegna dall'immagine in attesa; finché non si
 * legge resta il glifo di ripiego.
 */
@Composable
fun PersonIcon(glyph: EzbGlyph, colorArgb: Long, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    val pending = glyph.customIconId?.let(::pendingIconPathOf)
    if (pending == null) {
        CategoryIcon(glyph, Color(colorArgb), size, modifier)
        return
    }
    val px = with(LocalDensity.current) { size.roundToPx() }
    val image = rememberCachedImage(pending, px)
    if (image != null) {
        Image(image, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.size(size).clearAndSetSemantics {})
    } else {
        CategoryIcon(glyph.copy(customIconId = null), Color(colorArgb), size, modifier)
    }
}
