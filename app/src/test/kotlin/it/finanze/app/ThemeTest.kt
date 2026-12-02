package it.finanze.app

import androidx.compose.ui.graphics.Color
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.theme.MonetaColorScheme
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.theme.colors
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
        assertContrasto(cs.onSecondaryContainer, cs.secondaryContainer, 4.5, "onSecondaryContainer/secondaryContainer")
        assertContrasto(cs.onTertiaryContainer, cs.tertiaryContainer, 4.5, "onTertiaryContainer/tertiaryContainer")
        assertContrasto(cs.onTertiary, cs.tertiary, 4.5, "onTertiary/tertiary")
        assertContrasto(cs.onSurfaceVariant, cs.surfaceContainerHighest, 4.5, "onSurfaceVariant/surfaceContainerHighest")
    }

    @Test
    fun ruoliDiSuperficieInPalette() {
        assertEquals(Color(0xFF0B0A0F), cs.surfaceContainerLowest)
        assertEquals(Color(0xFF2F2A3B), cs.surfaceContainerHighest)
        assertEquals(Color(0xFF262131), cs.surfaceVariant)
        assertEquals(Color(0xFF9C96AB), cs.onSurfaceVariant)
        assertEquals(Color(0xFF2F2A3B), cs.surfaceBright)
        assertEquals(Color(0xFF0F0D14), cs.surfaceDim)
        assertEquals(Color(0xFF000000), cs.scrim)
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
    fun coloriPerTipoContrasto() {
        TxKind.entries.forEach {
            val c = it.colors()
            assertContrasto(c.onFill, c.fill, 4.5, "onFill/fill $it")
            assertContrasto(c.text, cs.background, 4.5, "text/background $it")
        }
    }

    @Test
    fun coloriPerTipoValori() {
        assertEquals(Color(0xFFD93A3F), TxKind.EXPENSE.colors().fill)
        assertEquals(Color(0xFFC6F432), TxKind.INCOME.colors().fill)
        assertEquals(Color(0xFF7C4DFF), TxKind.TRANSFER.colors().fill)
        assertEquals(Color(0xFFFF7A7A), TxKind.EXPENSE.colors().text)
        assertEquals(Color(0xFFA98BFF), TxKind.TRANSFER.colors().text)
    }

    @Test
    fun contrastoNeroSuBiancoVale21() {
        assertEquals(21.0, contrastRatio(Color.Black, Color.White), 0.01)
    }
}
