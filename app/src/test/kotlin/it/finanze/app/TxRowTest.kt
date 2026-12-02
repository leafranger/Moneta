package it.finanze.app

import it.finanze.app.ui.transactions.buildTxRow
import org.junit.Assert.assertEquals
import org.junit.Test

class TxRowTest {
    private val categorie = mapOf("caffe" to "Caffè")
    private val conti = mapOf("c1" to "Contanti", "c2" to "Risparmi")
    private val tag = mapOf("bar" to "Bar Centrale")
    private val luoghi = setOf("bar")

    @Test fun titoloArticoloSottotitoloCategoriaENegozio() {
        val r = buildTxRow(tx("a", 1, 9, "bar", comment = "Tè al limone — senza zucchero"), categorie, conti, tag, luoghi)
        assertEquals("Tè al limone", r.title)
        assertEquals("Caffè · Bar Centrale", r.subtitle)
    }

    @Test fun senzaArticoloTitoloCategoria() {
        val r = buildTxRow(tx("a", 1, 9, "bar"), categorie, conti, tag, luoghi)
        assertEquals("Caffè", r.title)
        assertEquals("Bar Centrale", r.subtitle)
    }

    @Test fun trasferimentoSottotitoloConti() {
        val r = buildTxRow(tx("a", 1, 9, type = 4, dest = "c2", comment = "Giroconto"), categorie, conti, tag, luoghi)
        assertEquals("Giroconto", r.title)
        assertEquals("Contanti → Risparmi", r.subtitle)
    }
}
