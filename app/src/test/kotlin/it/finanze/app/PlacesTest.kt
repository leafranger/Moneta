package it.finanze.app

import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.Places
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val ROMA = ZoneId.of("Europe/Rome")
internal val ADESSO: Long = ZonedDateTime.of(2026, 12, 1, 12, 0, 0, 0, ROMA).toEpochSecond()

internal fun tx(
    id: String, giorniFa: Int, ora: Int, tag: String = "", importo: Long = 120, type: Int = 3,
    cat: String = "caffe", conto: String = "c1", dest: String? = null, comment: String = "",
): TransactionEntity {
    val t = ZonedDateTime.of(2026, 12, 1, ora, 0, 0, 0, ROMA).minusDays(giorniFa.toLong()).toEpochSecond()
    return TransactionEntity(id, null, type, cat, t, 60, conto, dest, importo, null, false, tag, comment, "synced", null, t)
}

class PlacesTest {
    private val luoghi = setOf("bar", "conad")
    private val storico =
        (1..5).map { tx("b$it", it, 9, "bar") } + (1..6).map { tx("c$it", it, 18, "conad") }

    @Test fun gruppoLuogo() {
        assertEquals("g2", Places.groupId(listOf(TagGroupEntity("g1", "Altro", 0), TagGroupEntity("g2", "Luogo", 1))))
        assertEquals("g1", Places.groupId(listOf(TagGroupEntity("g1", "luogo", 0))))
        assertNull(Places.groupId(listOf(TagGroupEntity("g1", "Altro", 0))))
    }

    @Test fun placeOf() {
        assertEquals("bar", Places.placeOf(tx("x", 0, 9, "t1,bar"), luoghi))
        assertNull(Places.placeOf(tx("x", 0, 9, "t1"), luoghi))
    }

    @Test fun suggerisceInBaseAllOra() {
        assertEquals("bar", Places.suggest(storico, luoghi, 9, ROMA, ADESSO).first())
        assertEquals("conad", Places.suggest(storico, luoghi, 18, ROMA, ADESSO).first())
    }

    @Test fun ignoraOltre90Giorni() {
        val vecchi = (1..9).map { tx("v$it", 100 + it, 9, "bar") }
        assertEquals(listOf("conad"), Places.suggest(vecchi + storico.filter { it.tagIds == "conad" }, luoghi, 9, ROMA, ADESSO))
    }

    @Test fun rispettaIlLimite() {
        assertEquals(1, Places.suggest(storico, luoghi, 9, ROMA, ADESSO, limit = 1).size)
    }
}
