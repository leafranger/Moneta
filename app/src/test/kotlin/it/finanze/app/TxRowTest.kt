package it.finanze.app

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.categoryNodes
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.rowStatusOf
import it.finanze.app.ui.transactions.buildTxRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TxRowTest {
    private val categorie = mapOf("caffe" to "Caffè")
    private val conti = mapOf("c1" to "Contanti", "c2" to "Risparmi")
    private val tag = mapOf("bar" to "Bar Centrale")
    private val luoghi = setOf("bar")

    @Test fun titoloArticoloSottotitoloCategoriaENegozio() {
        val r = buildTxRow(tx("a", 1, 9, "bar", comment = "Tè al limone — senza zucchero"), categorie, conti, tag, luoghi)
        assertEquals("Tè al limone", r.title)
        assertEquals("Bar Centrale · Contanti", r.subtitle)
        assertEquals("Caffè", r.categoryName)
    }

    @Test fun senzaArticoloTitoloCategoria() {
        val r = buildTxRow(tx("a", 1, 9, "bar"), categorie, conti, tag, luoghi)
        assertEquals("Caffè", r.title)
        assertEquals("Bar Centrale · Contanti", r.subtitle)
    }

    @Test fun sottotitoloNegozioEConto() {
        assertEquals("Bar Centrale · Contanti", buildTxRow(tx("a", 1, 9, "bar"), categorie, conti, tag, luoghi).subtitle)
        assertEquals("Contanti", buildTxRow(tx("a", 1, 9), categorie, conti, tag, luoghi).subtitle)
    }

    @Test fun orarioDellaRiga() {
        // 09:00 a Roma d'inverno (offset 60 minuti)
        assertEquals("09:00", buildTxRow(tx("a", 1, 9), categorie, conti, tag, luoghi).timeText)
    }

    private fun cat(id: String, parent: String, icon: String = "", color: String = "") =
        CategoryEntity(id, parent, "Cat$id", 3, false, 0, icon, color)

    @Test fun iconaEColoreDellaCategoria() {
        // La principale ha icona (id 1: cibo) e colore; la figlia non ha né l'una né l'altro
        val nodi = categoryNodes(listOf(cat("p", "0", icon = "1", color = "E8833A"), cat("f", "p"), cat("g", "p", icon = "30", color = "B07A4F")))
        val figlia = buildTxRow(tx("a", 1, 9, cat = "f"), categorie, conti, tag, luoghi, nodi = nodi)
        assertEquals(EzbIcons.category("1"), figlia.categoryIcon)
        assertEquals(0xFFE8833AL, figlia.categoryColor)
        val propria = buildTxRow(tx("a", 1, 9, cat = "g"), categorie, conti, tag, luoghi, nodi = nodi)
        assertEquals(EzbIcons.category("30"), propria.categoryIcon)
        assertEquals(0xFFB07A4FL, propria.categoryColor)
        assertNull(buildTxRow(tx("a", 1, 9, cat = "zz"), categorie, conti, tag, luoghi, nodi = nodi).categoryIcon)
    }

    @Test fun iconaDelTrasferimento() {
        val r = buildTxRow(tx("a", 1, 9, type = 4, dest = "c2"), categorie, conti, tag, luoghi)
        assertEquals(EzbIcons.TRANSFER, r.categoryIcon)
        assertEquals(0xFFA98BFFL, r.categoryColor)
    }

    @Test fun permessi() {
        fun riga(t: it.finanze.app.data.local.TransactionEntity, sending: Boolean = false, maybe: Boolean = false) =
            buildTxRow(t, categorie, conti, tag, luoghi, sending = sending, maybeOnServer = maybe)
        val base = tx("a", 1, 9)
        assertTrue(riga(base).canEdit)
        assertTrue(riga(base).canDelete)
        // correzione di saldo: non si modifica, si elimina
        assertFalse(riga(tx("a", 1, 9, type = 1)).canEdit)
        assertTrue(riga(tx("a", 1, 9, type = 1)).canDelete)
        // il server non la lascia modificare
        assertFalse(riga(base.copy(editable = false)).canEdit)
        assertFalse(riga(base.copy(editable = false)).canDelete)
        // da controllare, esito sconosciuto, conflitto, in invio
        assertFalse(riga(base.copy(syncStatus = SyncStatus.NEEDS_REVIEW)).canEdit)
        assertTrue(riga(base.copy(syncStatus = SyncStatus.NEEDS_REVIEW)).canDelete)
        assertFalse(riga(base, maybe = true).canEdit)
        assertFalse(riga(base.copy(syncStatus = SyncStatus.CONFLICT)).canEdit)
        assertFalse(riga(base, sending = true).canEdit)
        assertFalse(riga(base, sending = true).canDelete)
        // la modifica locale in attesa si vede
        assertEquals(LocalChange.MODIFY, riga(base.copy(localChange = LocalChange.MODIFY)).pendingChange)
        assertNull(riga(base).pendingChange)
    }

    @Test fun statiDellaRiga() {
        assertEquals(RowStatus.REVIEW, rowStatusOf(SyncStatus.NEEDS_REVIEW))
        assertEquals(RowStatus.ERROR, rowStatusOf(SyncStatus.FAILED))
        assertEquals(RowStatus.PENDING, rowStatusOf(SyncStatus.PROCESSING))
        assertEquals(RowStatus.PENDING, rowStatusOf(SyncStatus.PENDING))
    }

    @Test fun laRigaPortaIlMotivoDellErrore() {
        val r = buildTxRow(tx("a", 1, 9, "bar"), categorie, conti, tag, luoghi, error = "Categoria non valida")
        assertEquals("Categoria non valida", r.error)
    }

    @Test fun trasferimentoSottotitoloConti() {
        val r = buildTxRow(tx("a", 1, 9, type = 4, dest = "c2", comment = "Giroconto"), categorie, conti, tag, luoghi)
        assertEquals("Giroconto", r.title)
        assertEquals("Contanti → Risparmi", r.subtitle)
    }
}
