package it.finanze.app.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import it.finanze.app.R
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.EzbGlyph
import it.finanze.app.domain.EzbIconFont
import it.finanze.app.domain.EzbIcons
import it.finanze.app.ui.images.rememberCachedImage
import it.finanze.app.ui.theme.contrastRatio

/** Sfondo su cui si leggono le icone (il fondo scuro dell'app). */
private val SfondoIcone = Color(0xFF0F0D14)

/** Grigio dell'icona delle categorie senza colore. */
private val GrigioIcone = Color(0xFF9C96AB)

/** I font di Line Awesome inclusi nell'app, gli stessi della web UI di ezBookkeeping. */
private val LineAwesomeSolid = FontFamily(Font(R.font.la_solid_900))
private val LineAwesomeBrands = FontFamily(Font(R.font.la_brands_400))

private fun EzbIconFont.family(): FontFamily = when (this) {
    EzbIconFont.SOLID -> LineAwesomeSolid
    EzbIconFont.BRANDS -> LineAwesomeBrands
}

/**
 * Icona e colore della categoria come su ezBookkeeping (colore null se manca o è nero). Una
 * sottocategoria senza icona usa quella del genitore: è il chiamante a passare il genitore.
 */
fun CategoryEntity.badge(): Pair<EzbGlyph, Color?> =
    EzbIcons.category(icon, iconType) to EzbIcons.color(color)?.let { Color(it) }

/** Icona e colore di un nodo del selettore (già ereditati dalla principale); null = categoria non scelta. */
fun CategoryNode?.badge(): Pair<EzbGlyph, Color?> =
    (this?.icon ?: EzbIcons.FALLBACK) to this?.color?.let { Color(it) }

/**
 * Colore dell'icona sul fondo scuro: quello della categoria, schiarito verso il bianco (a passi di
 * 0,05) solo quanto serve per un contrasto di almeno 3:1; [neutral] se la categoria non ha colore.
 */
fun categoryTint(color: Color?, background: Color = SfondoIcone, neutral: Color = GrigioIcone): Color {
    if (color == null) return neutral
    var t = 0f
    while (t < 1f) {
        val c = lerp(color, Color.White, t)
        if (contrastRatio(c, background) >= 3.0) return c
        t += 0.05f
    }
    return Color.White
}

/** Icona di categoria da sola, senza riquadro, nel colore della categoria. */
@Composable
fun CategoryIcon(icon: ImageVector, color: Color?, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Icon(icon, contentDescription = null, tint = categoryTint(color), modifier = modifier.size(size))
}

/**
 * Icona di categoria di ezBookkeeping: il glifo Line Awesome della web UI, alto [size], senza
 * riquadro, nel colore della categoria. Decorativa come la versione con [ImageVector]: TalkBack la salta.
 * Un'icona personalizzata già scaricata si disegna com'è, senza tinta, alla stessa [size].
 */
@Composable
fun CategoryIcon(glyph: EzbGlyph, color: Color?, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    val px = with(LocalDensity.current) { size.roundToPx() }
    val personalizzata = glyph.customIconId?.let { rememberCachedImage(EzbIcons.customIconPath(it), px) }
    if (personalizzata != null) {
        Image(personalizzata, contentDescription = null, contentScale = ContentScale.Fit, modifier = modifier.size(size).clearAndSetSemantics {})
        return
    }
    // In dp e non in sp: l'icona non cresce con la dimensione del testo di sistema, come le altre icone
    val fontSize = with(LocalDensity.current) { size.toSp() }
    Box(modifier.size(size).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        Text(
            String(Character.toChars(glyph.codepoint)),
            maxLines = 1,
            softWrap = false,
            style = TextStyle(
                color = categoryTint(color),
                fontSize = fontSize,
                fontFamily = glyph.font.family(),
                fontWeight = FontWeight.Normal,
                lineHeight = fontSize,
                lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.Both),
            ),
        )
    }
}
