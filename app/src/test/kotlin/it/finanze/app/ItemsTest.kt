package it.finanze.app

import it.finanze.app.domain.Items
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Articolo ("Cosa"): descrizione "articolo — nota", suggerimenti e categoria per negozio
class ItemsTest {
    private val luoghi = setOf("bar", "h24")

    private fun t(id: String, giorniFa: Int, negozio: String, cat: String, descrizione: String) =
        tx(id, giorniFa, 9, negozio, cat = cat).copy(comment = descrizione)

    private val storico = listOf(
        t("t1", 5, "bar", "bar", "tè al limone"),
        t("t2", 3, "bar", "bar", "TÈ AL LIMONE "),
        t("t3", 1, "bar", "bar", "Tè al limone — senza zucchero"),
        t("c1", 2, "bar", "bar", "Caffè"),
        t("c2", 4, "bar", "bar", "caffè"),
        t("m1", 1, "h24", "drinks", "Monster"),
        t("m2", 2, "h24", "drinks", "Monster — per Nicola"),
        t("m3", 3, "h24", "drinks", "monster"),
        t("m4", 4, "h24", "drinks", "Monster"),
        t("t4", 6, "h24", "drinks", "Tè al limone"),
        // Fuori dalla finestra di 90 giorni
        t("v1", 120, "bar", "bar", "Cornetto"),
        t("v2", 121, "bar", "bar", "Cornetto"),
        t("v3", 122, "bar", "bar", "Cornetto"),
    )

    @Test fun articoloPrimaDelSeparatore() {
        assertEquals("Monster", Items.itemOf("Monster — per Nicola"))
        assertEquals("Monster", Items.itemOf("  Monster  "))
        assertNull(Items.itemOf(""))
        assertNull(Items.itemOf("   — solo nota"))
    }

    @Test fun notaDopoIlSeparatore() {
        assertEquals("per Nicola", Items.noteOf("Monster — per Nicola"))
        assertEquals("solo nota", Items.noteOf("   — solo nota "))
        assertNull(Items.noteOf("Monster"))
        assertNull(Items.noteOf("Monster — "))
    }

    @Test fun confrontoSenzaMaiuscoleESpazi() {
        assertEquals("tè al limone", Items.norm(" Tè al Limone "))
    }

    @Test fun descrizioneComposta() {
        assertEquals("Monster — per Nicola", Items.compose("Monster", "per Nicola"))
        assertEquals("Monster", Items.compose(" Monster ", " "))
        assertEquals("per Nicola", Items.compose(null, "per Nicola"))
        assertEquals("", Items.compose("", null))
        assertEquals(255, Items.compose("a".repeat(200), "b".repeat(100)).length)
    }

    @Test fun suggerimentiDelNegozio() {
        assertEquals(listOf("Tè al limone", "Caffè"), Items.suggest(storico, "bar", luoghi, ADESSO))
        assertEquals(listOf("Monster", "Tè al limone"), Items.suggest(storico, "h24", luoghi, ADESSO))
        assertEquals(listOf("Monster"), Items.suggest(storico, "h24", luoghi, ADESSO, limit = 1))
    }

    @Test fun categoriaDaArticoloENegozio() {
        assertEquals("bar", Items.categoryFor(storico, "Tè al limone", "bar", luoghi))
        assertEquals("drinks", Items.categoryFor(storico, "tè al limone", "h24", luoghi))
        // Articolo mai comprato in quel negozio: l'ultima categoria dell'articolo
        assertEquals("bar", Items.categoryFor(storico, "Tè al limone", null, luoghi))
        assertEquals("drinks", Items.categoryFor(storico, "Monster", "bar", luoghi))
        assertNull(Items.categoryFor(storico, "Sconosciuto", "bar", luoghi))
        assertNull(Items.categoryFor(storico, " ", "bar", luoghi))
        assertNull(Items.categoryFor(storico, null, "bar", luoghi))
    }
}
