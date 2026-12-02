package it.finanze.app

import it.finanze.app.domain.IconKey
import it.finanze.app.domain.iconFor
import androidx.compose.ui.graphics.Color
import it.finanze.app.ui.components.badgeIconColor
import it.finanze.app.ui.theme.contrastRatio
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryIconsTest {
    @Test fun caffe() = assertEquals(IconKey.CAFE, iconFor("Caffè"))
    @Test fun bar() = assertEquals(IconKey.BAR, iconFor("Bar e aperitivi"))
    @Test fun supermercato() = assertEquals(IconKey.GROCERY, iconFor("Supermercato"))
    @Test fun stipendio() = assertEquals(IconKey.SALARY, iconFor("Stipendio"))
    @Test fun barcaNonEBar() = assertEquals(IconKey.OTHER, iconFor("Barca"))
    @Test fun varie() = assertEquals(IconKey.OTHER, iconFor("Varie"))

    @Test fun iconaLeggibileSuOgniColore() {
        // Fondi chiari (giallo, lime): icona scura; fondi scuri (viola, grigio): bianca
        assertNotEquals(Color.White, badgeIconColor(Color(0xFFFFEB3B)))
        assertNotEquals(Color.White, badgeIconColor(Color(0xFFC6F432)))
        assertEquals(Color.White, badgeIconColor(Color(0xFF7C4DFF)))
        assertEquals(Color.White, badgeIconColor(Color(0xFF2F2A3B)))
        listOf(0xFFFFEB3B, 0xFFC6F432, 0xFF7C4DFF, 0xFF2F2A3B, 0xFFD93A3F, 0xFF00A888, 0xFF338CED).forEach {
            val fondo = Color(it)
            assertTrue("contrasto su ${it.toString(16)}", contrastRatio(badgeIconColor(fondo), fondo) >= 3.0)
        }
    }
}
