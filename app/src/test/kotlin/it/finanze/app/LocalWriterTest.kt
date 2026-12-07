package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.DraftEntity
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.LOCAL_ACCOUNT_PREFIX
import it.finanze.app.data.local.LOCAL_TAG_PREFIX
import it.finanze.app.data.local.PictureStatus
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.planReceipt
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.NewPlace
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.PersonData
import it.finanze.app.data.local.PersonDeleteResult
import it.finanze.app.data.local.PersonMovements
import it.finanze.app.data.local.PersonMove
import it.finanze.app.data.local.PersonResult
import it.finanze.app.data.local.observeAccountsWithPending
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEdit
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.serverVersion
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.sync.PERSON_IN_USE_MESSAGE
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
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
    fun saveReceiptAtomico() = runBlocking {
        var seq = 0
        val w = LocalWriter(db = { db }, newId = { "id${++seq}" }, clock = { 777 })
        db.seedReceipt()
        val draft = receiptDraft()
        db.draftDao().upsert(DraftEntity(draft.id, "{}", 1))
        val plan = planReceipt(draft, "2")

        val groupId = w.saveReceipt(plan, draft, time = 1000, utcOffsetMinutes = 60)!!

        // Persona nuova: conto Credito locale, saldo 0, in coda
        val persona = db.accountDao().observeAll().first().single { it.category == 6 }
        assertTrue(persona.id.startsWith(LOCAL_ACCOUNT_PREFIX))
        assertEquals("Nicola", persona.name)
        assertTrue(persona.pending)
        assertEquals(0L, persona.balanceCents)
        assertEquals("EUR", persona.currency)
        assertEquals(OutboxOp.CREATE_ACCOUNT, db.outboxDao().byEntity(persona.id)!!.op)

        // Due transazioni del gruppo, in coda
        val txs = db.transactionDao().inGroup(groupId)
        assertEquals(2, txs.size)
        val spesa = txs.single { it.type == 3 }
        val trasf = txs.single { it.type == 4 }
        assertEquals("5", spesa.categoryId)
        assertEquals("2", spesa.sourceAccountId)
        assertNull(spesa.destinationAccountId)
        assertEquals(550L, spesa.sourceAmount)
        assertEquals("31,9", spesa.tagIds)
        assertEquals(plan.txs.first().comment, spesa.comment)
        assertEquals(1000L, spesa.time)
        assertEquals(60, spesa.utcOffset)
        assertEquals(SyncStatus.PENDING, spesa.syncStatus)
        assertEquals("40", trasf.categoryId)
        assertEquals("2", trasf.sourceAccountId)
        assertEquals(persona.id, trasf.destinationAccountId)
        assertEquals(500L, trasf.sourceAmount)
        assertEquals(500L, trasf.destinationAmount)
        for (t in txs) assertEquals(OutboxOp.CREATE_TRANSACTION, db.outboxDao().byEntity(t.localId)!!.op)

        // Il tag della persona nel gruppo "Con chi", creato perché mancava
        val tagNicola = db.tagDao().byId(trasf.tagIds.split(",").single { it.startsWith(LOCAL_TAG_PREFIX) })!!
        assertEquals("Nicola", tagNicola.name)
        assertEquals("8", tagNicola.groupId)
        assertEquals(listOf("9", tagNicola.id).sorted().joinToString(","), trasf.tagIds)
        assertEquals(OutboxOp.CREATE_TAG, db.outboxDao().byEntity(tagNicola.id)!!.op)

        // Righe dello scontrino, foto in attesa sulla spesa principale, bozza cancellata
        val righe = db.receiptDao().lines(groupId)
        assertEquals(listOf("Panino", "Acqua", "Spritz"), righe.map { it.text })
        assertEquals(listOf(450L, 100L, 500L), righe.map { it.amountCents })
        assertEquals(LineRole.OF_PERSON.name, righe[2].role)
        assertTrue(righe[2].people.contains("Nicola"))
        val foto = db.receiptDao().picture(groupId)!!
        assertEquals("drafts/D1.jpg", foto.path)
        assertEquals(spesa.localId, foto.targetLocalId)
        assertNull(foto.pictureId)
        assertEquals(PictureStatus.PENDING, foto.status)
        assertEquals(OutboxOp.UPLOAD_PICTURE, db.outboxDao().byEntity(groupId)!!.op)
        assertNull(db.draftDao().byId("D1"))
    }

    @Test
    fun saveReceiptPersonaEsistente() = runBlocking {
        db.seedReceipt()
        db.accountDao().insertLocal(AccountEntity("70", "0", "Nicola", 6, "EUR", 0, false, false, false, 9))
        db.tagDao().insertLocal(TagEntity("88", "nicola", "8", false, 1))
        val draft = receiptDraft(photo = null, nicola = PersonRef("70", "Nicola"))

        val groupId = LocalWriter(db = { db }, clock = { 777 }).saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!

        val trasf = db.transactionDao().inGroup(groupId).single { it.type == 4 }
        assertEquals("70", trasf.destinationAccountId)
        assertEquals("88,9", trasf.tagIds)
        assertEquals(1, db.accountDao().observeAll().first().count { it.category == 6 })
        assertNull(db.receiptDao().picture(groupId))
        assertNull(db.outboxDao().byEntity(groupId))
    }

    @Test
    fun personaNuovaGiaCreataSiRiusa() = runBlocking {
        var seq = 0
        val w = LocalWriter(db = { db }, newId = { "id${++seq}" }, clock = { 777 })
        db.seedReceipt()
        val primo = receiptDraft(photo = null)
        val g1 = w.saveReceipt(planReceipt(primo, "2"), primo, 1000, 60)!!
        // Secondo scontrino con lo stesso "Nicola (nuovo)", scritto in un altro modo
        val secondo = receiptDraft(photo = null, nicola = PersonRef(null, " nicola ")).copy(id = "D2")
        val g2 = w.saveReceipt(planReceipt(secondo, "2"), secondo, 2000, 60)!!

        val persone = db.accountDao().observeAll().first().filter { it.category == 6 }
        assertEquals(1, persone.size)
        val dest = listOf(g1, g2).map { g -> db.transactionDao().inGroup(g).single { it.type == 4 }.destinationAccountId }
        assertEquals(listOf(persone.single().id, persone.single().id), dest)
    }

    @Test
    fun personaNuovaConLoStessoNomeDiUnaSincronizzata() = runBlocking {
        db.seedReceipt()
        db.accountDao().insertLocal(AccountEntity("70", "0", "Nìcola", 6, "EUR", 0, false, false, false, 9))
        val draft = receiptDraft(photo = null)

        val groupId = LocalWriter(db = { db }, clock = { 777 }).saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!

        assertEquals("70", db.transactionDao().inGroup(groupId).single { it.type == 4 }.destinationAccountId)
        assertEquals(1, db.accountDao().observeAll().first().count { it.category == 6 })
    }

    @Test
    fun undoReceiptCancellaLaFoto() = runBlocking {
        val cancellate = mutableListOf<String>()
        val w = LocalWriter(db = { db }, clock = { 777 }, deletePhoto = { cancellate += it })
        db.seedReceipt()
        val draft = receiptDraft()
        val groupId = w.saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!
        assertTrue(cancellate.isEmpty())

        assertTrue(w.undoReceipt(groupId))

        assertEquals(listOf("drafts/D1.jpg"), cancellate)
    }

    @Test
    fun saveReceiptNegozioNuovo() = runBlocking {
        db.seedReceipt()
        val draft = receiptDraft(photo = null).copy(place = " Bar Nuovo ", placeTagId = null)

        val groupId = LocalWriter(db = { db }, clock = { 777 }).saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!

        val txs = db.transactionDao().inGroup(groupId)
        val spesa = txs.single { it.type == 3 }
        val negozio = db.tagDao().byId(spesa.tagIds.split(",").single { it.startsWith(LOCAL_TAG_PREFIX) })!!
        assertEquals("Bar Nuovo", negozio.name)
        assertEquals("5", negozio.groupId)
        assertTrue(negozio.pending)
        // Il negozio va solo sulla spesa
        assertTrue(negozio.id !in txs.single { it.type == 4 }.tagIds.split(","))
        // La create_tag è in coda prima delle transazioni
        val tagRow = db.outboxDao().byEntity(negozio.id)!!
        assertEquals(OutboxOp.CREATE_TAG, tagRow.op)
        assertTrue(txs.all { tagRow.id < db.outboxDao().byEntity(it.localId)!!.id })
    }

    @Test
    fun undoReceiptTogliePureRigheFotoPersoneETag() = runBlocking {
        var seq = 0
        val w = LocalWriter(db = { db }, newId = { "id${++seq}" }, clock = { 777 })
        db.seedReceipt()
        val draft = receiptDraft().copy(place = "Bar Nuovo", placeTagId = null)
        val groupId = w.saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!
        val txs = db.transactionDao().inGroup(groupId)
        val persona = txs.single { it.type == 4 }.destinationAccountId!!
        val tagLocali = txs.flatMap { it.tagIds.split(",") }.filter { it.startsWith(LOCAL_TAG_PREFIX) }.distinct()
        assertEquals(2, tagLocali.size)
        assertTrue(db.receiptDao().picture(groupId) != null)

        assertTrue(w.undoReceipt(groupId))

        assertTrue(db.transactionDao().inGroup(groupId).isEmpty())
        for (t in txs) assertNull(db.outboxDao().byEntity(t.localId))
        assertTrue(db.receiptDao().lines(groupId).isEmpty())
        assertNull(db.receiptDao().picture(groupId))
        assertNull(db.outboxDao().byEntity(groupId))
        assertNull(db.accountDao().byId(persona))
        assertNull(db.outboxDao().byEntity(persona))
        for (tag in tagLocali) {
            assertNull(db.tagDao().byId(tag))
            assertNull(db.outboxDao().byEntity(tag))
        }
        assertFalse(w.undoReceipt(groupId))
    }

    @Test
    fun scartaToglieLaPersonaNuovaSenzaUso() = runBlocking {
        db.seedReceipt()
        val draft = receiptDraft(photo = null)
        val w = LocalWriter(db = { db }, clock = { 777 })
        val groupId = w.saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!
        val trasf = db.transactionDao().inGroup(groupId).single { it.type == 4 }
        val persona = trasf.destinationAccountId!!

        assertTrue(w.discard(trasf.localId))

        // Il conto si crea solo se lo scontrino lo usa ancora
        assertNull(db.accountDao().byId(persona))
        assertNull(db.outboxDao().byEntity(persona))
    }

    @Test
    fun saveReceiptNonScriveNullaSeFallisce() = runBlocking {
        db.seedReceipt(transferCategory = false)
        val draft = receiptDraft()
        db.draftDao().upsert(DraftEntity(draft.id, "{}", 1))

        val w = LocalWriter(db = { db }, clock = { 777 })
        val esito = runCatching { w.saveReceipt(planReceipt(draft, "2"), draft, 1000, 60) }

        // Senza categoria di trasferimento lo scontrino non si salva, nemmeno a metà
        assertTrue(esito.isFailure)
        assertEquals(0, db.transactionDao().count())
        assertTrue(db.accountDao().observeAll().first().none { it.pending })
        assertEquals(0, db.outboxDao().countActive())
        assertNotNull(db.draftDao().byId("D1"))
    }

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
    fun salvaImportoNascostoEArrivo() = runBlocking {
        writer.save(spesa.copy(type = 4, hideAmount = true, destinationAmountCents = 1400))
        val riga = db.transactionDao().observeRecent(10).first().single()
        assertTrue(riga.hideAmount)
        assertEquals(1250L, riga.sourceAmount)
        assertEquals(1400L, riga.destinationAmount)
    }

    @Test
    fun uscitaIgnoraLArrivo() = runBlocking {
        writer.save(spesa.copy(destinationAmountCents = 1400))
        assertNull(db.transactionDao().observeRecent(10).first().single().destinationAmount)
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
        assertEquals(EditResult.CLOSED, chiuso.modify("L1", modifica))
        assertEquals(EditResult.CLOSED, chiuso.delete("L1"))
        assertFalse(chiuso.revertChange("L1"))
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

    // --- Modifiche e cancellazioni (fase 2b.2) ---

    private val modifica = TransactionEdit(
        type = 3, categoryId = "6", sourceAccountId = "2", destinationAccountId = null,
        sourceAmount = 900, destinationAmount = null, time = 2000, utcOffset = 60,
        tagIds = listOf("d", "c"), comment = "pane", hideAmount = false,
    )

    /** Una transazione già sul server, con foto e posizione. */
    private suspend fun sulServer(type: Int = 3, stato: String = SyncStatus.SYNCED, editable: Boolean = true) =
        db.transactionDao().insertLocal(
            TransactionEntity(
                "S1", "77", type, "5", 1000, 60, "2", null, 100, null, false, "a", "x",
                stato, "h", 0, pictures = "[{\"pictureId\":\"p\"}]", geoLatitude = 45.0, geoLongitude = 9.0,
                editable = editable,
            ),
        )

    private suspend fun righeDi(id: String) = db.outboxDao().active().filter { it.entityId == id }

    @Test
    fun modificaSyncedCreaUnaRigaModify() = runBlocking {
        sulServer()
        assertEquals(EditResult.OK, writer.modify("S1", modifica))
        val r = riga("S1")
        assertEquals(OutboxOp.MODIFY_TRANSACTION, r.op)
        assertEquals(OutboxStatus.PENDING, r.status)
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(LocalChange.MODIFY, tx.localChange)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        assertEquals(900L, tx.sourceAmount)
        assertEquals("6", tx.categoryId)
        assertEquals(2000L, tx.time)
        assertEquals("c,d", tx.tagIds)
        assertEquals("pane", tx.comment)
        assertEquals(777L, tx.localUpdatedAt)
        // Foto, posizione, editable e impronta del server restano
        assertEquals("[{\"pictureId\":\"p\"}]", tx.pictures)
        assertEquals(45.0, tx.geoLatitude!!, 0.0)
        assertEquals(9.0, tx.geoLongitude!!, 0.0)
        assertTrue(tx.editable)
        assertEquals("h", tx.baseHash)
    }

    @Test
    fun dueModificheUnaSolaRiga() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        assertEquals(EditResult.OK, writer.modify("S1", modifica.copy(sourceAmount = 950)))
        val righe = righeDi("S1")
        assertEquals(1, righe.size)
        assertEquals(OutboxOp.MODIFY_TRANSACTION, righe.single().op)
        assertEquals(OutboxStatus.PENDING, righe.single().status)
        assertEquals(950L, db.transactionDao().byLocalId("S1")!!.sourceAmount)
    }

    @Test
    fun modificaPoiEliminaFaUnaRigaDelete() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        assertEquals(EditResult.OK, writer.delete("S1"))
        val righe = righeDi("S1")
        assertEquals(1, righe.size)
        assertEquals(OutboxOp.DELETE_TRANSACTION, righe.single().op)
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(LocalChange.DELETE, tx.localChange)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
    }

    @Test
    fun modificaEdEliminazioneTengonoLaVersioneDelServer() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        writer.modify("S1", modifica.copy(sourceAmount = 950))
        val dopoLeModifiche = db.transactionDao().byLocalId("S1")!!.serverVersion()!!
        assertEquals(100L, dopoLeModifiche.sourceAmount)
        assertEquals("2", dopoLeModifiche.sourceAccountId)
        writer.delete("S1")
        assertEquals(100L, db.transactionDao().byLocalId("S1")!!.serverVersion()!!.sourceAmount)
    }

    @Test
    fun eliminaSyncedCreaUnaRigaDelete() = runBlocking {
        sulServer()
        assertEquals(EditResult.OK, writer.delete("S1"))
        assertEquals(OutboxOp.DELETE_TRANSACTION, riga("S1").op)
        assertEquals(LocalChange.DELETE, db.transactionDao().byLocalId("S1")!!.localChange)
    }

    @Test
    fun modificaDiUnaCreateInCodaNonAggiungeRighe() = runBlocking {
        writer.save(spesa)
        assertEquals(EditResult.OK, writer.modify("L1", modifica))
        val righe = righeDi("L1")
        assertEquals(1, righe.size)
        assertEquals(OutboxOp.CREATE_TRANSACTION, righe.single().op)
        val tx = db.transactionDao().byLocalId("L1")!!
        assertNull(tx.remoteId)
        assertNull(tx.localChange)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        assertEquals(900L, tx.sourceAmount)
        assertEquals("pane", tx.comment)
    }

    @Test
    fun modificaDiUnaFailedLaRimetteInCoda() = runBlocking {
        writer.save(spesa)
        impostaStato("L1", OutboxStatus.FAILED)
        assertEquals(EditResult.OK, writer.modify("L1", modifica))
        assertEquals(OutboxStatus.PENDING, riga("L1").status)
        assertEquals(OutboxOp.CREATE_TRANSACTION, riga("L1").op)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("L1")!!.syncStatus)
    }

    @Test
    fun modificaDiUnaModifyFailedAzzeraIContatori() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        db.outboxDao().update(riga("S1").copy(status = OutboxStatus.FAILED, transientFailures = 2))
        db.transactionDao().save(db.transactionDao().byLocalId("S1")!!.copy(syncStatus = SyncStatus.FAILED))
        assertEquals(EditResult.OK, writer.modify("S1", modifica.copy(sourceAmount = 950)))
        val r = riga("S1")
        assertEquals(OutboxStatus.PENDING, r.status)
        assertEquals(0, r.transientFailures)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("S1")!!.syncStatus)
    }

    @Test
    fun modificaConNegozioNuovo() = runBlocking {
        sulServer()
        val w = sequenza("T1")
        assertEquals(EditResult.OK, w.modify("S1", modifica.copy(newPlace = NewPlace(" Forno ", "5"))))
        assertEquals("Forno", db.tagDao().byId("local:T1")!!.name)
        assertEquals(OutboxOp.CREATE_TAG, riga("local:T1").op)
        assertTrue(riga("local:T1").id < riga("S1").id)
        assertEquals("c,d,local:T1", db.transactionDao().byLocalId("S1")!!.tagIds)
    }

    @Test
    fun modificaBloccataConEsitoSconosciuto() = runBlocking {
        writer.save(spesa)
        impostaStato("L1", OutboxStatus.PENDING, ambiguousSince = 5)
        val prima = db.transactionDao().byLocalId("L1")
        val codaPrima = riga("L1")
        assertEquals(EditResult.OUTCOME_UNKNOWN, writer.modify("L1", modifica))
        assertEquals(prima, db.transactionDao().byLocalId("L1"))
        assertEquals(codaPrima, riga("L1"))
        impostaStato("L1", OutboxStatus.NEEDS_REVIEW)
        assertEquals(EditResult.OUTCOME_UNKNOWN, writer.modify("L1", modifica))
    }

    @Test
    fun modificaBloccataInInvio() = runBlocking {
        writer.save(spesa)
        impostaStato("L1", OutboxStatus.PROCESSING)
        assertEquals(EditResult.SENDING, writer.modify("L1", modifica))
        assertEquals(EditResult.SENDING, writer.delete("L1"))
        assertEquals(1250L, db.transactionDao().byLocalId("L1")!!.sourceAmount)
    }

    @Test
    fun correzioneDiSaldoNonModificabile() = runBlocking {
        sulServer(type = 1)
        assertEquals(EditResult.NOT_EDITABLE, writer.modify("S1", modifica))
        assertNull(db.outboxDao().byEntity("S1"))
        // Si può però eliminare
        assertEquals(EditResult.OK, writer.delete("S1"))
    }

    @Test
    fun nonModificabileDalServer() = runBlocking {
        sulServer(editable = false)
        assertEquals(EditResult.NOT_EDITABLE, writer.modify("S1", modifica))
        assertEquals(EditResult.NOT_EDITABLE, writer.delete("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
    }

    @Test
    fun inConflittoNonSiTocca() = runBlocking {
        sulServer(stato = SyncStatus.CONFLICT)
        assertEquals(EditResult.IN_CONFLICT, writer.modify("S1", modifica))
        assertEquals(EditResult.IN_CONFLICT, writer.delete("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
    }

    @Test
    fun nonTrovata() = runBlocking {
        assertEquals(EditResult.NOT_FOUND, writer.modify("X", modifica))
        assertEquals(EditResult.NOT_FOUND, writer.delete("X"))
        assertFalse(writer.revertChange("X"))
    }

    @Test
    fun eliminaSenzaRemoteIdComeDiscard() = runBlocking {
        val w = sequenza("T1", "L1")
        w.save(spesa.copy(newPlace = NewPlace("Bar", "5")))
        assertEquals(EditResult.OK, w.delete("L1"))
        assertEquals(0, db.transactionDao().count())
        assertNull(db.outboxDao().byEntity("L1"))
        assertNull(db.tagDao().byId("local:T1"))
    }

    @Test
    fun annullaLaModificaTornaAlServer() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        assertTrue(writer.revertChange("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
        val tx = db.transactionDao().byLocalId("S1")!!
        assertNull(tx.baseHash)
        assertNull(tx.localChange)
        assertEquals(SyncStatus.SYNCED, tx.syncStatus)
        // Senza modifiche non c'è nulla da annullare
        assertFalse(writer.revertChange("S1"))
    }

    @Test
    fun annullaLEliminazioneNonInInvio() = runBlocking {
        sulServer()
        writer.delete("S1")
        db.outboxDao().update(riga("S1").copy(status = OutboxStatus.PROCESSING))
        assertFalse(writer.revertChange("S1"))
        db.outboxDao().update(riga("S1").copy(status = OutboxStatus.FAILED))
        assertTrue(writer.revertChange("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
        assertNull(db.transactionDao().byLocalId("S1")!!.localChange)
    }

    @Test
    fun riprovaUnaModificaFailed() = runBlocking {
        sulServer()
        writer.modify("S1", modifica)
        db.outboxDao().update(riga("S1").copy(status = OutboxStatus.FAILED, transientFailures = 2))
        db.transactionDao().save(db.transactionDao().byLocalId("S1")!!.copy(syncStatus = SyncStatus.FAILED))
        assertTrue(writer.retry("S1"))
        assertEquals(OutboxStatus.PENDING, riga("S1").status)
        assertEquals(OutboxOp.MODIFY_TRANSACTION, riga("S1").op)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId("S1")!!.syncStatus)
    }

    @Test
    fun eliminataNascostaDaMovimentiEDaiTotali() = runBlocking {
        sulServer()
        val dao = db.transactionDao()
        assertEquals(100L, dao.observeExpenseSum(0, 5000).first())
        writer.delete("S1")
        assertTrue(dao.observeVisible(10).first().isEmpty())
        assertEquals(0L, dao.observeExpenseSum(0, 5000).first())
        // Eliminazione rifiutata: torna in Movimenti con l'errore, ma non nei totali
        db.outboxDao().update(riga("S1").copy(status = OutboxStatus.FAILED))
        assertEquals(listOf("S1"), dao.observeVisible(10).first().map { it.localId })
        assertEquals(0L, dao.observeExpenseSum(0, 5000).first())
    }

    // --- Risoluzione di un conflitto ---

    private val deiServer = TransactionDto(
        id = "77", type = TxType.EXPENSE, categoryId = "5", time = 1000, utcOffset = 60,
        sourceAccountId = "2", sourceAmount = 2000, comment = "dal server", editable = true,
    )

    /** Una modifica o cancellazione locale messa in conflitto; [server] null = cancellata sul server. */
    private suspend fun inConflitto(op: String, server: TransactionDto?) {
        sulServer()
        val w = db.transactionDao()
        w.save(
            w.byLocalId("S1")!!.copy(
                localChange = if (op == OutboxOp.DELETE_TRANSACTION) LocalChange.DELETE else LocalChange.MODIFY,
                sourceAmount = 900, syncStatus = SyncStatus.CONFLICT,
                serverSnapshot = server?.toSnapshot(), serverDeleted = server == null,
            ),
        )
        db.outboxDao().insert(
            OutboxEntity(
                op = op, entityId = "S1", status = OutboxStatus.CONFLICT, attempts = 3, transientFailures = 2,
                createdAt = 1, updatedAt = 1,
            ),
        )
    }

    @Test
    fun tieniIlTelefonoRimetteInCoda() = runBlocking {
        inConflitto(OutboxOp.MODIFY_TRANSACTION, deiServer)
        assertTrue(writer.keepLocal("S1"))
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(deiServer.baseHash(), tx.baseHash)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        // La versione del server resta: serve al saldo mostrato
        assertEquals(2000L, tx.serverVersion()!!.sourceAmount)
        assertEquals(LocalChange.MODIFY, tx.localChange)
        assertEquals(900L, tx.sourceAmount)
        assertEquals(OutboxStatus.PENDING, riga("S1").status)
        assertEquals(OutboxOp.MODIFY_TRANSACTION, riga("S1").op)
        // Non è più in conflitto
        assertFalse(writer.keepLocal("S1"))
    }

    @Test
    fun tieniIlServerPrendeLaSuaVersione() = runBlocking {
        inConflitto(OutboxOp.MODIFY_TRANSACTION, deiServer)
        assertTrue(writer.keepServer("S1"))
        val tx = db.transactionDao().byLocalId("S1")!!
        assertEquals(2000L, tx.sourceAmount)
        assertEquals("dal server", tx.comment)
        assertEquals(SyncStatus.SYNCED, tx.syncStatus)
        assertEquals(deiServer.baseHash(), tx.baseHash)
        assertNull(tx.localChange)
        assertNull(tx.serverSnapshot)
        assertNull(db.outboxDao().byEntity("S1"))
    }

    @Test
    fun ripristinaDalTelefonoRicrea() = runBlocking {
        inConflitto(OutboxOp.MODIFY_TRANSACTION, null)
        assertTrue(writer.keepLocal("S1"))
        val tx = db.transactionDao().byLocalId("S1")!!
        assertNull(tx.remoteId)
        assertNull(tx.localChange)
        assertNull(tx.baseHash)
        assertEquals(false, tx.serverDeleted)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        val r = riga("S1")
        assertEquals(OutboxOp.CREATE_TRANSACTION, r.op)
        assertEquals(OutboxStatus.PENDING, r.status)
        assertEquals("L1", r.clientSessionId)
        assertNull(r.ambiguousSince)
        assertEquals(0, r.attempts)
        assertEquals(0, r.transientFailures)
    }

    @Test
    fun ripristinaUnaCancellazioneLocaleTogliLaRiga() = runBlocking {
        inConflitto(OutboxOp.DELETE_TRANSACTION, null)
        assertTrue(writer.keepLocal("S1"))
        assertNull(db.transactionDao().byLocalId("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
    }

    @Test
    fun cancellaAncheQui() = runBlocking {
        inConflitto(OutboxOp.MODIFY_TRANSACTION, null)
        assertTrue(writer.keepServer("S1"))
        assertNull(db.transactionDao().byLocalId("S1"))
        assertNull(db.outboxDao().byEntity("S1"))
    }

    @Test
    fun risolvereSenzaConflittoNonFaNulla() = runBlocking {
        sulServer()
        assertFalse(writer.keepLocal("S1"))
        assertFalse(writer.keepServer("S1"))
        assertFalse(writer.keepServer("X"))
        assertEquals(SyncStatus.SYNCED, db.transactionDao().byLocalId("S1")!!.syncStatus)
    }

    // --- Persone (fase 3b.2) ---

    private fun persone(vararg ids: String): LocalWriter {
        val coda = ArrayDeque(ids.toList())
        return LocalWriter(db = { db }, newId = { coda.removeFirst() }, clock = { 777 })
    }

    private suspend fun alberto(hidden: Boolean = false) =
        db.accountDao().insertLocal(AccountEntity("70", "0", "Alberto", 6, "EUR", 1000, false, false, hidden, 1, icon = "900", color = "FFFFFF"))

    @Test
    fun nomeGiaUsatoIgnoraMaiuscoleEAccenti() = runBlocking {
        alberto(hidden = true)
        val w = persone("p1", "p2")

        assertEquals(PersonResult.NameTaken, w.createPerson(PersonData(" albertò ")))
        assertEquals(PersonResult.Saved(LOCAL_ACCOUNT_PREFIX + "p1"), w.createPerson(PersonData("Alberto B.")))
        // Anche una persona ancora in coda occupa il nome
        assertEquals(PersonResult.NameTaken, w.createPerson(PersonData("ALBERTO b.")))
        assertTrue(w.isNameTaken("Albertò"))
        assertFalse(w.isNameTaken("alberto", exceptId = "70"))
        assertEquals(2, db.accountDao().inCategory(6).size)
    }

    @Test
    fun personaNuovaConIconaColoreEInCoda() = runBlocking {
        val esito = persone("p1").createPerson(PersonData("  Ugo  ", icon = "901", color = "3366FF"))

        val id = (esito as PersonResult.Saved).id
        val ugo = db.accountDao().byId(id)!!
        assertEquals("Ugo", ugo.name)
        assertEquals(6, ugo.category)
        assertEquals("EUR", ugo.currency)
        assertTrue(ugo.pending)
        assertEquals("901", ugo.icon)
        assertEquals(0, ugo.iconType)
        assertEquals("3366FF", ugo.color)
        assertEquals(0L, ugo.balanceCents)
        assertEquals(OutboxOp.CREATE_ACCOUNT, db.outboxDao().byEntity(id)!!.op)
    }

    @Test
    fun personaNuovaConIDefault() = runBlocking {
        val id = (persone("p1").createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        val ugo = db.accountDao().byId(id)!!
        assertEquals("900", ugo.icon)
        assertEquals("FFFFFF", ugo.color)
        assertEquals(PersonResult.Failed, persone("p2").createPerson(PersonData("   ")))
    }

    @Test
    fun saldoInizialeConSegnoDelServer() = runBlocking {
        val id = (persone("p1").createPerson(PersonData("Ugo"), initialShownCents = -2000) as PersonResult.Saved).id

        // Mostrato −20,00 € (ti deve): sul server il conto Credito vale +20,00 €
        assertEquals(2000L, db.accountDao().byId(id)!!.balanceCents)
        assertEquals(2000L, observeAccountsWithPending(db).first().single { it.id == id }.balanceCents)
    }

    @Test
    fun idLocaleDiUnaPersonaGiaSulServerSiSegue() = runBlocking {
        db.seedReceipt()
        // Come dopo l'invio: la persona ha l'id del server e quello locale porta lì
        alberto()
        db.metadataDao().put(MetaKeys.accountLink(LOCAL_ACCOUNT_PREFIX + "p1"), "70")
        val w = persone("t1", "tag1")

        assertFalse(w.isNameTaken("Alberto", exceptId = LOCAL_ACCOUNT_PREFIX + "p1"))
        assertEquals(PersonResult.Saved("70"), w.updatePerson(LOCAL_ACCOUNT_PREFIX + "p1", PersonData("Alberto R.")))
        assertEquals("Alberto R.", db.accountDao().byId("70")!!.name)
        val localId = w.savePersonMove(LOCAL_ACCOUNT_PREFIX + "p1", PersonMove.CREDITO, "2", 500, 1000, 60, "")!!
        assertEquals("70", db.transactionDao().byLocalId(localId)!!.sourceAccountId)
    }

    @Test
    fun modificaConIdLocaleDiUnaPersonaGiaSulServer() = runBlocking {
        sulServer()
        alberto()
        db.metadataDao().put(MetaKeys.accountLink(LOCAL_ACCOUNT_PREFIX + "p1"), "70")

        val edit = modifica.copy(type = 4, destinationAccountId = LOCAL_ACCOUNT_PREFIX + "p1", destinationAmount = 900)
        assertEquals(EditResult.OK, writer.modify("S1", edit))

        // L'id locale rimasto in mano alla schermata diventa quello del server
        assertEquals("70", db.transactionDao().byLocalId("S1")!!.destinationAccountId)
    }

    @Test
    fun scontrinoConIdLocaleDiUnaPersonaGiaSulServer() = runBlocking {
        db.seedReceipt()
        db.accountDao().insertLocal(AccountEntity("70", "0", "Nicola", 6, "EUR", 0, false, false, false, 1, icon = "900", color = "FFFFFF"))
        db.metadataDao().put(MetaKeys.accountLink(LOCAL_ACCOUNT_PREFIX + "p1"), "70")
        val draft = receiptDraft(photo = null, nicola = PersonRef(LOCAL_ACCOUNT_PREFIX + "p1", "Nicola"))

        val groupId = LocalWriter(db = { db }, clock = { 777 }).saveReceipt(planReceipt(draft, "2"), draft, 1000, 60)!!

        val ids = db.transactionDao().inGroup(groupId).flatMap { listOfNotNull(it.sourceAccountId, it.destinationAccountId) }
        assertTrue(ids.toString(), ids.none { it.startsWith(LOCAL_ACCOUNT_PREFIX) })
        assertTrue(ids.toString(), "70" in ids)
    }

    @Test
    fun debitoEUnTrasferimentoVersoLaPersona() = runBlocking {
        db.seedReceipt()
        alberto()

        val localId = persone("t1", "tag1").savePersonMove("70", PersonMove.DEBITO, "2", 350, 1000, 60, " gelato ")!!

        val tx = db.transactionDao().byLocalId(localId)!!
        assertEquals(TxType.TRANSFER.code, tx.type)
        assertEquals("40", tx.categoryId)
        assertEquals("2", tx.sourceAccountId)
        assertEquals("70", tx.destinationAccountId)
        assertEquals(350L, tx.sourceAmount)
        assertEquals(350L, tx.destinationAmount)
        assertEquals("gelato", tx.comment)
        assertEquals(1000L, tx.time)
        assertEquals(60, tx.utcOffset)
        assertEquals(SyncStatus.PENDING, tx.syncStatus)
        // Il tag della persona nel gruppo "Con chi", creato perché mancava
        val tag = db.tagDao().byId(tx.tagIds)!!
        assertEquals("Alberto", tag.name)
        assertEquals("8", tag.groupId)
        assertEquals(OutboxOp.CREATE_TRANSACTION, db.outboxDao().byEntity(localId)!!.op)
        assertEquals(OutboxOp.CREATE_TAG, db.outboxDao().byEntity(tag.id)!!.op)
    }

    @Test
    fun creditoDallaPersona() = runBlocking {
        db.seedReceipt()
        alberto()
        db.tagDao().insertLocal(TagEntity("88", "alberto", "8", false, 1))

        val localId = persone("t1").savePersonMove("70", PersonMove.CREDITO, "2", 500, 1000, 60, "")!!

        val tx = db.transactionDao().byLocalId(localId)!!
        assertEquals(TxType.TRANSFER.code, tx.type)
        assertEquals("70", tx.sourceAccountId)
        assertEquals("2", tx.destinationAccountId)
        assertEquals(500L, tx.sourceAmount)
        assertEquals("", tx.comment)
        assertEquals("88", tx.tagIds)
        // Il saldo mostrato sale: la persona deve 5,00 € in meno
        assertEquals(500L, observeAccountsWithPending(db).first().single { it.id == "70" }.balanceCents)
        assertTrue(writer.undo(localId))
        assertNull(db.transactionDao().byLocalId(localId))
    }

    @Test
    fun movimentoSenzaPersonaOCategoriaNonSiSalva() = runBlocking {
        db.seedReceipt(transferCategory = false)
        alberto()
        assertNull(persone("t1").savePersonMove("70", PersonMove.DEBITO, "2", 350, 1000, 60, ""))
        db.seedReceipt()
        assertNull(persone("t2").savePersonMove("99", PersonMove.DEBITO, "2", 350, 1000, 60, ""))
        assertEquals(0, db.transactionDao().count())
    }

    @Test
    fun annullaUnMovimentoNonCancellaLaPersonaNuova() = runBlocking {
        db.seedReceipt()
        val w = persone("p1", "t1", "tag1")
        val id = (w.createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        val localId = w.savePersonMove(id, PersonMove.DEBITO, "2", 350, 1000, 60, "")!!

        assertTrue(w.undo(localId))

        // La persona l'ha creata l'utente: resta, con la sua creazione in coda
        assertNotNull(db.accountDao().byId(id))
        assertEquals(OutboxOp.CREATE_ACCOUNT, db.outboxDao().byEntity(id)!!.op)
    }

    @Test
    fun annullaUnoScontrinoNonCancellaLaPersonaCreataAMano() = runBlocking {
        db.seedReceipt()
        var seq = 0
        val w = LocalWriter(db = { db }, newId = { "id${++seq}" }, clock = { 777 })
        // Senza rete: Ugo, creato a mano, ti deve 20 €; la bozza lo nomina come persona nuova, poi per id
        val ugo = (w.createPerson(PersonData("Ugo"), initialShownCents = -2000) as PersonResult.Saved).id
        val perNome = receiptDraft(photo = null, nicola = PersonRef(null, " ugo "))
        val perId = receiptDraft(photo = null, nicola = PersonRef(ugo, "Ugo")).copy(id = "D2")
        val g1 = w.saveReceipt(planReceipt(perNome, "2"), perNome, 1000, 60)!!
        val g2 = w.saveReceipt(planReceipt(perId, "2"), perId, 2000, 60)!!
        for (g in listOf(g1, g2)) assertEquals(ugo, db.transactionDao().inGroup(g).single { it.type == 4 }.destinationAccountId)

        assertTrue(w.undoReceipt(g1))
        assertTrue(w.undoReceipt(g2))

        // Ugo resta, con il suo saldo iniziale e la sua creazione in coda
        val dopo = db.accountDao().byId(ugo)!!
        assertEquals("Ugo", dopo.name)
        assertEquals(2000L, dopo.balanceCents)
        assertEquals(OutboxOp.CREATE_ACCOUNT, db.outboxDao().byEntity(ugo)!!.op)
        assertEquals(1, db.accountDao().inCategory(6).size)
    }

    @Test
    fun modificaDiPersonaInCodaNonAccoda() = runBlocking {
        val w = persone("p1")
        val id = (w.createPerson(PersonData("Ugo"), initialShownCents = 500) as PersonResult.Saved).id

        assertEquals(PersonResult.Saved(id), w.updatePerson(id, PersonData("Ugo B.", icon = "901", color = "3366FF")))

        val ugo = db.accountDao().byId(id)!!
        assertEquals("Ugo B.", ugo.name)
        assertEquals("901", ugo.icon)
        assertEquals("3366FF", ugo.color)
        assertEquals(-500L, ugo.balanceCents)
        assertTrue(ugo.pending)
        // La creazione in coda porta i valori nuovi: nessuna update_account
        assertEquals(listOf(OutboxOp.CREATE_ACCOUNT), db.outboxDao().active().map { it.op })
    }

    @Test
    fun modificaDiPersonaSulServerUnaSolaRiga() = runBlocking {
        alberto()

        assertEquals(PersonResult.Saved("70"), writer.updatePerson("70", PersonData("Alberto R.", color = "3366FF")))
        assertEquals(PersonResult.Saved("70"), writer.updatePerson("70", PersonData("Alberto Rossi", color = "3366FF")))

        assertEquals("Alberto Rossi", db.accountDao().byId("70")!!.name)
        assertEquals(1000L, db.accountDao().byId("70")!!.balanceCents)
        val righe = db.outboxDao().active()
        assertEquals(1, righe.size)
        assertEquals(OutboxOp.UPDATE_ACCOUNT, righe.single().op)
        assertEquals("70", righe.single().entityId)
    }

    @Test
    fun modificaConUnNomeGiaUsato() = runBlocking {
        alberto()
        val id = (persone("p1").createPerson(PersonData("Ugo")) as PersonResult.Saved).id

        assertEquals(PersonResult.NameTaken, writer.updatePerson(id, PersonData("alberto")))
        // Il proprio nome, scritto in un altro modo, va bene
        assertEquals(PersonResult.Saved("70"), writer.updatePerson("70", PersonData("ALBERTO")))
        assertEquals(PersonResult.Failed, writer.updatePerson("99", PersonData("Zeno")))
        assertEquals("Ugo", db.accountDao().byId(id)!!.name)
    }

    @Test
    fun modificaDiUnaPersonaInErroreLaRimetteInCoda() = runBlocking {
        alberto()
        writer.updatePerson("70", PersonData("Alberto R."))
        val riga = db.outboxDao().byEntity("70")!!
        db.outboxDao().update(riga.copy(status = OutboxStatus.FAILED, transientFailures = 3, lastError = "no"))

        writer.updatePerson("70", PersonData("Alberto Rossi"))

        val dopo = db.outboxDao().byEntity("70")!!
        assertEquals(riga.id, dopo.id)
        assertEquals(OutboxStatus.PENDING, dopo.status)
        assertEquals(0, dopo.transientFailures)
    }

    @Test
    fun iconaPersonalizzataInCoda() = runBlocking {
        val salvate = mutableMapOf<String, ByteArray>()
        val cancellate = mutableListOf<String>()
        var seq = 0
        val w = LocalWriter(
            db = { db }, newId = { "id${++seq}" }, clock = { 777 },
            saveImage = { p, b -> salvate[p] = b }, deletePhoto = { cancellate += it },
        )
        val prima = w.stagePendingIcon(byteArrayOf(1))
        assertEquals("icons/pending-id1.png", prima)
        assertTrue(salvate.getValue(prima).contentEquals(byteArrayOf(1)))

        val ugo = (w.createPerson(PersonData("Ugo"), pendingIconPath = prima) as PersonResult.Saved).id

        // La riga del conto indica l'immagine in attesa; la coda ha il percorso nel clientSessionId
        val conto = db.accountDao().byId(ugo)!!
        assertEquals("pending:$prima", conto.icon)
        assertEquals(1, conto.iconType)
        val icona = db.outboxDao().active().single { it.op == OutboxOp.UPLOAD_ICON }
        assertEquals(ugo, icona.entityId)
        assertEquals(prima, icona.clientSessionId)

        // Cambia solo il nome: l'icona in attesa resta
        w.updatePerson(ugo, PersonData("Ugo B.", icon = conto.icon, iconType = 1))
        assertEquals(prima, db.outboxDao().active().single { it.op == OutboxOp.UPLOAD_ICON }.clientSessionId)
        assertTrue(cancellate.isEmpty())

        // Un'altra immagine prende il posto della prima
        val seconda = w.stagePendingIcon(byteArrayOf(2))
        w.updatePerson(ugo, PersonData("Ugo B."), pendingIconPath = seconda)
        assertEquals(seconda, db.outboxDao().active().single { it.op == OutboxOp.UPLOAD_ICON }.clientSessionId)
        assertEquals("pending:$seconda", db.accountDao().byId(ugo)!!.icon)
        assertEquals(listOf(prima), cancellate)

        // Un'icona di ezBookkeeping la toglie dalla coda
        w.updatePerson(ugo, PersonData("Ugo B.", icon = "901"))
        assertEquals(listOf(OutboxOp.CREATE_ACCOUNT), db.outboxDao().active().map { it.op })
        assertEquals(listOf(prima, seconda), cancellate)
        assertEquals("901", db.accountDao().byId(ugo)!!.icon)

        // Un'icona in attesa ormai sparita (modulo aperto da prima) non si salva: resta quella che c'è
        w.updatePerson(ugo, PersonData("Ugo B.", icon = "pending:$seconda", iconType = 1))
        assertEquals("901", db.accountDao().byId(ugo)!!.icon)
        assertEquals(0, db.accountDao().byId(ugo)!!.iconType)
    }

    // --- Eliminare una persona (ritocchi Debiti) ---

    /** Un trasferimento da Contanti ad Alberto già sul server e scaricato (`synced`). */
    private suspend fun movimentoInviato(localId: String = "S9", remoteId: String = "r9", cents: Long = 300) =
        db.transactionDao().insertLocal(
            TransactionEntity(
                localId, remoteId, TxType.TRANSFER.code, "40", 1000, 60, "2", "70", cents, cents, false, "", "",
                SyncStatus.SYNCED, "h", 0,
            ),
        )

    /** La correzione del saldo iniziale di Alberto: non è un movimento. */
    private suspend fun saldoIniziale() =
        db.transactionDao().insertLocal(
            TransactionEntity("B1", "r1", TxType.MODIFY_BALANCE.code, "0", 500, 60, "70", null, 1000, null, false, "", "", SyncStatus.SYNCED, "h", 0),
        )

    /** Quello che l'eliminazione potrebbe cambiare: conti, transazioni e coda. */
    private suspend fun statoDb() = Triple(
        db.accountDao().all(),
        db.transactionDao().observeRecent(1000).first(),
        db.outboxDao().active(),
    )

    @Test
    fun eliminaPersonaSenzaMovimenti() = runBlocking {
        alberto()
        saldoIniziale()

        assertEquals(PersonDeleteResult.Deleted, writer.deletePerson("70", withHistory = false))

        val riga = db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT)!!
        assertEquals(OutboxStatus.PENDING, riga.status)
        assertNull(riga.clientSessionId)
        assertTrue(db.accountDao().byId("70")!!.hidden)
        assertEquals(PersonMovements(0, olderOnServer = false), writer.personMovements("70"))
        assertEquals(PersonDeleteResult.NotFound, writer.deletePerson("99", withHistory = true))
        assertNull(writer.personMovements("99"))
    }

    @Test
    fun personaConMovimentiChiedeStorico() = runBlocking {
        db.seedReceipt()
        alberto()
        saldoIniziale()
        movimentoInviato()
        val w = persone("t1", "tag1")
        w.savePersonMove("70", PersonMove.DEBITO, "2", 200, 1000, 60, "")!!
        val prima = statoDb()

        assertEquals(PersonDeleteResult.HasMovements(2), w.deletePerson("70", withHistory = false))

        assertEquals(prima, statoDb())
        assertEquals(PersonMovements(2, olderOnServer = false), w.personMovements("70"))
    }

    @Test
    fun eliminaConStorico() = runBlocking {
        db.seedReceipt()
        alberto()
        movimentoInviato()
        val w = persone("t1", "tag1")
        val maiInviato = w.savePersonMove("70", PersonMove.DEBITO, "2", 200, 1000, 60, "")!!
        assertEquals(4_800L, observeAccountsWithPending(db).first().single { it.id == "2" }.balanceCents)

        assertEquals(PersonDeleteResult.Deleted, w.deletePerson("70", withHistory = true))

        // Quello inviato aspetta il server, nascosto; quello mai inviato sparisce
        val inviato = db.transactionDao().byLocalId("S9")!!
        assertEquals(LocalChange.DELETE, inviato.localChange)
        assertEquals(OutboxOp.DELETE_TRANSACTION, db.outboxDao().byEntity("S9")!!.op)
        assertNull(db.transactionDao().byLocalId(maiInviato))
        assertNull(db.outboxDao().byEntity(maiInviato))
        // I 3 € dati ad Alberto tornano subito in Contanti, i 2 € mai inviati non escono più
        assertEquals(5_300L, observeAccountsWithPending(db).first().single { it.id == "2" }.balanceCents)
        assertEquals("purge", db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT)!!.clientSessionId)
        assertTrue(db.accountDao().byId("70")!!.hidden)
    }

    @Test
    fun eliminaPersonaLocale() = runBlocking {
        db.seedReceipt()
        val cancellate = mutableListOf<String>()
        var seq = 0
        val w = LocalWriter(
            db = { db }, newId = { "id${++seq}" }, clock = { 777 },
            saveImage = { _, _ -> }, deletePhoto = { cancellate += it },
        )
        val icona = w.stagePendingIcon(byteArrayOf(1))
        val ugo = (w.createPerson(PersonData("Ugo"), pendingIconPath = icona) as PersonResult.Saved).id
        assertTrue(ugo.startsWith(LOCAL_ACCOUNT_PREFIX))
        val movimento = w.savePersonMove(ugo, PersonMove.DEBITO, "2", 350, 1000, 60, "")!!

        assertEquals(PersonDeleteResult.Deleted, w.deletePerson(ugo, withHistory = true))

        // Nulla resta: persona, movimento, tag della persona, coda; l'immagine in attesa è cancellata
        assertNull(db.accountDao().byId(ugo))
        assertNull(db.transactionDao().byLocalId(movimento))
        assertTrue(db.outboxDao().active().toString(), db.outboxDao().active().isEmpty())
        assertTrue(db.tagDao().inGroup("8").isEmpty())
        assertEquals(listOf(icona), cancellate)
    }

    @Test
    fun movimentoInInvioDaBusy() = runBlocking {
        db.seedReceipt()
        alberto()
        val movimento = persone("t1", "tag1").savePersonMove("70", PersonMove.DEBITO, "2", 200, 1000, 60, "")!!
        db.outboxDao().update(db.outboxDao().byEntity(movimento)!!.copy(status = OutboxStatus.PROCESSING))
        val prima = statoDb()

        assertEquals(PersonDeleteResult.Busy, writer.deletePerson("70", withHistory = true))

        assertEquals(prima, statoDb())
        assertFalse(db.accountDao().byId("70")!!.hidden)
    }

    @Test
    fun rifiutoInUsoChiedeStorico() = runBlocking {
        alberto()
        db.outboxDao().insert(
            OutboxEntity(
                op = OutboxOp.DELETE_ACCOUNT, entityId = "70", status = OutboxStatus.FAILED,
                lastError = PERSON_IN_USE_MESSAGE, createdAt = 1, updatedAt = 1,
            ),
        )

        assertEquals(PersonDeleteResult.HasMovements(0), writer.deletePerson("70", withHistory = false))
        assertEquals(PersonMovements(0, olderOnServer = true), writer.personMovements("70"))

        // Con "Elimina storico" la stessa riga riparte, con la pulizia
        assertEquals(PersonDeleteResult.Deleted, writer.deletePerson("70", withHistory = true))
        val riga = db.outboxDao().active().single()
        assertEquals(OutboxOp.DELETE_ACCOUNT, riga.op)
        assertEquals("purge", riga.clientSessionId)
        assertNull(riga.lastError)
    }
    @Test
    fun personaLocaleForseGiaSulServerDaBusy() = runBlocking {
        db.seedReceipt()
        val w = persone("p1", "p2", "p3")
        val ugo = (w.createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        // L'invio della creazione ha avuto esito sconosciuto: Ugo potrebbe già essere sul server
        val creazione = db.outboxDao().byEntityOp(ugo, OutboxOp.CREATE_ACCOUNT)!!
        db.outboxDao().update(creazione.copy(status = OutboxStatus.PENDING, ambiguousSince = 5))
        val prima = statoDb()

        assertEquals(PersonDeleteResult.Busy, w.deletePerson(ugo, withHistory = true))

        assertEquals(prima, statoDb())
    }
}
