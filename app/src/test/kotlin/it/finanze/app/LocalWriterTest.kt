package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LocalWriterTest {

    private lateinit var db: FinanzeDatabase
    private lateinit var writer: LocalWriter

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
        writer = LocalWriter(db = { db }, newId = { "L1" }, clock = { 777 })
    }

    @After
    fun chiudi() = db.close()

    private val spesa = NewTransaction(
        type = 3, categoryId = "5", sourceAccountId = "2", destinationAccountId = "9",
        amountCents = 1250, tagIds = listOf("b", "a"), comment = "caffè", time = 1000, utcOffsetMinutes = 60,
    )

    @Test
    fun salvaComePending() = runBlocking {
        assertEquals("L1", writer.save(spesa))
        val riga = db.transactionDao().observeRecent(10).first().single()
        assertEquals("L1", riga.localId)
        assertNull(riga.remoteId)
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        assertNull(riga.baseHash)
        assertFalse(riga.hideAmount)
        assertEquals("a,b", riga.tagIds)
        assertEquals(777L, riga.localUpdatedAt)
        assertEquals(1250L, riga.sourceAmount)
        // Un'uscita non ha conto né importo di destinazione, come quelle del server
        assertNull(riga.destinationAccountId)
        assertNull(riga.destinationAmount)
        assertEquals(60, riga.utcOffset)
    }

    @Test
    fun giroconto() = runBlocking {
        writer.save(spesa.copy(type = 4))
        val riga = db.transactionDao().observeRecent(10).first().single()
        assertEquals("9", riga.destinationAccountId)
        assertEquals(1250L, riga.destinationAmount)
    }

    @Test
    fun annullaCancella() = runBlocking {
        writer.save(spesa)
        assertTrue(writer.undo("L1"))
        assertEquals(0, db.transactionDao().count())
    }

    @Test
    fun annullaNonToccaSynced() = runBlocking {
        db.transactionDao().insertLocal(
            TransactionEntity(
                "L1", "77", 3, "5", 1000, 60, "2", null, 100, null, false, "", "",
                SyncStatus.SYNCED, "h", 0,
            ),
        )
        assertFalse(writer.undo("L1"))
        assertEquals(1, db.transactionDao().count())
    }

    @Test
    fun databaseChiuso() = runBlocking {
        val chiuso = LocalWriter(db = { null }, clock = { 0 })
        assertNull(chiuso.save(spesa))
        assertFalse(chiuso.undo("L1"))
    }

    @Test
    fun pullNonCancellaPending() = runBlocking {
        writer.save(spesa)
        val dao = db.transactionDao()
        val ids = dao.syncedRemoteIdsBetween(0, 5000)
        dao.deleteSyncedByRemoteIds(ids)
        dao.deleteSyncedByRemoteIds(emptyList())
        assertEquals(1, dao.count())
    }
}
