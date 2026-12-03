package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.toEntity
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.ui.conflict.ConflictUi
import it.finanze.app.ui.conflict.ConflictViewModel
import it.finanze.app.ui.conflict.differingFields
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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

// Conflitto: le due versioni a confronto e la scelta di una
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class ConflictViewModelTest {

    private lateinit var db: FinanzeDatabase
    private lateinit var writer: LocalWriter
    private lateinit var vm: ConflictViewModel
    private val accodata = CompletableDeferred<Unit>()

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        db.openHelper.writableDatabase
        writer = LocalWriter(db = { db }, newId = { "L1" }, clock = { 777 })
        vm = ConflictViewModel(db, writer, "S1", onQueued = { accodata.complete(Unit) })
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(listOf(vm), db)

    private suspend fun attendi(cond: (ConflictUi?) -> Boolean): ConflictUi? =
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.ui.first(cond) } }

    private val dalServer = TransactionDto(
        id = "77", type = TxType.EXPENSE, categoryId = "rs", time = 1000, utcOffset = 60,
        sourceAccountId = "c1", sourceAmount = 1200, comment = "Pizza margherita", editable = true,
    )

    /** Sul telefono 9,50 in Pizzeria; [server] null = cancellata sul server. */
    private suspend fun inConflitto(server: TransactionDto?) {
        db.accountDao().replaceAll(listOf(AccountEntity("c1", "0", "Carta", 1, "EUR", 0, true, false, false, 0)))
        db.categoryDao().replaceAll(
            listOf(CategoryEntity("pz", "0", "Pizzeria", 3, false, 0), CategoryEntity("rs", "0", "Ristorante", 3, false, 1)),
        )
        db.transactionDao().insertLocal(
            TransactionEntity(
                "S1", "77", 3, "pz", 1000, 60, "c1", null, 950, null, false, "", "Pizza margherita",
                SyncStatus.CONFLICT, "h", 1, localChange = LocalChange.MODIFY,
                serverSnapshot = server?.toSnapshot(), serverDeleted = server == null,
            ),
        )
        db.outboxDao().insert(
            OutboxEntity(op = OutboxOp.MODIFY_TRANSACTION, entityId = "S1", status = OutboxStatus.CONFLICT, createdAt = 1, updatedAt = 1),
        )
    }

    @Test
    fun campiDiversi() = runTest {
        inConflitto(dalServer)
        val ui = attendi { it != null }!!
        assertEquals(setOf("amount", "category"), ui.differing)
        assertFalse(ui.serverDeleted)
        assertTrue(ui.local.row.amountText.contains("9,50"))
        assertTrue(ui.server!!.row.amountText.contains("12,00"))
        assertEquals("Pizzeria", ui.local.categoryPath)
        assertEquals("Ristorante", ui.server!!.categoryPath)
    }

    @Test
    fun tieniIlServer() = runTest {
        inConflitto(dalServer)
        attendi { it != null }
        vm.keepServer()
        withContext(Dispatchers.Default) { withTimeout(5_000) { accodata.await() } }
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(1200L, tx.sourceAmount)
        assertEquals("rs", tx.categoryId)
        assertEquals(SyncStatus.SYNCED, tx.syncStatus)
        assertNull(db.outboxDao().byEntity("S1"))
        // Risolto: non c'è più nulla da confrontare
        assertNull(attendi { it == null })
    }

    @Test
    fun tieniIlTelefono() = runTest {
        inConflitto(dalServer)
        attendi { it != null }
        vm.keepLocal()
        withContext(Dispatchers.Default) { withTimeout(5_000) { accodata.await() } }
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(950L, tx.sourceAmount)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity("S1")!!.status)
    }

    @Test
    fun cancellataSulServer() = runTest {
        inConflitto(null)
        val ui = attendi { it != null }!!
        assertNull(ui.server)
        assertTrue(ui.serverDeleted)
        assertTrue(ui.differing.isEmpty())
        vm.keepServer()
        withContext(Dispatchers.Default) { withTimeout(5_000) { accodata.await() } }
        assertNull(db.transactionDao().byLocalId("S1"))
    }

    @Test
    fun nonInConflittoNonMostraNulla() = runTest {
        inConflitto(dalServer)
        attendi { it != null }
        db.transactionDao().save(db.transactionDao().byLocalId("S1")!!.copy(syncStatus = SyncStatus.SYNCED))
        assertNull(attendi { it == null })
    }

    @Test
    fun fotoImportoNascostoEPosizioneContano() {
        val telefono = dalServer.toEntity("S1", 0)
        val server = dalServer.copy(
            pictures = listOf(PictureDto("p1", "pictures/p1.jpg")), hideAmount = true, geoLocation = GeoLocationDto(45.46, 9.19),
        ).toEntity("S1", 0)
        assertEquals(setOf("pictures", "hideAmount", "position"), differingFields(telefono, server, emptySet()))
        assertTrue(differingFields(telefono, telefono, emptySet()).isEmpty())
    }
}
