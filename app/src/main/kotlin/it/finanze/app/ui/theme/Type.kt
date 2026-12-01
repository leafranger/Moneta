package it.finanze.app.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import it.finanze.app.R

/** Sora è un font variabile: ogni peso va dichiarato con la sua variazione, altrimenti si vede l'istanza predefinita. */
@OptIn(ExperimentalTextApi::class)
val Sora = FontFamily(
    listOf(400, 500, 600, 700).map { w ->
        Font(
            R.font.sora,
            weight = FontWeight(w),
            variationSettings = FontVariation.Settings(FontVariation.weight(w)),
        )
    }
)

private const val CIFRE_TABELLARI = "tnum"

private val base = Typography()

/** Scala tipografica di spec §6.2, tutta in Sora e in sp. */
val MonetaTypography: Typography = base.copy(
    displayLarge = base.displayLarge.copy(
        fontFamily = Sora, fontSize = 64.sp, lineHeight = 68.sp, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.04).em, fontFeatureSettings = CIFRE_TABELLARI,
    ),
    displayMedium = base.displayMedium.copy(fontFamily = Sora),
    displaySmall = base.displaySmall.copy(
        fontFamily = Sora, fontSize = 42.sp, lineHeight = 48.sp, fontWeight = FontWeight.Bold,
        letterSpacing = (-0.03).em, fontFeatureSettings = CIFRE_TABELLARI,
    ),
    headlineLarge = base.headlineLarge.copy(fontFamily = Sora),
    headlineMedium = base.headlineMedium.copy(fontFamily = Sora),
    headlineSmall = base.headlineSmall.copy(
        fontFamily = Sora, fontSize = 24.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold,
        fontFeatureSettings = CIFRE_TABELLARI,
    ),
    titleLarge = base.titleLarge.copy(fontFamily = Sora),
    titleMedium = base.titleMedium.copy(
        fontFamily = Sora, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold,
    ),
    titleSmall = base.titleSmall.copy(fontFamily = Sora),
    bodyLarge = base.bodyLarge.copy(
        fontFamily = Sora, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Normal,
    ),
    bodyMedium = base.bodyMedium.copy(
        fontFamily = Sora, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal,
    ),
    bodySmall = base.bodySmall.copy(fontFamily = Sora),
    labelLarge = base.labelLarge.copy(fontFamily = Sora),
    labelMedium = base.labelMedium.copy(
        fontFamily = Sora, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold,
    ),
    labelSmall = base.labelSmall.copy(
        fontFamily = Sora, fontSize = 11.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium,
    ),
)

/** Importo nelle tessere abituali e in ogni riga con una cifra: Sora 700, cifre tabellari. */
val AmountStyle: TextStyle = TextStyle(
    fontFamily = Sora,
    fontWeight = FontWeight.Bold,
    fontSize = 20.sp,
    letterSpacing = (-0.02).em,
    fontFeatureSettings = CIFRE_TABELLARI,
)
