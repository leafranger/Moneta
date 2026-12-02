package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.NewPlace
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
        assertFalse(chiuso.discard("L1"))
        assertFalse(chiuso.retry("L1"))
        assertFalse(chiuso.sendAnyway("L1"))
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

    private fun sequenza(vararg ids: String): LocalWriter {
        val it = ids.iterator()
        return LocalWriter(db = { db }, newId = { it.next() }, clock = { 777 })
    }

    private suspend fun riga(id: String) = db.outboxDao().byEntity(id)!!

    private suspend fun impostaStato(id: String, stato: String, ambiguousSince: Long? = null) {
        val r = riga(id)
        db.outboxDao().update(r.copy(status = stato, ambiguousSince = ambiguousSince, transientFailures = if (ambiguousSince != null) 2 else 0))
        db.transactionDao().save(db.transactionDao().byLocalId(id)!!.copy(syncStatus = stato))
    }

    @Test
    fun salvaAccoda() = runBlocking {
        writer.save(spesa)
        val r = riga("L1")
        assertEquals(OutboxOp.CREATE_TRANSACTION, r.op)
        assertEquals(OutboxStatus.PENDING, r.status)
        assertEquals(777L, r.createdAt)
    }

    @Test
    fun salvaConNegozioNuovo() = runBlocking {
        val w = sequenza("T1", "L1")
        assertEquals("L1", w.save(spesa.copy(newPlace = NewPlace("  Bar Nuovo ", "5"))))
        val tag = db.tagDao().byId("local:T1")!!
        assertEquals("Bar Nuovo", tag.name)
        assertEquals("5", tag.groupId)
        assertTrue(tag.pending)
        assertTrue(riga("local:T1").id < riga("L1").id)
        assertEquals(OutboxOp.CREATE_TAG, riga("local:T1").op)
        assertTrue(db.transactionDao().byLocalId("L1")!!.tagIds.split(",").contains("local:T1"))
    }

    @Test
    fun annullaTogliePureNegozioECoda() = runBlocking {
        val w = sequenza("T1", "L1")
        w.save(spesa.copy(newPlace = NewPlace("Bar", "5")))
        assertTrue(w.undo("L1"))
        assertNull(db.outboxDao().byEntity("L1"))
        assertNull(db.outboxDao().byEntity("local:T1"))
        assertNull(db.tagDao().byId("local:T1"))
        assertEquals(0, db.transactionDao().count())
    }

    @Test
    fun scartaNonTogliNegozioUsatoAncora() = runBlocking {
        val w = sequenza("T1", "L1", "L2")
        w.save(spesa.copy(newPlace = NewPlace("Bar", "5")))
        w.save(spesa.copy(tagIds = listOf("local:T1")))
        assertTrue(w.discard("L1"))
        assertNotNull(db.tagDao().byId("local:T1"))
        assertNotNull(db.outboxDao().byEntity("local:T1"))
        assertNull(db.outboxDao().byEntity("L1"))
        assertEquals(1, db.transactionDao().count())
    }

    @Test
    fun nonScartaInInvio() = runBlocking {
        writer.save(spesa)
        impostaStato("L1", OutboxStatus.PROCESSING)
        assertFalse(writer.discard("L1"))
        assertEquals(1, db.transactionDao().count())
        assertNotNull(db.outboxDao().byEntity("L1"))
    }

    @Test
    fun riprovaRimetteInCodaAncheIlNegozio() = runBlocking {
        val w = sequenza("T1", "L1")
        w.save(spesa.copy(newPlace = NewPlace("Bar", "5")))
        impostaStato("L1", OutboxStatus.FAILED)
        db.outboxDao().update(riga("local:T1").copy(status = OutboxStatus.FAILED))
        assertTrue(w.retry("L1"))
        assertEquals(OutboxStatus.PENDING, riga("L1").status)
        assertEquals(OutboxStatus.PENDING, riga("local:T1").status)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("L1")!!.syncStatus)
    }

    @Test
    fun riprovaConservaLEsitoSconosciuto() = runBlocking {
        writer.save(spesa)
        impostaStato("L1", OutboxStatus.FAILED, ambiguousSince = 5)
        assertTrue(writer.retry("L1"))
        val r = riga("L1")
        assertEquals(OutboxStatus.PENDING, r.status)
        assertEquals(5L, r.ambiguousSince)
        assertEquals(0, r.transientFailures)
    }

    @Test
    fun inviaComunqueCambiaId() = runBlocking {
        val w = sequenza("L1", "NUOVO")
        w.save(spesa)
        impostaStato("L1", OutboxStatus.NEEDS_REVIEW, ambiguousSince = 5)
        assertTrue(w.sendAnyway("L1"))
        val r = riga("L1")
        assertEquals(OutboxStatus.PENDING, r.status)
        assertEquals("NUOVO", r.clientSessionId)
        assertNull(r.ambiguousSince)
        assertEquals(0, r.transientFailures)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("L1")!!.syncStatus)
    }
}
