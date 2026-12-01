package it.finanze.app.ui.theme

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.runtime.staticCompositionLocalOf

/** Movimento di spec §6.4. Durate in millisecondi. */
object MonetaMotion {
    /** Dissolvenza breve, usata anche con le animazioni ridotte (≤ 150 ms). */
    const val Fast = 150
    const val Standard = 380
    const val Chart = 600

    /** Molla standard con leggero rimbalzo. */
    fun <T> spring(): SpringSpec<T> =
        spring(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMedium)
}

/** Vero se l'utente ha tolto le animazioni (sistema o opzione Moneta): niente movimento, solo dissolvenze brevi. */
val LocalReducedMotion = staticCompositionLocalOf { false }
