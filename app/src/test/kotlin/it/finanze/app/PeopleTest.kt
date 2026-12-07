package it.finanze.app

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.domain.PeopleOrder
import it.finanze.app.domain.balanceLabel
import it.finanze.app.domain.balanceWords
import it.finanze.app.domain.people
import it.finanze.app.domain.personColor
import it.finanze.app.domain.personGlyph
import it.finanze.app.domain.shownBalance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PeopleTest {

    private fun persona(nome: String, serverCents: Long = 0, category: Int = 6, hidden: Boolean = false) = AccountEntity(
        id = nome, parentId = "0", name = nome, category = category, currency = "EUR", balanceCents = serverCents,
        isAsset = true, isLiability = false, hidden = hidden, displayOrder = 0,
    )

    @Test fun segnoVistoDallaPersona() {
        assertEquals(-1000L, shownBalance(1000))
        assertEquals(500L, shownBalance(-500))
    }

    @Test fun parole() {
        assertEquals("ti deve 10,00 €", balanceWords(-1000))
        assertEquals("gli devi 6,50 €", balanceWords(650))
        assertEquals("in pari", balanceWords(0))
    }

    @Test fun etichettaDelSaldo() {
        assertEquals("Ti deve", balanceLabel(-500))
        assertEquals("Gli devi", balanceLabel(350))
        assertEquals("In pari", balanceLabel(0))
    }

    @Test fun ordineSaldo() {
        val conti = listOf(persona("Bea", -500), persona("Ada", 0), persona("Ugo", 2000), persona("Zoe", 2000))
        val righe = people(conti, PeopleOrder.BALANCE)
        assertEquals(listOf("Ugo", "Zoe", "Ada", "Bea"), righe.map { it.name })
        assertEquals(listOf(-2000L, -2000L, 0L, 500L), righe.map { it.shownCents })
    }

    @Test fun nascondeIPari() {
        val conti = listOf(persona("Ada", 500), persona("Bea", 0), persona("Ugo", -300))
        assertEquals(listOf("Ada", "Ugo"), people(conti, PeopleOrder.BALANCE, hideSettled = true).map { it.name })
        assertEquals(listOf("Ada", "Bea", "Ugo"), people(conti, PeopleOrder.BALANCE, hideSettled = false).map { it.name })
    }

    @Test fun ordineAlfabetico() {
        val righe = people(listOf(persona("zoe"), persona("Àda"), persona("bea")), PeopleOrder.ALPHA)
        assertEquals(listOf("Àda", "bea", "zoe"), righe.map { it.name })
    }

    @Test fun nascosteENonPersoneEscluse() {
        val conti = listOf(persona("Ada"), persona("Vecchia", hidden = true), persona("Cash", category = 1))
        assertEquals(listOf("Ada"), people(conti, PeopleOrder.ALPHA).map { it.name })
    }

    @Test fun inAttesaSiRiporta() {
        val riga = people(listOf(persona("Ada").copy(pending = true)), PeopleOrder.ALPHA).single()
        assertEquals(true, riga.pending)
    }

    @Test fun neroDiventaBianco() {
        assertEquals(0xFFFFFFFFL, personColor("000000"))
        assertEquals(0xFFFFFFFFL, personColor(""))
        assertEquals(0xFF112233L, personColor("112233"))
    }

    @Test fun iconaPersonalizzataPortaLId() {
        assertEquals("123456789", personGlyph("123456789", 1).customIconId)
        assertNull(personGlyph("900", 0).customIconId)
    }
}
