package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.contentHash
import it.finanze.app.data.remote.picturesList
import it.finanze.app.data.remote.toEntity
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.serialization.json.Json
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
    fun fotoNellaFinestra() = runBlocking {
        val ora = 1_796_047_500L
        val giorno = 86_400L
        val dao = db.transactionDao()
        fun conFoto(id: String, giorni: Int, vararg foto: String) = tx("L$id", id, time = ora - giorni * giorno).copy(
            pictures = Json.encodeToString(
                kotlinx.serialization.builtins.ListSerializer(PictureDto.serializer()),
                foto.map { PictureDto(it, "http://server/pictures/$it.jpg") },
            ),
        )
        dao.insertLocal(conFoto("1", 10, "a", "b"))
        dao.insertLocal(conFoto("2", 100, "c"))
        dao.insertLocal(tx("L3", "3", time = ora - 5 * giorno))
        // Non ancora sul server: nessuna foto da scaricare
        dao.insertLocal(conFoto("4", 1, "d").copy(localId = "L4", remoteId = null))

        val dentro = dao.picturesInWindow(ora - 60 * giorno)
        assertEquals(listOf("pictures/a.jpg", "pictures/b.jpg"), dentro.map { it.path })
        assertEquals(listOf("1", "1"), dentro.map { it.transactionRemoteId })
        assertEquals(ora - 10 * giorno, dentro.first().transactionTime)
        assertEquals(3, dao.picturesInWindow(null).size)
    }

    @Test
    fun indiceDelleImmagini() = runBlocking {
        val dao = db.cachedImageDao()
        dao.upsert(CachedImageEntity("pictures/a.jpg", ImageKind.PICTURE, "1", 10, 100, 1))
        dao.upsert(CachedImageEntity("pictures/b.jpg", ImageKind.PICTURE, "2", 20, 50, 2))
        dao.upsert(CachedImageEntity("icons/i.png", ImageKind.ICON, null, null, 7, 3))
        dao.upsert(CachedImageEntity("pictures/a.jpg", ImageKind.PICTURE, "1", 10, 120, 4))
        assertEquals(170L, dao.totalBytes(ImageKind.PICTURE))
        assertEquals(7L, dao.totalBytes(ImageKind.ICON))
        assertEquals(0L, dao.totalBytes("altro"))
        assertEquals(setOf("pictures/a.jpg", "pictures/b.jpg", "icons/i.png"), dao.observePaths().first().toSet())
        dao.delete("pictures/b.jpg")
        assertEquals(listOf("pictures/a.jpg"), dao.all(ImageKind.PICTURE).map { it.path })
        dao.deleteKind(ImageKind.PICTURE)
        assertEquals(listOf("icons/i.png"), dao.observePaths().first())
    }

    @Test
    fun replaceAllSostituisce() = runBlocking {
        db.accountDao().replaceAll(listOf(conto("1"), conto("2"), conto("3")))
        db.accountDao().replaceAll(listOf(conto("4"), conto("5")))
        assertEquals(listOf("4", "5"), db.accountDao().observeAll().first().map { it.id })
    }

    @Test
    fun replaceAllTieneLePersoneNuove() = runBlocking {
        val persona = conto("local-acc:1").copy(name = "Nicola", category = 6, pending = true)
        db.accountDao().replaceAll(listOf(conto("1")))
        db.accountDao().insertLocal(persona)
        db.accountDao().replaceAll(listOf(conto("4")))
        assertEquals(listOf("4", "local-acc:1"), db.accountDao().observeAll().first().map { it.id }.sorted())
        assertEquals(persona, db.accountDao().byId("local-acc:1"))
    }

    @Test
    fun upsertTieneLoScontrino() = runBlocking {
        val dao = db.transactionDao()
        dao.insertLocal(tx("L1", "9", comment = "vecchio").copy(groupId = "G1"))
        dao.insertLocal(tx("L2", null, status = SyncStatus.PENDING).copy(groupId = "G1"))
        db.outboxDao().insert(
            OutboxEntity(op = OutboxOp.CREATE_TRANSACTION, entityId = "L2", status = OutboxStatus.PENDING, attempts = 1, createdAt = 0, updatedAt = 0),
        )
        dao.upsertFromServer(listOf(tx("N1", "9", comment = "server"), tx("N2", "10")), dao.unsentWithoutRemote())
        assertEquals(listOf("L1", "L2"), dao.inGroup("G1").map { it.localId })
        assertEquals("server", dao.byLocalId("L1")!!.comment)
        assertEquals("10", dao.byLocalId("L2")!!.remoteId)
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

    /** Riga del server [remoteId] modificata sul telefono (commento "locale"), partita dalla versione [base]. */
    private suspend fun modificataQui(base: TransactionEntity, change: String = LocalChange.MODIFY, coda: String = OutboxStatus.PENDING) {
        db.transactionDao().insertLocal(
            base.copy(comment = "locale", syncStatus = SyncStatus.PENDING, baseHash = base.contentHash(), localChange = change),
        )
        val op = if (change == LocalChange.DELETE) OutboxOp.DELETE_TRANSACTION else OutboxOp.MODIFY_TRANSACTION
        db.outboxDao().insert(OutboxEntity(op = op, entityId = base.localId, status = coda, createdAt = 0, updatedAt = 0))
    }

    @Test
    fun modificaInCodaNonSovrascrittaDalPull() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "base")))
        val riga = dao.byLocalId("L1")!!
        assertEquals("locale", riga.comment)
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        // La copia del server segue il download: serve al saldo mostrato
        assertEquals("base", Json.decodeFromString(TransactionDto.serializer(), riga.serverSnapshot!!).comment)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity("L1")!!.status)
    }

    @Test
    fun modificaGiaArrivataAggiornaLaCopiaDelServer() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"))
        // Il server ha già la versione del telefono (invio senza risposta): il suo saldo la conta già
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "locale")))
        val riga = dao.byLocalId("L1")!!
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        assertEquals("locale", Json.decodeFromString(TransactionDto.serializer(), riga.serverSnapshot!!).comment)
    }

    @Test
    fun nonConfermateSoloInAttesaOInInvio() = runBlocking {
        val dao = db.transactionDao()
        listOf(
            SyncStatus.PENDING, SyncStatus.PROCESSING, SyncStatus.FAILED,
            SyncStatus.NEEDS_REVIEW, SyncStatus.CONFLICT, SyncStatus.SYNCED,
        ).forEachIndexed { i, stato -> dao.insertLocal(tx("L$i", null, status = stato)) }
        assertEquals(setOf("L0", "L1"), dao.observeUnconfirmed().first().map { it.localId }.toSet())
    }

    @Test
    fun aggiungeAlSaldo() = runBlocking {
        db.accountDao().insertLocal(conto("1").copy(balanceCents = 1000))
        db.accountDao().addToBalance("1", -350)
        assertEquals(650L, db.accountDao().byId("1")!!.balanceCents)
    }

    @Test
    fun modificataQuiELaEConflitto() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "web")))
        val riga = dao.byLocalId("L1")!!
        assertEquals("locale", riga.comment)
        assertEquals(SyncStatus.CONFLICT, riga.syncStatus)
        assertFalse(riga.serverDeleted)
        val server = Json.decodeFromString(TransactionDto.serializer(), riga.serverSnapshot!!)
        assertEquals("web", server.comment)
        assertEquals("9", server.id)
        assertEquals(OutboxStatus.CONFLICT, db.outboxDao().byEntity("L1")!!.status)
    }

    @Test
    fun modificaRifiutataELaEConflitto() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"), coda = OutboxStatus.FAILED)
        dao.save(dao.byLocalId("L1")!!.copy(syncStatus = SyncStatus.FAILED))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "base")))
        assertEquals(SyncStatus.FAILED, dao.byLocalId("L1")!!.syncStatus)
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "web")))
        assertEquals(SyncStatus.CONFLICT, dao.byLocalId("L1")!!.syncStatus)
        assertEquals(OutboxStatus.CONFLICT, db.outboxDao().byEntity("L1")!!.status)
    }

    @Test
    fun modificaGiaArrivataNonEConflitto() = runBlocking {
        // Il server ha già la versione del telefono (es. risposta di modify persa): la conferma la coda
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "locale")))
        assertEquals(SyncStatus.PENDING, dao.byLocalId("L1")!!.syncStatus)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity("L1")!!.status)
    }

    @Test
    fun baseHashNulloPrendeIlServer() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9", comment = "base"))
        assertTrue(LocalWriter(db = { db }, clock = { 5 }).revertChange("L1"))
        assertNull(dao.byLocalId("L1")!!.baseHash)
        val server = tx("NUOVO", "9", comment = "locale")
        dao.upsertFromServer(listOf(server))
        val riga = dao.byLocalId("L1")!!
        assertEquals("locale", riga.comment)
        assertEquals(server.contentHash(), riga.baseHash)
        assertEquals(SyncStatus.SYNCED, riga.syncStatus)
        assertEquals(5L, riga.localUpdatedAt)
    }

    @Test
    fun syncedUgualeNonCambia() = runBlocking {
        val dao = db.transactionDao()
        val base = tx("L1", "9", comment = "base")
        dao.insertLocal(base.copy(baseHash = base.contentHash(), localUpdatedAt = 3))
        dao.upsertFromServer(listOf(tx("NUOVO", "9", comment = "base").copy(localUpdatedAt = 99)))
        assertEquals(base.copy(baseHash = base.contentHash(), localUpdatedAt = 3), dao.byLocalId("L1"))
    }

    @Test
    fun collegaLaSpesaInCodaImpostaBaseHash() = runBlocking {
        val dao = db.transactionDao()
        val locale = tx("L1", null, status = SyncStatus.PENDING, comment = "caffè")
        dao.insertLocal(locale)
        val server = tx("NUOVO", "9", comment = "caffè")
        dao.upsertFromServer(listOf(server), unsent = listOf(locale))
        val riga = dao.byLocalId("L1")!!
        assertEquals("9", riga.remoteId)
        assertEquals(SyncStatus.SYNCED, riga.syncStatus)
        assertEquals(server.contentHash(), riga.baseHash)
    }

    @Test
    fun eliminazioneInConflittoRestaVisibile() = runBlocking {
        val dao = db.transactionDao()
        modificataQui(tx("L1", "9"), change = LocalChange.DELETE)
        assertTrue(dao.observeVisible(10).first().isEmpty())
        val out = db.outboxDao().byEntity("L1")!!
        db.outboxDao().update(out.copy(status = OutboxStatus.CONFLICT))
        assertEquals(listOf("L1"), dao.observeVisible(10).first().map { it.localId })
    }

    @Test
    fun metadata() = runBlocking {
        db.metadataDao().put("last_pull", "123")
        assertEquals("123", db.metadataDao().get("last_pull"))
        assertEquals("123", db.metadataDao().observe("last_pull").first())
    }

    @Test
    fun upsertAggiornaEditableEFotoAncheConImprontaUguale() = runBlocking {
        val dao = db.transactionDao()
        val dalServer = TransactionDto(
            id = "9", type = TxType.EXPENSE, categoryId = "1", time = 1, utcOffset = 60, sourceAccountId = "1",
            sourceAmount = 100, comment = "uguale", editable = true, pictures = listOf(PictureDto("p1", "pictures/vecchia.jpg")),
        )
        dao.insertLocal(dalServer.toEntity("L1", 0))
        // Stessa impronta (le foto contano per id), ma ora non è più modificabile e l'indirizzo della foto è cambiato
        dao.upsertFromServer(
            listOf(dalServer.copy(editable = false, pictures = listOf(PictureDto("p1", "pictures/nuova.jpg"))).toEntity("NUOVO", 5)),
        )
        val riga = dao.byLocalId("L1")!!
        assertFalse(riga.editable)
        assertEquals("pictures/nuova.jpg", riga.picturesList().single().originalUrl)
        assertEquals(0L, riga.localUpdatedAt)
    }
}
