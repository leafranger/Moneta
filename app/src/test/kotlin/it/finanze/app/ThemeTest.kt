package it.finanze.app

import androidx.compose.ui.graphics.Color
import it.finanze.app.ui.theme.MonetaColorScheme
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.contrastRatio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private val cs = MonetaColorScheme

    private fun assertContrasto(fg: Color, bg: Color, minimo: Double, nome: String) {
        val r = contrastRatio(fg, bg)
        assertTrue("$nome: contrasto $r < $minimo", r >= minimo)
    }

    @Test
    fun contrastiTesto() {
        assertContrasto(cs.onPrimary, cs.primary, 4.5, "onPrimary/primary")
        assertContrasto(cs.onSurface, cs.background, 4.5, "onSurface/background")
        assertContrasto(cs.onSurfaceVariant, cs.background, 4.5, "onSurfaceVariant/background")
        assertContrasto(cs.onSurfaceVariant, cs.surfaceContainer, 4.5, "onSurfaceVariant/surfaceContainer")
        assertContrasto(cs.onPrimaryContainer, cs.primaryContainer, 4.5, "onPrimaryContainer/primaryContainer")
        assertContrasto(MonetaColors.DebtText, cs.background, 4.5, "DebtText/background")
        assertContrasto(MonetaColors.Waiting, cs.background, 4.5, "Waiting/background")
    }

    @Test
    fun contrastiGrafici() {
        MonetaColors.Series.forEach { assertContrasto(it, cs.background, 3.0, "serie $it") }
    }

    @Test
    fun valoriSpec() {
        assertEquals(Color(0xFF7C4DFF), cs.primary)
        assertEquals(Color(0xFFC6F432), cs.secondary)
        assertEquals(Color(0xFF0F0D14), cs.background)
    }

    @Test
    fun contrastoNeroSuBiancoVale21() {
        assertEquals(21.0, contrastRatio(Color.Black, Color.White), 0.01)
    }
}
