package it.finanze.app

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxRow
import it.finanze.app.ui.transactions.TransactionsUi
import it.finanze.app.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Movimenti: le spese in errore o da controllare mostrano il motivo e si possono rimettere in coda
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class TransactionsViewModelTest {

    private lateinit var db: FinanzeDatabase
    private lateinit var vm: TransactionsViewModel
    private var richieste = 0

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        db.openHelper.writableDatabase
        val writer = LocalWriter(db = { db }, clock = { 777 })
        vm = TransactionsViewModel(db, writer, clock = { 1_000_000L }, onQueued = { richieste++ })
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(listOf(vm), db)

    private suspend fun righe(cond: (List<TxRow>) -> Boolean): List<TxRow> =
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { vm.ui.first { u: TransactionsUi -> cond(u.groups.flatMap { it.rows }) } }
        }.groups.flatMap { it.rows }

    /** Una spesa ferma con la sua riga di coda nello stato dato, scritte insieme: i flussi non vedono mai metà. */
    private suspend fun semina(stato: String, errore: String?, ambiguousSince: Long? = null): Unit = db.withTransaction {
        db.transactionDao().insertLocal(tx("a", 0, 9).copy(syncStatus = stato))
        db.outboxDao().insert(
            it.finanze.app.data.local.OutboxEntity(
                op = OutboxOp.CREATE_TRANSACTION, entityId = "a", status = stato, lastError = errore,
                ambiguousSince = ambiguousSince, createdAt = 1, updatedAt = 1,
            ),
        )
    }

    @Test
    fun erroreHaIlMotivo() = runBlocking {
        semina(OutboxStatus.FAILED, "Negozio «Bar» non accettato: nome già usato")
        val riga = righe { it.any { r -> r.status == RowStatus.ERROR } }.single()
        assertEquals("Negozio «Bar» non accettato: nome già usato", riga.error)
    }

    @Test
    fun rigaAPostoSenzaMotivo() = runBlocking {
        db.transactionDao().insertLocal(tx("a", 0, 9))
        assertNull(righe { it.isNotEmpty() }.single().error)
    }

    @Test
    fun riprovaRimetteInCodaEChiedeInvio() = runBlocking {
        semina(OutboxStatus.FAILED, "Categoria non valida")
        righe { it.any { r -> r.status == RowStatus.ERROR } }
        vm.retry("a")
        righe { it.any { r -> r.status == RowStatus.PENDING } }
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("a")!!.syncStatus)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity("a")!!.status)
        assertEquals(1, richieste)
    }

    @Test
    fun inviaComunqueDaControllare() = runBlocking {
        semina(OutboxStatus.NEEDS_REVIEW, "Potrebbe essere già sul server")
        righe { it.any { r -> r.status == RowStatus.REVIEW } }
        vm.sendAnyway("a")
        righe { it.any { r -> r.status == RowStatus.PENDING } }
        assertEquals(1, richieste)
    }

    @Test
    fun inInvioSiVede() = runBlocking {
        semina(OutboxStatus.PROCESSING, null)
        val riga = righe { it.any { r -> r.sending } }.single()
        assertEquals(RowStatus.PENDING, riga.status)
        assertTrue(riga.sending)
    }

    @Test
    fun inCodaConEsitoSconosciuto() = runBlocking {
        semina(OutboxStatus.PENDING, null, ambiguousSince = 5)
        val riga = righe { it.any { r -> r.maybeOnServer } }.single()
        assertTrue(riga.maybeOnServer)
        assertFalse(riga.sending)
    }

    @Test
    fun eliminaTogliLaSpesaInErrore() = runBlocking {
        semina(OutboxStatus.FAILED, "x")
        righe { it.isNotEmpty() }
        vm.delete("a")
        righe { it.isEmpty() }
        assertNull(db.outboxDao().byEntity("a"))
    }
}
