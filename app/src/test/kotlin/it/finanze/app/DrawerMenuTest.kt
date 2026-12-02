package it.finanze.app

import it.finanze.app.ui.components.inEdgeZone
import it.finanze.app.ui.shell.MenuItem
import it.finanze.app.ui.shell.menuBadge
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerMenuTest {
    @Test fun badgeDellaSincronizzazioneSegueLaCoda() {
        assertNull(menuBadge(MenuItem.SYNC, 0))
        assertEquals("1 in coda", menuBadge(MenuItem.SYNC, 1))
        assertEquals("3 in coda", menuBadge(MenuItem.SYNC, 3))
    }

    @Test fun levociDisattivateDiconoPresto() {
        listOf(MenuItem.CATEGORIES, MenuItem.PLACES, MenuItem.PEOPLE, MenuItem.AI).forEach {
            assertFalse(it.enabled)
            assertEquals("presto", menuBadge(it, 0))
            assertEquals("presto", menuBadge(it, 5))
        }
    }

    @Test fun soloIlBordoSinistroApreIlMenu() {
        val bordo = 63f // 24 dp a densità 2,625
        assertTrue(inEdgeZone(0f, bordo))
        assertTrue(inEdgeZone(62.9f, bordo))
        assertFalse(inEdgeZone(63f, bordo))
        assertFalse(inEdgeZone(500f, bordo))
        assertFalse(inEdgeZone(-1f, bordo))
    }

    @Test fun impostazioniESincronizzazioneSonoAbilitate() {
        assertTrue(MenuItem.SETTINGS.enabled)
        assertTrue(MenuItem.SYNC.enabled)
        assertNull(menuBadge(MenuItem.SETTINGS, 4))
    }
}
