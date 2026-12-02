package it.finanze.app

import it.finanze.app.domain.IconKey
import it.finanze.app.domain.iconFor
import androidx.compose.ui.graphics.Color
import it.finanze.app.ui.components.categoryTint
import it.finanze.app.ui.theme.contrastRatio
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

    private val fondo = Color(0xFF0F0D14)

    @Test fun senzaColoreGrigioNeutro() = assertEquals(Color(0xFF9C96AB), categoryTint(null))
    @Test fun coloreGiaLeggibileInvariato() = assertEquals(Color(0xFFD93A3F), categoryTint(Color(0xFFD93A3F)))

    @Test fun leggibileSuOgniColore() {
        listOf(0xFF000080, 0xFF1C1925, 0xFF000001, 0xFF3A2780, 0xFF7C4DFF, 0xFFC6F432).forEach {
            assertTrue("contrasto su ${it.toString(16)}", contrastRatio(categoryTint(Color(it)), fondo) >= 3.0)
        }
    }

    @Test fun siSchiarisceQuantoBasta() {
        assertTrue(contrastRatio(categoryTint(Color(0xFF000080)), fondo) < 4.5)
    }
}
