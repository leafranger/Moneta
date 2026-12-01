package it.finanze.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/** Palette scura di Moneta (spec §6.1). Nessun colore dinamico. */
val MonetaColorScheme: ColorScheme = darkColorScheme(
    primary = Color(0xFF7C4DFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF3A2780),
    onPrimaryContainer = Color(0xFFE6DDFF),
    secondary = Color(0xFFC6F432),
    onSecondary = Color(0xFF0E0F0C),
    tertiary = Color(0xFFF0905E),
    background = Color(0xFF0F0D14),
    onBackground = Color(0xFFF3F1F8),
    surface = Color(0xFF0F0D14),
    onSurface = Color(0xFFF3F1F8),
    onSurfaceVariant = Color(0xFF9C96AB),
    surfaceContainerLow = Color(0xFF16131D),
    surfaceContainer = Color(0xFF1C1925),
    surfaceContainerHigh = Color(0xFF262131),
    outline = Color(0xFF4A4458),
    outlineVariant = Color(0xFF262131),
    inverseSurface = Color(0xFFF3F1F8),
    inverseOnSurface = Color(0xFF15121C),
    inversePrimary = Color(0xFF5B2FE0),
    error = Color(0xFFF2B8B5),
    onError = Color(0xFF601410),
)

/** Colori fuori dai ruoli Material (spec §6.1). Le uscite non sono mai rosse. */
object MonetaColors {
    val Accent = Color(0xFFA98BFF)
    val Waiting = Color(0xFFF5B83D)
    val DebtFill = Color(0xFFE76624)
    val DebtText = Color(0xFFF0905E)
    val AlertBg = Color(0xFF3A1F12)
    val AlertText = Color(0xFFFFD9C7)
    val Previous = Color(0xFF6B6680)
    val Series = listOf(
        Color(0xFF9887EF),
        Color(0xFF00A888),
        Color(0xFF338CED),
        Color(0xFFD28E05),
        Color(0xFFE24D8B),
    )
    val Other = Color(0xFF6B6680)
}

private fun luminanza(c: Color): Double {
    fun lin(v: Float): Double {
        val x = v.toDouble()
        return if (x <= 0.03928) x / 12.92 else ((x + 0.055) / 1.055).pow(2.4)
    }
    return 0.2126 * lin(c.red) + 0.7152 * lin(c.green) + 0.0722 * lin(c.blue)
}

/** Rapporto di contrasto WCAG tra due colori (da 1 a 21). Funzione pura, testabile sulla JVM. */
fun contrastRatio(fg: Color, bg: Color): Double {
    val a = luminanza(fg)
    val b = luminanza(bg)
    return (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)
}
