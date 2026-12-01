package it.finanze.app.ui.theme

import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

/** Tema di Moneta: solo scuro, nessun colore dinamico. */
@Composable
fun MonetaTheme(reducedMotion: Boolean = false, content: @Composable () -> Unit) {
    val resolver = LocalContext.current.contentResolver
    val animazioniDisattivate = Settings.Global.getFloat(
        resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f
    ) == 0f
    CompositionLocalProvider(LocalReducedMotion provides (reducedMotion || animazioniDisattivate)) {
        MaterialTheme(
            colorScheme = MonetaColorScheme,
            shapes = MonetaShapes,
            typography = MonetaTypography,
            content = content,
        )
    }
}
