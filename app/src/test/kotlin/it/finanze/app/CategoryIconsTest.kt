package it.finanze.app

import it.finanze.app.domain.IconKey
import it.finanze.app.domain.iconFor
import org.junit.Assert.assertEquals
import org.junit.Test

class CategoryIconsTest {
    @Test fun caffe() = assertEquals(IconKey.CAFE, iconFor("Caffè"))
    @Test fun bar() = assertEquals(IconKey.BAR, iconFor("Bar e aperitivi"))
    @Test fun supermercato() = assertEquals(IconKey.GROCERY, iconFor("Supermercato"))
    @Test fun stipendio() = assertEquals(IconKey.SALARY, iconFor("Stipendio"))
    @Test fun barcaNonEBar() = assertEquals(IconKey.OTHER, iconFor("Barca"))
    @Test fun varie() = assertEquals(IconKey.OTHER, iconFor("Varie"))
}
