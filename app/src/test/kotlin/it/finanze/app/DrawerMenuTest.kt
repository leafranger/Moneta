package it.finanze.app

import it.finanze.app.ui.components.inEdgeZone
import it.finanze.app.ui.shell.MenuItem
import it.finanze.app.ui.shell.menuBadge
import it.finanze.app.ui.shell.profileName
import it.finanze.app.ui.settings.formatBytes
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
        listOf(MenuItem.CATEGORIES, MenuItem.PLACES, MenuItem.PEOPLE).forEach {
            assertFalse(it.enabled)
            assertEquals("presto", menuBadge(it, 0))
            assertEquals("presto", menuBadge(it, 5))
        }
    }

    @Test fun modelloAiAttiva() {
        assertTrue(MenuItem.AI.enabled)
        assertEquals("Modello AI", MenuItem.AI.label)
        assertNull(menuBadge(MenuItem.AI, 0))
    }

    @Test fun soloIlBordoSinistroApreIlMenu() {
        val bordo = 63f // 24 dp a densità 2,625
        assertTrue(inEdgeZone(0f, bordo))
        assertTrue(inEdgeZone(62.9f, bordo))
        assertFalse(inEdgeZone(63f, bordo))
        assertFalse(inEdgeZone(500f, bordo))
        assertFalse(inEdgeZone(-1f, bordo))
    }

    @Test fun nomeProfilo() {
        assertEquals("Moneta", profileName(null))
        assertEquals("Moneta", profileName(""))
        assertEquals("Mirko", profileName("Mirko"))
    }

    @Test fun byteLeggibili() {
        assertEquals("0 MB", formatBytes(0))
        assertEquals("4,2 MB", formatBytes(4_404_019))
        assertEquals("84 MB", formatBytes(88_080_384))
    }

    @Test fun aggiornamentiDopoSincronizzazione() {
        assertTrue(MenuItem.UPDATES.enabled)
        assertEquals("Aggiornamenti", MenuItem.UPDATES.label)
        assertEquals(MenuItem.entries.indexOf(MenuItem.SYNC) + 1, MenuItem.entries.indexOf(MenuItem.UPDATES))
    }

    @Test fun badgeDegliAggiornamenti() {
        assertNull(menuBadge(MenuItem.UPDATES, 3))
        assertEquals("nuova", menuBadge(MenuItem.UPDATES, 0, updateAvailable = true))
        assertNull(menuBadge(MenuItem.SETTINGS, 0, updateAvailable = true))
    }

    @Test fun impostazioniESincronizzazioneSonoAbilitate() {
        assertTrue(MenuItem.SETTINGS.enabled)
        assertTrue(MenuItem.SYNC.enabled)
        assertNull(menuBadge(MenuItem.SETTINGS, 4))
    }
}
