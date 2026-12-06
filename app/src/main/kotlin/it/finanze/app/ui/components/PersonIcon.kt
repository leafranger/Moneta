package it.finanze.app.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.finanze.app.domain.EzbGlyph

/** Icona di una persona nel suo colore ([colorArgb] da `personColor`); l'immagine personalizzata si disegna com'è. */
@Composable
fun PersonIcon(glyph: EzbGlyph, colorArgb: Long, size: Dp = 36.dp, modifier: Modifier = Modifier) {
    CategoryIcon(glyph, Color(colorArgb), size, modifier)
}
