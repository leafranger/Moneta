package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// I DAO non devono mai sovrascrivere modifiche locali non ancora inviate
@RunWith(AndroidJUnit4::class)
class DaosTest {

    private lateinit var db: FinanzeDatabase

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
    }

    @After
    fun chiudi() = db.close()

    private fun conto(id: String) = AccountEntity(id, "0", "c$id", 1, "EUR", 0, true, false, false, 0)

    private fun tx(localId: String, remoteId: String?, time: Long = 1, status: String = SyncStatus.SYNCED, comment: String = "") =
        TransactionEntity(
            localId = localId, remoteId = remoteId, type = 3, categoryId = "1", time = time, utcOffset = 60,
            sourceAccountId = "1", destinationAccountId = null, sourceAmount = 100, destinationAmount = null,
            hideAmount = false, tagIds = "", comment = comment, syncStatus = status, baseHash = null, localUpdatedAt = 0,
        )

    @Test
    fun replaceAllSostituisce() = runBlocking {
        db.accountDao().replaceAll(listOf(conto("1"), conto("2"), conto("3")))
        db.accountDao().replaceAll(listOf(conto("4"), conto("5")))
        assertEquals(listOf("4", "5"), db.accountDao().observeAll().first().map { it.id })
    }

    @Test
    fun upsertNonToccaPending() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("L1", "9", status = SyncStatus.PENDING, comment = "locale"))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "server")))
        assertEquals("locale", dao.observeRecent(10).first().single().comment)
    }

    @Test
    fun upsertAggiornaSynced() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("L1", "9", comment = "vecchio"))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "server")))
        val riga = dao.observeRecent(10).first().single()
        assertEquals("server", riga.comment)
        assertEquals("L1", riga.localId)
    }

    @Test
    fun upsertInserisceNuove() = runBlocking {
        val dao = db.transactionDao()
        dao.upsertFromServer(listOf(tx("A", "1"), tx("B", "2")))
        assertEquals(2, dao.count())
    }

    @Test
    fun deleteSoloSynced() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("L9", "9"))
        dao.insertLocal(tx("L10", "10", status = SyncStatus.PENDING))
        dao.deleteSyncedByRemoteIds(listOf("9", "10"))
        assertEquals(listOf("10"), dao.observeRecent(10).first().map { it.remoteId })
    }

    @Test
    fun recentiInOrdine() = runBlocking {
        val dao = db.transactionDao()
        dao.upsertFromServer(listOf(tx("A", "1", time = 1), tx("B", "2", time = 3), tx("C", "3", time = 2)))
        assertEquals(listOf(3L, 2L, 1L), dao.observeRecent(10).first().map { it.time })
    }

    @Test
    fun syncedNellIntervallo() = runBlocking {
        val dao = db.transactionDao()
        dao.upsertFromServer(listOf(tx("A", "1", time = 5), tx("B", "2", time = 50)))
        dao.insertLocal(tx("C", "3", time = 6, status = SyncStatus.PENDING))
        assertEquals(listOf("1"), dao.syncedRemoteIdsBetween(0, 10))
    }

    @Test
    fun sommaUsciteTraDate() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("A", "1", time = 10).copy(sourceAmount = 120))
        dao.insertLocal(tx("B", "2", time = 11).copy(type = 2, sourceAmount = 1000))
        dao.insertLocal(tx("C", "3", time = 99).copy(sourceAmount = 500))
        assertEquals(120L, dao.observeExpenseSum(0, 20).first())
        assertEquals(0L, dao.observeExpenseSum(200, 300).first())
        assertEquals(listOf(11L, 10L), dao.observeBetween(0, 20).first().map { it.time })
        assertEquals(listOf("C", "B", "A"), dao.since(5).map { it.localId })
    }

    @Test
    fun contaPending() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("A", null, status = SyncStatus.PENDING))
        dao.insertLocal(tx("B", "2"))
        assertEquals(1, dao.observePendingCount().first())
        assertEquals(1, dao.deletePending("A"))
        assertEquals(0, dao.deletePending("B"))
        assertEquals(0, dao.observePendingCount().first())
    }

    @Test
    fun replaceAllTieneITagLocali() = runBlocking {
        val dao = db.tagDao()
        dao.insertLocal(TagEntity("local:a", "Bar Nuovo", "5", false, 0, pending = true))
        dao.replaceAll(listOf(TagEntity("31", "Bar", "5", false, 1)), listOf(TagGroupEntity("5", "Negozi", 0)))
        assertEquals(setOf("31", "local:a"), dao.observeAll().first().map { it.id }.toSet())
    }

    @Test
    fun withTagTrovaSoloLaVoceIntera() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("A", null, status = SyncStatus.PENDING).copy(tagIds = "1,local:a"))
        dao.insertLocal(tx("B", null, status = SyncStatus.PENDING).copy(tagIds = "local:ab"))
        dao.insertLocal(tx("C", null, status = SyncStatus.PENDING).copy(tagIds = "local:a"))
        assertEquals(setOf("A", "C"), dao.withTag("local:a").map { it.localId }.toSet())
    }

    @Test
    fun metadata() = runBlocking {
        db.metadataDao().put("last_pull", "123")
        assertEquals("123", db.metadataDao().get("last_pull"))
        assertEquals("123", db.metadataDao().observe("last_pull").first())
    }
}
