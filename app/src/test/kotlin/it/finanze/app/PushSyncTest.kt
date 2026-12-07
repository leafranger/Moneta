package it.finanze.app

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.FakeServer.Behaviour
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.domain.EzbIcons
import it.finanze.app.images.pendingIcon
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.LOCAL_ACCOUNT_PREFIX
import it.finanze.app.data.local.PictureStatus
import it.finanze.app.data.remote.picturesList
import it.finanze.app.draft.planReceipt
import it.finanze.app.sync.PictureUploads
import it.finanze.app.data.local.LOCAL_TAG_PREFIX
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.NewPlace
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.PersonData
import it.finanze.app.data.local.PersonDeleteResult
import it.finanze.app.data.local.PersonMovements
import it.finanze.app.data.local.PersonResult
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEdit
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.observeAccountsWithPending
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.flatten
import it.finanze.app.data.remote.toCreateDto
import it.finanze.app.data.remote.toEntity
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.PushSync
import it.finanze.app.sync.SyncState
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AccountCreateDto
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException
import java.net.SocketTimeoutException

// L'invio porta sul server ogni spesa una sola volta, e classifica gli esiti
@RunWith(AndroidJUnit4::class)
class PushSyncTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: FinanzeDatabase
    private var now = 1_796_047_500L
    private var hold = 0L
    private val server = FakeServer()

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
    }

    @After
    fun chiudi() = db.close()

    private fun writer() = LocalWriter(db = { db }, clock = { now })

    private fun sync(pictures: PictureUploads? = null) = PushSync(
        db, server, server,
        clock = { server.now = now; now },
        holdSeconds = { hold },
        pictures = pictures,
    )

    /** Archivio immagini e sessione finti. */
    private class FakePictures(var token: String?) : PictureUploads {
        val files = mutableMapOf("drafts/D1.jpg" to byteArrayOf(1, 2, 3))
        val rejected = mutableListOf<String>()
        override fun read(path: String) = files[path]
        override fun delete(path: String) {
            files.remove(path)
        }
        override fun sessionToken() = token
        override fun sessionRejected(token: String) {
            rejected += token
        }
        override fun write(path: String, bytes: ByteArray) {
            files[path] = bytes
        }
    }

    private suspend fun scontrino(photo: String? = "drafts/D1.jpg"): String {
        db.seedReceipt()
        val draft = receiptDraft(photo)
        return writer().saveReceipt(planReceipt(draft, "2"), draft, time = 1_796_040_000, utcOffsetMinutes = 60)!!
    }

    @Test
    fun personaPrimaDelleTransazioni() = runBlocking {
        val groupId = scontrino(photo = null)
        val inviate = mutableListOf<Pair<TransactionCreateDto, Int>>()
        server.onAdd = { req -> inviate += req to server.accounts.size; Behaviour.Ok }

        assertEquals(SyncState.Done(now), sync().push())

        val nicola = server.accounts.single()
        assertEquals("Nicola", nicola.name)
        assertEquals(6, nicola.category)
        val richiesta = server.accountRequests.single()
        assertEquals("0", richiesta.balance)
        assertTrue(richiesta.clientSessionId.startsWith(LOCAL_ACCOUNT_PREFIX))
        // Il trasferimento parte dopo il conto, con l'id del server
        val trasf = inviate.single { it.first.type == TxType.TRANSFER }
        assertEquals(1, trasf.second)
        assertEquals(nicola.id, trasf.first.destinationAccountId)
        assertEquals(2, server.transactions.size)
        // Sul telefono l'id locale sparisce ovunque
        assertEquals(false, db.accountDao().byId(nicola.id)!!.pending)
        assertTrue(db.accountDao().observeAll().first().none { it.id.startsWith(LOCAL_ACCOUNT_PREFIX) })
        val txs = db.transactionDao().inGroup(groupId)
        assertTrue(txs.all { it.syncStatus == SyncStatus.SYNCED })
        assertEquals(nicola.id, txs.single { it.type == 4 }.destinationAccountId)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun personaNonDuplicataAlRitento() = runBlocking {
        var tentativi = 0
        server.onAddAccount = { if (tentativi++ == 0) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val groupId = scontrino(photo = null)

        assertEquals(SyncState.Offline, sync().push())
        // Esito sconosciuto: le transazioni aspettano la persona
        assertEquals(0, server.transactions.size)
        assertTrue(db.transactionDao().inGroup(groupId).all { it.syncStatus == SyncStatus.PENDING })

        now += 30
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.accounts.size)
        assertEquals(2, server.accountRequests.size)
        assertEquals(1, server.accountRequests.map { it.clientSessionId }.distinct().size)
        assertEquals(2, server.transactions.size)
        assertEquals(server.accounts.single().id, server.transactions.single { it.type == TxType.TRANSFER }.destinationAccountId)
        assertTrue(db.transactionDao().inGroup(groupId).all { it.syncStatus == SyncStatus.SYNCED })
    }

    @Test
    fun personaRifiutataFermaLeSueTransazioni() = runBlocking {
        server.onAddAccount = { Behaviour.Throw(EzbException.Api(201001, "nome non valido", 400)) }
        val groupId = scontrino(photo = null)

        assertEquals(SyncState.Done(now), sync().push())

        val txs = db.transactionDao().inGroup(groupId)
        // La spesa senza persone parte; il trasferimento verso la persona rifiutata si ferma con il motivo
        assertEquals(SyncStatus.SYNCED, txs.single { it.type == 3 }.syncStatus)
        val trasf = txs.single { it.type == 4 }
        assertEquals(SyncStatus.FAILED, trasf.syncStatus)
        assertTrue(coda(trasf.localId).lastError!!.contains("Persona «Nicola» non accettata"))
        assertEquals(1, server.transactions.size)
    }

    @Test
    fun negozioNuovoDelloScontrinoPrimaDellaSpesa() = runBlocking {
        db.seedReceipt()
        val draft = receiptDraft(photo = null).copy(place = "Bar Nuovo", placeTagId = null)
        val groupId = writer().saveReceipt(planReceipt(draft, "2"), draft, time = 1_796_040_000, utcOffsetMinutes = 60)!!
        var tagGiaCreato = false
        server.onAdd = { req ->
            if (req.type == TxType.EXPENSE) tagGiaCreato = server.tags.any { it.name == "Bar Nuovo" }
            Behaviour.Ok
        }

        assertEquals(SyncState.Done(now), sync().push())

        assertTrue(tagGiaCreato)
        val remoto = server.tags.single { it.name == "Bar Nuovo" && it.groupId == "5" }.id
        assertTrue(remoto in server.transactions.single { it.type == TxType.EXPENSE }.tagIds)
        assertTrue(remoto in db.transactionDao().inGroup(groupId).single { it.type == 3 }.tagIds.split(","))
    }

    @Test
    fun fotoSmetteDopoTroppiTentativi() = runBlocking {
        val foto = FakePictures(token = "sess")
        server.onUpload = { Behaviour.Throw(EzbException.Network(SocketTimeoutException("timeout"))) }
        val groupId = scontrino()

        repeat(PushSync.MAX_PICTURE_ATTEMPTS - 1) {
            assertEquals(SyncState.Done(now), sync(foto).push())
            assertEquals(PictureStatus.PENDING, db.receiptDao().picture(groupId)!!.status)
        }
        assertEquals(SyncState.Done(now), sync(foto).push())

        val pic = db.receiptDao().picture(groupId)!!
        assertEquals(PictureStatus.FAILED, pic.status)
        assertEquals(PushSync.MAX_PICTURE_ATTEMPTS, pic.attempts)
        // Non tiene più viva la coda; la foto resta sul telefono
        assertNull(db.outboxDao().byEntity(groupId))
        assertEquals(0, db.outboxDao().countActive())
        assertTrue(foto.files.containsKey("drafts/D1.jpg"))
    }

    @Test
    fun fotoConTokenApiRifiutatoFermaIlGiro() = runBlocking {
        val foto = FakePictures(token = "sess")
        server.onGet = { Behaviour.Throw(EzbException.Unauthorized(202001, "token non valido")) }
        val groupId = scontrino()

        assertTrue(sync(foto).push() is SyncState.TokenInvalid)
        // La foto è caricata e ricorda il suo id: al giro dopo si collega senza ricaricarla
        val pic = db.receiptDao().picture(groupId)!!
        assertEquals(PictureStatus.PENDING, pic.status)
        assertNotNull(pic.pictureId)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity(groupId)!!.status)

        server.onGet = { Behaviour.Ok }
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(PictureStatus.LINKED, db.receiptDao().picture(groupId)!!.status)
        assertEquals(1, server.uploads.size)
    }

    @Test
    fun fotoNonBloccaLeTransazioni() = runBlocking {
        val foto = FakePictures(token = null)
        val groupId = scontrino()

        // Senza sessione: le transazioni partono, la foto aspetta
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertTrue(db.transactionDao().inGroup(groupId).all { it.syncStatus == SyncStatus.SYNCED })
        assertEquals(PictureStatus.PENDING, db.receiptDao().picture(groupId)!!.status)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity(groupId)!!.status)
        assertTrue(server.uploads.isEmpty())

        // Sessione rifiutata: nessun errore dell'invio, la foto resta in attesa
        foto.token = "sess"
        server.onUpload = { Behaviour.Throw(EzbException.Unauthorized(202001, "scaduta")) }
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(listOf("sess"), foto.rejected)
        val pic = db.receiptDao().picture(groupId)!!
        assertEquals(PictureStatus.PENDING, pic.status)
        assertNull(pic.pictureId)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity(groupId)!!.status)
        assertTrue(db.transactionDao().inGroup(groupId).all { it.syncStatus == SyncStatus.SYNCED })
        assertEquals(0, server.modifyCalls)
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
        assertTrue(foto.files.containsKey("drafts/D1.jpg"))
    }

    @Test
    fun fotoCollegataDopo() = runBlocking {
        val foto = FakePictures(token = "sess")
        val groupId = scontrino()

        assertEquals(SyncState.Done(now), sync(foto).push())

        val spesa = db.transactionDao().inGroup(groupId).single { it.type == 3 }
        val upload = server.uploads.single()
        assertEquals("sess", upload.token)
        assertEquals(groupId, upload.clientSessionId)
        assertEquals("image/jpeg", upload.mime)
        assertTrue(upload.bytes.contentEquals(byteArrayOf(1, 2, 3)))
        val pic = db.receiptDao().picture(groupId)!!
        assertEquals(PictureStatus.LINKED, pic.status)
        assertEquals(upload.pictureId, pic.pictureId)
        // Collegata alla spesa principale con una modifica
        val modifica = server.modifyRequests.single()
        assertEquals(spesa.remoteId, modifica.id)
        assertEquals(listOf(upload.pictureId), modifica.pictureIds)
        val sulServer = server.transactions.single { it.id == spesa.remoteId }
        assertEquals(listOf(upload.pictureId), sulServer.pictures.map { it.pictureId })
        // Sul telefono la riga ha la foto e resta allineata al server: niente conflitti al prossimo download
        assertEquals(listOf(upload.pictureId), spesa.picturesList().map { it.pictureId })
        assertEquals(SyncStatus.SYNCED, spesa.syncStatus)
        assertEquals(sulServer.baseHash(), spesa.baseHash)
        assertNull(db.outboxDao().byEntity(groupId))
        assertEquals(0, db.outboxDao().countActive())
        assertTrue(foto.files.isEmpty())
    }

    @Test
    fun fotoAspettaLaTransazione() = runBlocking {
        val foto = FakePictures(token = "sess")
        hold = 60
        val groupId = scontrino()

        // "Annulla" ancora aperto: la spesa non parte, la foto nemmeno
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertTrue(server.uploads.isEmpty())
        assertEquals(PictureStatus.PENDING, db.receiptDao().picture(groupId)!!.status)

        now += 120
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(PictureStatus.LINKED, db.receiptDao().picture(groupId)!!.status)
    }

    private val spesa = NewTransaction(
        type = 3, categoryId = "5", sourceAccountId = "2", destinationAccountId = null,
        amountCents = 1250, tagIds = emptyList(), comment = "caffè", time = 1_796_040_000, utcOffsetMinutes = 60,
    )

    private suspend fun coda(id: String) = db.outboxDao().byEntity(id)!!
    private suspend fun riga(id: String) = db.transactionDao().byLocalId(id)!!

    @Test
    fun speseOfflineArrivanoUnaVolta() = runBlocking {
        db.close()
        val file = tmp.newFile("push.db").also { it.delete() }.absolutePath
        fun apriFile() = Room.databaseBuilder(ApplicationProvider.getApplicationContext(), FinanzeDatabase::class.java, file).build()
        db = apriFile()
        val a = writer().save(spesa)!!
        val b = writer().save(spesa.copy(amountCents = 300))!!
        db.close()
        db = apriFile()

        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(2, server.transactions.size)
        assertEquals(2, server.addCalls)
        for (id in listOf(a, b)) {
            val r = riga(id)
            assertEquals(SyncStatus.SYNCED, r.syncStatus)
            assertNotNull(r.remoteId)
            assertNotNull(r.baseHash)
        }
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun negozioPrimaDellaSpesa() = runBlocking {
        var tagCallsAllInvio = -1
        var inviata: TransactionCreateDto? = null
        server.onAdd = { req -> tagCallsAllInvio = server.tagCalls; inviata = req; Behaviour.Ok }
        val id = writer().save(spesa.copy(tagIds = listOf("9"), newPlace = NewPlace("Bar Nuovo", "5")))!!

        sync().push()

        assertEquals(1, tagCallsAllInvio)
        val remoteTag = server.tags.single { it.name == "Bar Nuovo" }.id
        assertEquals(listOf(remoteTag, "9").sorted(), inviata!!.tagIds.sorted())
        assertEquals(listOf(remoteTag, "9").sorted().joinToString(","), riga(id).tagIds)
        assertEquals(false, db.tagDao().byId(remoteTag)!!.pending)
    }

    @Test
    fun tagCollegatoSenzaMaiuscole() = runBlocking {
        server.tags += TagDto(id = "31", name = "Coop", groupId = "5")
        val id = writer().save(spesa.copy(newPlace = NewPlace(" coop", "5")))!!
        val localTag = riga(id).tagIds

        sync().push()

        assertEquals(0, server.tagCalls)
        assertEquals("31", riga(id).tagIds)
        assertEquals(listOf("31"), server.transactions.single().tagIds)
        assertNull(db.tagDao().byId(localTag))
        assertNull(db.outboxDao().byEntity(localTag))
        assertNotNull(db.tagDao().byId("31"))
    }

    @Test
    fun tagInAltroGruppo() = runBlocking {
        server.tags += TagDto(id = "31", name = "Coop", groupId = "7")
        val id = writer().save(spesa.copy(newPlace = NewPlace("Coop", "5")))!!
        val localTag = riga(id).tagIds

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(OutboxStatus.FAILED, coda(localTag).status)
        assertEquals("Esiste già un'etichetta «Coop» in un altro gruppo", coda(localTag).lastError)
        assertEquals(OutboxStatus.FAILED, coda(id).status)
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        assertTrue(coda(id).lastError!!.startsWith("Negozio «"))
        assertEquals(0, server.addCalls)
        assertEquals(0, server.tagCalls)
    }

    @Test
    fun rifiuto4xxPassaAllaRigaDopo() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.Throw(EzbException.Api(200001, "categoria inesistente", 400)) else Behaviour.Ok }
        val a = writer().save(spesa)!!
        val b = writer().save(spesa.copy(amountCents = 300))!!

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(OutboxStatus.FAILED, coda(a).status)
        assertEquals("categoria inesistente (codice 200001)", coda(a).lastError)
        assertEquals(SyncStatus.FAILED, riga(a).syncStatus)
        assertEquals(SyncStatus.SYNCED, riga(b).syncStatus)
        assertEquals(300L, server.transactions.single().sourceAmount)
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun tokenRevocatoFermaTutto() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Unauthorized()) }
        val a = writer().save(spesa)!!
        val b = writer().save(spesa.copy(amountCents = 300))!!

        assertEquals(SyncState.TokenInvalid(), sync().push())

        assertEquals(1, server.addCalls)
        for (id in listOf(a, b)) {
            assertEquals(OutboxStatus.PENDING, coda(id).status)
            assertEquals(SyncStatus.PENDING, riga(id).syncStatus)
        }
    }

    @Test
    fun reteAssenteFermaIlGiro() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Network(SocketTimeoutException("timeout"))) }
        val a = writer().save(spesa)!!
        writer().save(spesa.copy(amountCents = 300))

        assertEquals(SyncState.Offline, sync().push())

        assertEquals(1, server.addCalls)
        assertEquals(OutboxStatus.PENDING, coda(a).status)
        assertEquals(SyncStatus.PENDING, riga(a).syncStatus)
        assertEquals(now, coda(a).ambiguousSince)
        assertEquals(0, coda(a).transientFailures)
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun troppiErroriServerDiventanoDaControllare() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = writer().save(spesa)!!

        for (volta in 1..2) {
            assertTrue(sync().push() is SyncState.Error)
            assertEquals(OutboxStatus.PENDING, coda(id).status)
            assertEquals(volta, coda(id).transientFailures)
            assertEquals(now, coda(id).ambiguousSince)
        }
        sync().push()

        assertEquals(OutboxStatus.NEEDS_REVIEW, coda(id).status)
        assertEquals(SyncStatus.NEEDS_REVIEW, riga(id).syncStatus)
        assertNotNull(coda(id).lastError)
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun richiesteTroppeNonAmbiguo() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Api(0, "troppe richieste", 429)) }
        val id = writer().save(spesa)!!
        writer().save(spesa.copy(amountCents = 300))

        sync().push()

        assertEquals(1, server.addCalls)
        assertEquals(OutboxStatus.PENDING, coda(id).status)
        assertNull(coda(id).ambiguousSince)
        assertEquals(0, coda(id).transientFailures)
    }

    @Test
    fun rigaGiovaneNonParte() = runBlocking {
        hold = 5
        val salvata = now - 2
        val id = LocalWriter(db = { db }, clock = { salvata }).save(spesa)!!

        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(0, server.addCalls)
        assertEquals(OutboxStatus.PENDING, coda(id).status)

        // Annulla resta aperto fino a holdSeconds pieni: createdAt è troncato al secondo
        now += 3
        sync().push()
        assertEquals(0, server.addCalls)

        now += 1
        sync().push()
        assertEquals(1, server.addCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    @Test
    fun erroriServerSulNegozioDiventanoErrore() = runBlocking {
        server.onAddTag = { _, _ -> Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = writer().save(spesa.copy(newPlace = NewPlace("Bar Nuovo", "5")))!!
        val localTag = riga(id).tagIds

        repeat(3) { sync().push() }

        assertEquals(OutboxStatus.FAILED, coda(localTag).status)
        assertEquals(OutboxStatus.FAILED, coda(id).status)
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        assertTrue(coda(id).lastError!!.startsWith("Negozio «"))

        server.onAddTag = { _, _ -> Behaviour.Ok }
        assertTrue(writer().retry(id))
        assertEquals(SyncState.Done(now), sync().push())

        val remoteTag = server.tags.single { it.name == "Bar Nuovo" }.id
        assertEquals(listOf(remoteTag), server.transactions.single().tagIds)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    @Test
    fun erroreImprevistoRimetteInCoda() = runBlocking {
        server.onAdd = { Behaviour.Throw(IllegalStateException("risposta strana")) }
        val id = writer().save(spesa)!!

        assertTrue(sync().push() is SyncState.Error)

        assertEquals(OutboxStatus.PENDING, coda(id).status)
        assertEquals(SyncStatus.PENDING, riga(id).syncStatus)
        assertNull(coda(id).ambiguousSince)
        assertTrue(writer().discard(id))
    }

    @Test
    fun ioImprevistoEAmbiguo() = runBlocking {
        server.onAdd = { Behaviour.Throw(IOException("connessione chiusa")) }
        val id = writer().save(spesa)!!

        assertTrue(sync().push() is SyncState.Error)

        assertEquals(OutboxStatus.PENDING, coda(id).status)
        assertEquals(SyncStatus.PENDING, riga(id).syncStatus)
        assertEquals(now, coda(id).ambiguousSince)
    }

    @Test
    fun erroreSiCancellaConCodaPulita() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Api(200001, "rifiutata", 400)) }
        writer().save(spesa)
        sync().push()
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))

        server.onAdd = { Behaviour.Ok }
        writer().save(spesa.copy(amountCents = 300))
        sync().push()

        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
        assertEquals(1, db.outboxDao().observeProblems().first().size)
    }

    @Test
    fun timeoutDopoSalvataggioEntro4Minuti() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        assertEquals(SyncState.Offline, sync().push())

        now += 100
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.transactions.size)
        assertEquals(0, server.listCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().id, riga(id).remoteId)
    }

    @Test
    fun timeoutERiavvioDelServerOltre4Minuti() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()

        server.restart()
        now += 600
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.transactions.size)
        assertEquals(1, server.addCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().id, riga(id).remoteId)
        assertNotNull(riga(id).baseHash)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun timeoutSenzaSalvataggioOltre4Minuti() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.Timeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()

        now += 600
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.listCalls)
        assertEquals(1, server.transactions.size)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().id, riga(id).remoteId)
    }

    @Test
    fun dueCandidateDaControllare() = runBlocking {
        server.onAdd = { Behaviour.SaveThenTimeout }
        val id = writer().save(spesa)!!
        sync().push()
        server.transactions += server.transactions.single().copy(id = "77")
        server.restart()

        now += 600
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.addCalls)
        assertEquals(2, server.transactions.size)
        assertEquals(OutboxStatus.NEEDS_REVIEW, coda(id).status)
        assertEquals("Potrebbe essere già sul server", coda(id).lastError)
        assertEquals(SyncStatus.NEEDS_REVIEW, riga(id).syncStatus)
        assertNull(riga(id).remoteId)
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun pullCollegaLaSpesaConEsitoSconosciuto() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()
        val remoteId = server.transactions.single().id

        // La copia scaricata non diventa una riga a parte: il pull collega la spesa stessa
        now += 20
        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())
        assertEquals(1, db.transactionDao().count())
        assertEquals(remoteId, riga(id).remoteId)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertNull(db.outboxDao().byEntity(id))

        server.restart()
        now += 600
        val ricerche = server.listCalls
        sync().push()

        assertEquals(1, server.transactions.size)
        assertEquals(1, server.addCalls)
        assertEquals(ricerche, server.listCalls)
    }

    @Test
    fun riprovaDopoUnPullNonDuplica() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()
        // In errore con l'esito dell'invio ancora sconosciuto, poi un download prima di Riprova
        db.outboxDao().update(coda(id).copy(status = OutboxStatus.FAILED, lastError = "rifiutata"))
        db.transactionDao().save(riga(id).copy(syncStatus = SyncStatus.FAILED))
        now += 20
        PullSync(db, server, clock = { now }).pull()

        server.restart()
        now += 600
        sync().push()

        assertEquals(1, server.transactions.size)
        assertEquals(1, db.transactionDao().count())
        assertEquals(server.transactions.single().id, riga(id).remoteId)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun speseCollegatePrimaNonSonoCandidate() = runBlocking {
        server.onAdd = { Behaviour.Ok }
        val prima = writer().save(spesa)!!
        sync().push()
        val primaRemote = riga(prima).remoteId!!

        server.onAdd = { if (server.addCalls == 2) Behaviour.Timeout else Behaviour.Ok }
        now += 10
        val id = writer().save(spesa)!!
        sync().push()

        now += 600
        sync().push()

        assertEquals(2, server.transactions.size)
        assertEquals(primaRemote, riga(prima).remoteId)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertTrue(riga(id).remoteId != primaRemote)
    }

    @Test
    fun pullDopoLErroreNonRendeCandidateLeSpeseCollegate() = runBlocking {
        server.onAdd = { Behaviour.Ok }
        val prima = writer().save(spesa)!!
        sync().push()
        val primaRemote = riga(prima).remoteId!!

        server.onAdd = { if (server.addCalls == 2) Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) else Behaviour.Ok }
        now += 10
        val id = writer().save(spesa)!!
        assertTrue(sync().push() is SyncState.Error)
        // Il giro di sincronizzazione scarica anche dopo un errore dell'invio
        now += 20
        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())

        now += 600
        sync().push()

        assertEquals(2, server.transactions.size)
        assertEquals(primaRemote, db.transactionDao().byLocalId(prima)?.remoteId)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertTrue(riga(id).remoteId != primaRemote)
    }

    @Test
    fun spesaUgualeCreataDopoNonVieneRubata() = runBlocking {
        var y = ""
        server.onAdd = { req -> if (req.clientSessionId == y) Behaviour.Timeout else Behaviour.Ok }
        y = writer().save(spesa)!!
        assertEquals(SyncState.Offline, sync().push())
        val dubbio = coda(y).ambiguousSince!!

        // Entro la finestra Y viene rifiutata e passa in errore: così X, identica, parte e arriva
        server.onAdd = { req -> if (req.clientSessionId == y) Behaviour.Throw(EzbException.Api(200001, "rifiutata", 400)) else Behaviour.Ok }
        now += 10
        val x = writer().save(spesa)!!
        assertEquals(SyncState.Done(now), sync().push())
        val xRemote = riga(x).remoteId!!
        assertEquals(OutboxStatus.FAILED, coda(y).status)

        // Riprova su Y: l'esito resta sconosciuto da prima che X esistesse
        assertTrue(writer().retry(y))
        assertEquals(dubbio, coda(y).ambiguousSince)
        server.onAdd = { Behaviour.Ok }
        now += 600
        val ricerche = server.listCalls
        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(ricerche + 1, server.listCalls)

        assertEquals(2, server.transactions.size)
        assertEquals(xRemote, riga(x).remoteId)
        assertEquals(SyncStatus.SYNCED, riga(x).syncStatus)
        assertEquals(SyncStatus.SYNCED, riga(y).syncStatus)
        assertTrue(riga(y).remoteId != xRemote)
    }

    @Test
    fun ricercaRifiutataNonDiventaErrore() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.Timeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()
        server.onList = { Behaviour.Throw(EzbException.Api(200001, "richiesta non valida", 400)) }

        now += 600
        for (volta in 1..2) {
            assertTrue(sync().push() is SyncState.Error)
            assertEquals(OutboxStatus.PENDING, coda(id).status)
            assertEquals(SyncStatus.PENDING, riga(id).syncStatus)
            assertEquals(volta, coda(id).transientFailures)
            assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
        }
        sync().push()

        assertEquals(OutboxStatus.NEEDS_REVIEW, coda(id).status)
        assertEquals(1, server.addCalls)
    }

    @Test
    fun riprovaCercaPrimaDiReinviare() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()
        val dubbio = coda(id).ambiguousSince!!
        // In errore con l'esito dell'invio ancora sconosciuto (es. rifiuto dopo una ricerca vuota)
        db.outboxDao().update(coda(id).copy(status = OutboxStatus.FAILED, lastError = "rifiutata"))
        db.transactionDao().save(riga(id).copy(syncStatus = SyncStatus.FAILED))

        assertTrue(writer().retry(id))
        assertEquals(dubbio, coda(id).ambiguousSince)
        server.restart()
        now += 600
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.listCalls)
        assertEquals(1, server.addCalls)
        assertEquals(1, server.transactions.size)
        assertEquals(server.transactions.single().id, riga(id).remoteId)
    }

    @Test
    fun esitoSconosciutoDaQuandoEPartita() = runBlocking {
        val partenza = now
        server.onAdd = { now += 30; Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = writer().save(spesa)!!

        sync().push()

        assertEquals(partenza, coda(id).ambiguousSince)
    }

    @Test
    fun pullDiUnaSpesaInterrottaNonDuplica() = runBlocking {
        server.onAdd = { if (server.addCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = writer().save(spesa)!!
        sync().push()
        // Il server l'ha salvata, ma il blocco ha fermato l'invio: la riga è rimasta processing
        db.outboxDao().update(coda(id).copy(status = OutboxStatus.PROCESSING, ambiguousSince = null))
        db.transactionDao().save(riga(id).copy(syncStatus = SyncStatus.PROCESSING))
        now += 20
        PullSync(db, server, clock = { now }).pull()

        server.restart()
        now += 600
        sync().push()

        assertEquals(1, server.transactions.size)
        assertEquals(1, db.transactionDao().count())
        assertEquals(server.transactions.single().id, riga(id).remoteId)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    @Test
    fun processingRipresoComeAmbiguo() = runBlocking {
        val id = writer().save(spesa)!!
        // Il server l'ha salvata, ma il blocco ha fermato l'invio prima della risposta
        server.addTransaction(riga(id).toCreateDto(id))
        db.outboxDao().update(coda(id).copy(status = OutboxStatus.PROCESSING, updatedAt = now))

        server.restart()
        now += 600
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.transactions.size)
        assertEquals(1, server.addCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().id, riga(id).remoteId)
    }

    @Test
    fun inviaComunqueUsaIlNuovoIdNeiRitentativi() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = writer().save(spesa)!!
        repeat(3) { sync().push() }
        assertEquals(OutboxStatus.NEEDS_REVIEW, coda(id).status)
        assertTrue(writer().sendAnyway(id))
        val nuovo = coda(id).clientSessionId!!
        assertTrue(nuovo != id)

        val inviati = mutableListOf<String>()
        server.onAdd = { req ->
            inviati += req.clientSessionId
            if (inviati.size == 1) Behaviour.SaveThenTimeout else Behaviour.Ok
        }
        assertEquals(SyncState.Offline, sync().push())
        now += 60
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf(nuovo, nuovo), inviati)
        assertEquals(1, server.transactions.size)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    // --- Modifiche e cancellazioni (fase 2b.2) ---

    private val suServer = TransactionDto(
        id = "500", type = TxType.EXPENSE, categoryId = "5", time = 1_796_040_000, utcOffset = 60,
        sourceAccountId = "2", sourceAmount = 1250, comment = "caffè", editable = true,
    )

    /** Transazione già sul server e scaricata sul telefono (`synced`); restituisce il localId. */
    private suspend fun sincronizzata(dto: TransactionDto = suServer): String {
        server.transactions += dto
        val id = "L-${dto.id}"
        db.transactionDao().insertLocal(dto.toEntity(id, now))
        return id
    }

    /** Dal modulo di modifica: cambia solo l'importo, il resto come la riga. */
    private suspend fun modifica(id: String, importo: Long) {
        val r: TransactionEntity = riga(id)
        val edit = TransactionEdit(
            type = r.type, categoryId = r.categoryId, sourceAccountId = r.sourceAccountId,
            destinationAccountId = r.destinationAccountId, sourceAmount = importo, destinationAmount = r.destinationAmount,
            time = r.time, utcOffset = r.utcOffset, tagIds = r.tagIds.split(",").filter { it.isNotEmpty() },
            comment = r.comment, hideAmount = r.hideAmount,
        )
        assertEquals(EditResult.OK, writer().modify(id, edit))
    }

    private suspend fun elimina(id: String) = assertEquals(EditResult.OK, writer().delete(id))

    @Test
    fun modifyInviaLaVersioneLocale() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)

        assertEquals(SyncState.Done(now), sync().push())

        val remoto = server.transactions.single()
        assertEquals(900L, remoto.sourceAmount)
        assertEquals(1, server.modifyCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(remoto.baseHash(), riga(id).baseHash)
        assertNull(riga(id).localChange)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun modificaNellaWebUiDiventaConflitto() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        server.editOnServer("500") { it.copy(sourceAmount = 2000) }

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(0, server.modifyCalls)
        assertEquals(SyncStatus.CONFLICT, riga(id).syncStatus)
        assertEquals(OutboxStatus.CONFLICT, coda(id).status)
        assertEquals(900L, riga(id).sourceAmount)
        val snapshot = Json.decodeFromString(TransactionDto.serializer(), riga(id).serverSnapshot!!)
        assertEquals(2000L, snapshot.sourceAmount)
        assertEquals(false, riga(id).serverDeleted)
        // Un conflitto non è un errore dell'invio
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun conflittoRisoltoTenendoIlTelefonoArrivaSulServer() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        server.editOnServer("500") { it.copy(sourceAmount = 2000) }
        sync().push()
        assertEquals(SyncStatus.CONFLICT, riga(id).syncStatus)

        assertTrue(writer().keepLocal(id))
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(900L, server.transactions.single().sourceAmount)
        assertEquals(1, server.modifyCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().baseHash(), riga(id).baseHash)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun modifyDiUnaCancellataSulServerEConflitto() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        server.deleteOnServer("500")

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(0, server.modifyCalls)
        assertEquals(true, riga(id).serverDeleted)
        assertNull(riga(id).serverSnapshot)
        assertEquals(SyncStatus.CONFLICT, riga(id).syncStatus)
        assertEquals(OutboxStatus.CONFLICT, coda(id).status)
    }

    @Test
    fun deleteToglieDalServerEDalTelefono() = runBlocking {
        val id = sincronizzata()
        elimina(id)

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.deleteCalls)
        assertTrue(server.transactions.isEmpty())
        assertNull(db.transactionDao().byLocalId(id))
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun deleteDiUnaGiaCancellataESuccesso() = runBlocking {
        val id = sincronizzata()
        elimina(id)
        server.deleteOnServer("500")

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(0, server.deleteCalls)
        assertNull(db.transactionDao().byLocalId(id))
        assertNull(db.outboxDao().byEntity(id))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun deleteDopoModificaUnaSolaChiamata() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        elimina(id)

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.deleteCalls)
        assertEquals(0, server.modifyCalls)
        assertTrue(server.transactions.isEmpty())
        assertNull(db.transactionDao().byLocalId(id))
    }

    @Test
    fun modifyArrivatoSenzaRispostaNonEConflitto() = runBlocking {
        server.onModify = { if (server.modifyCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        val id = sincronizzata()
        modifica(id, 900)

        assertEquals(SyncState.Offline, sync().push())
        assertEquals(OutboxStatus.PENDING, coda(id).status)

        now += 30
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.modifyCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().baseHash(), riga(id).baseHash)
        assertNull(riga(id).serverSnapshot)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun nullaDaAggiornareESuccesso() = runBlocking {
        server.onModify = { Behaviour.Throw(EzbException.Api(FakeServer.NOTHING_WILL_BE_UPDATED, "nulla da aggiornare", 400)) }
        val id = sincronizzata()
        modifica(id, 900)

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(1, server.modifyCalls)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertNull(riga(id).localChange)
        assertNull(db.outboxDao().byEntity(id))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun modifyRimandaFotoPosizioneETagNonMostrati() = runBlocking {
        server.tags += listOf(
            TagDto(id = "31", name = "Coop", groupId = "5"),
            TagDto(id = "32", name = "Esselunga", groupId = "5"),
            TagDto(id = "40", name = "Vecchio", groupId = "7", hidden = true),
        )
        val posizione = GeoLocationDto(45.4642, 9.19)
        val id = sincronizzata(
            suServer.copy(
                tagIds = listOf("31", "32", "40"),
                pictures = listOf(PictureDto("p1", "pictures/p1.jpg"), PictureDto("p2", "pictures/p2.jpg")),
                geoLocation = posizione,
            ),
        )
        modifica(id, 900)

        assertEquals(SyncState.Done(now), sync().push())

        val richiesta = server.modifyRequests.single()
        assertEquals(listOf("p1", "p2"), richiesta.pictureIds.sorted())
        assertEquals(posizione, richiesta.geoLocation)
        assertEquals(listOf("31", "32", "40"), richiesta.tagIds.sorted())
        assertEquals(2, server.transactions.single().pictures.size)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    @Test
    fun rispostaSenzaFotoNonFaConflittoAllaModificaDopo() = runBlocking {
        server.modifyResponseWithoutPictures = true
        val id = sincronizzata(suServer.copy(pictures = listOf(PictureDto("p1", "pictures/p1.jpg"))))
        modifica(id, 900)
        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(server.transactions.single().baseHash(), riga(id).baseHash)

        // Seconda modifica prima di qualunque download
        modifica(id, 700)
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(2, server.modifyCalls)
        assertEquals(700L, server.transactions.single().sourceAmount)
        assertEquals(listOf("p1"), server.transactions.single().pictures.map { it.pictureId })
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertNull(riga(id).serverSnapshot)
        assertNull(db.outboxDao().byEntity(id))
    }

    @Test
    fun modifyRifiutatoEFailed() = runBlocking {
        server.onModify = { Behaviour.Throw(EzbException.Api(200001, "categoria inesistente", 400)) }
        val id = sincronizzata()
        modifica(id, 900)

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(OutboxStatus.FAILED, coda(id).status)
        assertEquals("categoria inesistente (codice 200001)", coda(id).lastError)
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun createPrimaDelleModify() = runBlocking {
        val ordine = mutableListOf<String>()
        server.onAdd = { ordine += "add"; Behaviour.Ok }
        server.onModify = { ordine += "modify"; Behaviour.Ok }
        val id = sincronizzata()
        modifica(id, 900)
        writer().save(spesa.copy(amountCents = 300))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("add", "modify"), ordine)
        assertEquals(0, db.outboxDao().countActive())
    }

    // --- Correzioni della revisione finale ---

    @Test
    fun tieniLaMiaConservaFotoEPosizioneDelServer() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        val posizione = GeoLocationDto(45.4642, 9.19)
        // Nella web UI: aggiunta una foto e la posizione
        server.editOnServer("500") { it.copy(pictures = listOf(PictureDto("p1", "pictures/p1.jpg")), geoLocation = posizione) }
        sync().push()
        assertEquals(SyncStatus.CONFLICT, riga(id).syncStatus)

        assertTrue(writer().keepLocal(id))
        assertEquals(SyncState.Done(now), sync().push())

        val richiesta = server.modifyRequests.single()
        assertEquals(listOf("p1"), richiesta.pictureIds)
        assertEquals(posizione, richiesta.geoLocation)
        assertEquals(900L, server.transactions.single().sourceAmount)
        assertEquals(listOf("p1"), server.transactions.single().pictures.map { it.pictureId })
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(server.transactions.single().baseHash(), riga(id).baseHash)
    }

    @Test
    fun tieniLaMiaAzzeraEsitoSconosciutoEErrori() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        server.editOnServer("500") { it.copy(sourceAmount = 2000) }
        sync().push()
        db.outboxDao().update(coda(id).copy(ambiguousSince = 5, transientFailures = 2))

        assertTrue(writer().keepLocal(id))

        assertNull(coda(id).ambiguousSince)
        assertEquals(0, coda(id).transientFailures)
        assertEquals(OutboxStatus.PENDING, coda(id).status)
    }

    @Test
    fun modificaOfflineResteModificabile() = runBlocking {
        val id = sincronizzata()
        modifica(id, 900)
        // Il server non risponde già alla lettura prima dell'invio
        server.onGet = { Behaviour.Throw(EzbException.Network(IOException("rete assente"))) }

        assertEquals(SyncState.Offline, sync().push())

        assertNull(coda(id).ambiguousSince)
        assertEquals(OutboxStatus.PENDING, coda(id).status)
        // Una seconda modifica è accettata e parte al giro dopo
        modifica(id, 700)
        server.onGet = { Behaviour.Ok }
        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(700L, server.transactions.single().sourceAmount)
        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
    }

    @Test
    fun modificaEdEliminazioneSenzaRispostaNonSonoAmbigue() = runBlocking {
        server.onModify = { Behaviour.Timeout }
        server.onDelete = { Behaviour.Timeout }
        val a = sincronizzata()
        val b = sincronizzata(suServer.copy(id = "501"))
        modifica(a, 900)
        elimina(b)

        assertEquals(SyncState.Offline, sync().push())
        assertEquals(SyncState.Offline, sync().push())

        assertNull(coda(a).ambiguousSince)
        assertNull(coda(b).ambiguousSince)
    }

    @Test
    fun modificaConTroppiErroriServerDiventaErrore() = runBlocking {
        server.onModify = { Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = sincronizzata()
        modifica(id, 900)

        repeat(PushSync.MAX_TRANSIENT) { assertTrue(sync().push() is SyncState.Error) }

        assertEquals(OutboxStatus.FAILED, coda(id).status)
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        // Riprova la rimette in coda
        server.onModify = { Behaviour.Ok }
        assertTrue(writer().retry(id))
        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(900L, server.transactions.single().sourceAmount)
    }

    @Test
    fun eliminazioneConTroppiErroriServerDiventaErroreVisibile() = runBlocking {
        server.onDelete = { Behaviour.Throw(EzbException.Api(500001, "errore interno", 502)) }
        val id = sincronizzata()
        elimina(id)

        repeat(PushSync.MAX_TRANSIENT) { assertTrue(sync().push() is SyncState.Error) }

        assertEquals(OutboxStatus.FAILED, coda(id).status)
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        // In errore torna in Movimenti, con Riprova e Annulla l'eliminazione
        assertTrue(db.transactionDao().observeVisible(10).first().any { it.localId == id })
    }

    // --- Saldi con i movimenti in coda (fase 3b.2) ---

    private suspend fun conto(id: String, nome: String, saldo: Long) =
        db.accountDao().insertLocal(AccountEntity(id, "0", nome, 1, "EUR", saldo, true, false, false, 0))

    /** Saldo mostrato del conto [id]: quello del server più i movimenti in coda. */
    private suspend fun mostrato(id: String) = observeAccountsWithPending(db).first().single { it.id == id }.balanceCents

    /** Saldo salvato sul telefono, senza i movimenti in coda. */
    private suspend fun salvato(id: String) = db.accountDao().byId(id)!!.balanceCents

    @Test
    fun confermaSpostaLEffettoNelSaldo() = runBlocking {
        conto("2", "Cash", 10_000)
        writer().save(spesa.copy(amountCents = 350))
        assertEquals(9_650L, mostrato("2"))

        assertEquals(SyncState.Done(now), sync().push())

        // Senza pull: l'effetto è passato dal calcolo al saldo salvato, una volta sola
        assertEquals(9_650L, mostrato("2"))
        assertEquals(9_650L, salvato("2"))
    }

    @Test
    fun modificaConfermataNonContaDueVolte() = runBlocking {
        // Il saldo del server conta già la spesa da 12,50
        conto("2", "Cash", 10_000)
        val id = sincronizzata()
        modifica(id, 900)
        assertEquals(10_350L, mostrato("2"))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(10_350L, mostrato("2"))
        assertEquals(10_350L, salvato("2"))
    }

    @Test
    fun eliminazioneConfermataNonContaDueVolte() = runBlocking {
        conto("2", "Cash", 10_000)
        val id = sincronizzata()
        elimina(id)
        assertEquals(11_250L, mostrato("2"))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(11_250L, mostrato("2"))
        assertEquals(11_250L, salvato("2"))
    }

    @Test
    fun modificaCheCambiaContoSpostaIlSaldo() = runBlocking {
        conto("2", "Cash", 10_000)
        conto("3", "PostePay", 5_000)
        val id = sincronizzata()
        val r = riga(id)
        val edit = TransactionEdit(
            type = r.type, categoryId = r.categoryId, sourceAccountId = "3", destinationAccountId = null,
            sourceAmount = 1200, destinationAmount = null, time = r.time, utcOffset = r.utcOffset,
            tagIds = emptyList(), comment = r.comment, hideAmount = false,
        )
        assertEquals(EditResult.OK, writer().modify(id, edit))
        // Il vecchio effetto torna su Cash, il nuovo va su PostePay
        assertEquals(11_250L, mostrato("2"))
        assertEquals(3_800L, mostrato("3"))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals("3", server.transactions.single().sourceAccountId)
        assertEquals(11_250L, mostrato("2"))
        assertEquals(3_800L, mostrato("3"))
        assertEquals(11_250L, salvato("2"))
        assertEquals(3_800L, salvato("3"))
    }

    @Test
    fun modificaArrivataPrimaDelPullNonContaDueVolte() = runBlocking {
        server.onModify = { if (server.modifyCalls == 1) Behaviour.SaveThenTimeout else Behaviour.Ok }
        conto("2", "Cash", 10_000)
        server.accounts += AccountDto(id = "2", name = "Cash", category = 1, type = 1, currency = "EUR", balance = "10000", isAsset = true)
        val id = sincronizzata()
        modifica(id, 900)
        assertEquals(SyncState.Offline, sync().push())

        // Il server ha già la modifica e il suo saldo la conta: il pull non deve farla contare due volte
        server.accounts[0] = server.accounts[0].copy(balance = "10350")
        now += 20
        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())
        assertEquals(10_350L, mostrato("2"))

        now += 30
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(10_350L, mostrato("2"))
        assertEquals(10_350L, salvato("2"))
    }

    @Test
    fun personaCreataSulTelefonoTieneIlSaldoColNuovoId() = runBlocking {
        scontrino(photo = null)
        val locale = db.accountDao().observeAll().first().single { it.id.startsWith(LOCAL_ACCOUNT_PREFIX) }.id
        // Lo spritz di Nicola pagato dall'utente: 5,00 dai Contanti alla persona
        assertEquals(500L, mostrato(locale))
        val contanti = mostrato("2")
        assertEquals(3_950L, contanti)

        assertEquals(SyncState.Done(now), sync().push())

        val nicola = server.accounts.single().id
        // Chi ha ancora l'id locale (la pagina della persona aperta) trova quello del server
        assertEquals(nicola, db.metadataDao().get(MetaKeys.accountLink(locale)))
        assertEquals(500L, mostrato(nicola))
        assertEquals(500L, salvato(nicola))
        assertEquals(contanti, mostrato("2"))
        assertEquals(contanti, salvato("2"))
    }

    // --- Persone create e modificate dall'app (fase 3b.2) ---

    @Test
    fun creaPersonaConColoreIconaESaldo() = runBlocking {
        val esito = writer().createPerson(PersonData("Ugo", color = "3366FF"), initialShownCents = -2000)
        val locale = (esito as PersonResult.Saved).id
        val creataAlle = db.outboxDao().byEntity(locale)!!.createdAt
        now += 60

        assertEquals(SyncState.Done(now), sync().push())

        val richiesta = server.accountRequests.single()
        val corpo = Json { encodeDefaults = true }.encodeToString(AccountCreateDto.serializer(), richiesta)
        assertTrue(corpo, corpo.contains("\"color\":\"3366FF\""))
        assertTrue(corpo, corpo.contains("\"icon\":\"900\""))
        assertTrue(corpo, corpo.contains("\"balance\":\"2000\""))
        assertEquals(0, richiesta.iconType)
        assertEquals(6, richiesta.category)
        // Il saldo iniziale vale dal 2000-01-01: i movimenti con una data precedente all'invio restano possibili
        assertEquals(946_684_800L, richiesta.balanceTime)
        assertTrue(creataAlle > richiesta.balanceTime)
        // Collegata: il saldo è quello del server, senza contarlo due volte
        val ugo = server.accounts.single().id
        assertEquals(2000L, mostrato(ugo))
        assertEquals("3366FF", db.accountDao().byId(ugo)!!.color)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun movimentoPrimaDelSaldoInizialeHaUnMotivoInItaliano() = runBlocking {
        server.onAdd = {
            Behaviour.Throw(EzbException.Api(205028, "cannot add transaction before balance modification transaction", 400))
        }
        val id = writer().save(spesa)!!

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        assertTrue(coda(id).lastError!!, coda(id).lastError!!.contains("Il movimento è prima del saldo iniziale della persona"))
        assertTrue(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR)!!.contains("prima del saldo iniziale"))
    }

    @Test
    fun idLocaleDiUnaPersonaGiaCollegataSiRiscriveAllInvio() = runBlocking {
        val locale = (writer().createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        assertEquals(SyncState.Done(now), sync().push())
        val ugo = server.accounts.single().id
        val id = writer().save(spesa)!!
        // Una schermata aperta prima del collegamento ha scritto l'id locale
        db.transactionDao().save(riga(id).copy(sourceAccountId = locale))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(SyncStatus.SYNCED, riga(id).syncStatus)
        assertEquals(ugo, riga(id).sourceAccountId)
        assertEquals(ugo, server.transactions.single().sourceAccountId)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun idLocaleDiUnaPersonaSparitaFallisceConIlMotivo() = runBlocking {
        val id = writer().save(spesa)!!
        db.transactionDao().save(riga(id).copy(sourceAccountId = LOCAL_ACCOUNT_PREFIX + "sparita"))

        assertEquals(SyncState.Done(now), sync().push())

        // Non resta in attesa per sempre: si ferma con un motivo e si può correggere
        assertEquals(SyncStatus.FAILED, riga(id).syncStatus)
        assertTrue(coda(id).lastError!!, coda(id).lastError!!.contains("persona"))
        assertTrue(server.transactions.isEmpty())
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun personaSenzaSaldoInizialeNonHaOra() = runBlocking {
        writer().createPerson(PersonData("Ugo"))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals("0", server.accountRequests.single().balance)
        assertEquals(0L, server.accountRequests.single().balanceTime)
    }

    @Test
    fun personaDellaBozzaHaIDefaultNuovi() = runBlocking {
        scontrino(photo = null)

        assertEquals(SyncState.Done(now), sync().push())

        val richiesta = server.accountRequests.single()
        assertEquals("900", richiesta.icon)
        assertEquals(0, richiesta.iconType)
        assertEquals("FFFFFF", richiesta.color)
    }

    /** Alberto è sul server, nascosto dalla web UI e con un commento, e sul telefono. */
    private suspend fun albertoSulServer() {
        server.accounts += AccountDto(
            id = "70", name = "Alberto", category = 6, type = 1, icon = "1", color = "000000", currency = "EUR",
            balance = "1000", comment = "amico di scuola", hidden = true,
        )
        db.accountDao().insertLocal(server.accounts.single().flatten().single())
    }

    @Test
    fun modificaPersonaRimandaCommentoENascosto() = runBlocking {
        albertoSulServer()
        assertEquals(PersonResult.Saved("70"), writer().updatePerson("70", PersonData("Alberto Rossi", icon = "901", color = "3366FF")))

        assertEquals(SyncState.Done(now), sync().push())

        val richiesta = server.accountModifyRequests.single()
        assertEquals("70", richiesta.id)
        assertEquals("Alberto Rossi", richiesta.name)
        assertEquals(6, richiesta.category)
        assertEquals("901", richiesta.icon)
        assertEquals(0, richiesta.iconType)
        assertEquals("3366FF", richiesta.color)
        assertEquals("amico di scuola", richiesta.comment)
        assertTrue(richiesta.hidden)
        assertEquals("Alberto Rossi", server.accounts.single().name)
        assertEquals(0, db.outboxDao().countActive())
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun modificaPersonaRifiutataHaLEtichettaDellaPersona() = runBlocking {
        albertoSulServer()
        writer().updatePerson("70", PersonData("Alberto Rossi"))
        server.onModifyAccount = { Behaviour.Throw(EzbException.Api(200001, "nome non valido", 400)) }

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(OutboxStatus.FAILED, db.outboxDao().byEntity("70")!!.status)
        assertEquals("Persona «Alberto Rossi»: nome non valido (codice 200001)", db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun modificaPersonaSenzaReteRestaInCoda() = runBlocking {
        albertoSulServer()
        writer().updatePerson("70", PersonData("Alberto Rossi"))
        server.onModifyAccount = { Behaviour.Timeout }

        assertEquals(SyncState.Offline, sync().push())

        val riga = db.outboxDao().byEntity("70")!!
        assertEquals(OutboxStatus.PENDING, riga.status)
        // La modifica si può ripetere: nessun esito sconosciuto
        assertNull(riga.ambiguousSince)
    }

    @Test
    fun modificaDuranteLInvioRiparte() = runBlocking {
        albertoSulServer()
        writer().updatePerson("70", PersonData("Alberto R."))
        // Mentre la modifica viaggia, l'utente cambia di nuovo il nome
        server.onModifyAccount = {
            if (server.accountModifyRequests.size == 1) writer().updatePerson("70", PersonData("Alberto Rossi"))
            Behaviour.Ok
        }

        assertEquals(SyncState.Done(now), sync().push())
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity("70")!!.status)
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("Alberto R.", "Alberto Rossi"), server.accountModifyRequests.map { it.name })
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun personaModificataDuranteLaCreazioneArrivaComeModifica() = runBlocking {
        val locale = (writer().createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        server.onAddAccount = {
            writer().updatePerson(locale, PersonData("Ugo B.", color = "3366FF"))
            Behaviour.Ok
        }

        assertEquals(SyncState.Done(now), sync().push())
        // La persona è sul server col nome vecchio; quello nuovo parte come modifica
        assertEquals(OutboxOp.UPDATE_ACCOUNT, db.outboxDao().active().single().op)
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("Ugo", "Ugo B."), (server.accountRequests.map { it.name } + server.accountModifyRequests.map { it.name }))
        val ugo = server.accounts.single()
        assertEquals("Ugo B.", ugo.name)
        assertEquals("3366FF", ugo.color)
        assertEquals("Ugo B.", db.accountDao().byId(ugo.id)!!.name)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun pullNonCancellaLaModificaDellaPersonaInCoda() = runBlocking {
        albertoSulServer()
        writer().updatePerson("70", PersonData("Alberto Rossi", color = "3366FF"))

        // L'invio non è ancora partito (o è fallito), il download arriva prima
        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())

        val alberto = db.accountDao().byId("70")!!
        assertEquals("Alberto Rossi", alberto.name)
        assertEquals("3366FF", alberto.color)
        assertEquals(SyncState.Done(now), sync().push())
        assertEquals("Alberto Rossi", server.accountModifyRequests.single().name)
    }

    @Test
    fun pullConModificaDellaPersonaFallitaTieneIlServer() = runBlocking {
        albertoSulServer()
        writer().updatePerson("70", PersonData("Alberto Rossi", color = "3366FF"))
        val riga = db.outboxDao().byEntity("70")!!
        db.outboxDao().update(riga.copy(status = OutboxStatus.FAILED, lastError = "rifiutata"))

        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())

        // La modifica fallita non parte più da sola: il telefono mostra quello che c'è sul server
        assertEquals(server.accounts.single { it.id == "70" }.name, db.accountDao().byId("70")!!.name)
        assertEquals(server.accounts.single { it.id == "70" }.color, db.accountDao().byId("70")!!.color)
    }

    @Test
    fun ordineDellaCoda() = runBlocking {
        db.seedReceipt()
        albertoSulServer()
        val w = writer()
        // Inseriti al contrario: la coda li riordina per tipo
        w.save(spesa)
        w.updatePerson("70", PersonData("Alberto Rossi"))
        w.createPerson(PersonData("Ugo"))
        val ordine = mutableListOf<String>()
        server.onAdd = { ordine += "spesa"; Behaviour.Ok }
        server.onAddAccount = { ordine += "persona"; Behaviour.Ok }
        server.onModifyAccount = { ordine += "modifica"; Behaviour.Ok }

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("persona", "modifica", "spesa"), ordine)
    }

    private val png = byteArrayOf(9, 8, 7)

    /** Un writer che salva e cancella le immagini nell'archivio finto [foto]. */
    private fun writer(foto: FakePictures) =
        LocalWriter(db = { db }, clock = { now }, saveImage = { p, b -> foto.files[p] = b }, deletePhoto = { foto.files.remove(it) })

    /** Ugo, nuovo, con un'icona personalizzata scelta senza rete; restituisce il suo id e il percorso dell'immagine. */
    private suspend fun ugoConIcona(foto: FakePictures): Pair<String, String> {
        val w = writer(foto)
        val path = w.stagePendingIcon(png)
        val id = (w.createPerson(PersonData("Ugo"), pendingIconPath = path) as PersonResult.Saved).id
        return id to path
    }

    @Test
    fun iconaPrimaDellaPersona() = runBlocking {
        val foto = FakePictures(token = "sess")
        val (_, path) = ugoConIcona(foto)
        val ordine = mutableListOf<String>()
        server.onUploadIcon = { ordine += "custom_icons/upload.json"; Behaviour.Ok }
        server.onAddAccount = { ordine += "accounts/add.json"; Behaviour.Ok }

        assertEquals(SyncState.Done(now), sync(foto).push())

        assertEquals(listOf("custom_icons/upload.json", "accounts/add.json"), ordine)
        val icona = server.iconUploads.single()
        assertEquals("sess", icona.token)
        assertTrue(icona.png.contentEquals(png))
        val corpo = Json { encodeDefaults = true }.encodeToString(AccountCreateDto.serializer(), server.accountRequests.single())
        assertTrue(corpo, corpo.contains("\"iconType\":1"))
        assertTrue(corpo, corpo.contains("\"icon\":\"${icona.id}\""))
        // Sul telefono la persona ha l'icona del server, l'immagine è al suo posto e quella in attesa non c'è più
        val ugo = db.accountDao().byId(server.accounts.single().id)!!
        assertEquals(icona.id, ugo.icon)
        assertEquals(1, ugo.iconType)
        val salvata = EzbIcons.customIconPath(icona.id)
        assertTrue(foto.files[salvata]!!.contentEquals(png))
        assertEquals(listOf(salvata), db.cachedImageDao().all(ImageKind.ICON).map { it.path })
        assertFalse(foto.files.containsKey(path))
        assertEquals(0, db.outboxDao().countActive())
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun iconaSenzaSessioneAspetta() = runBlocking {
        val foto = FakePictures(token = null)
        val (ugo, path) = ugoConIcona(foto)

        assertEquals(SyncState.Done(now), sync(foto).push())

        // Nessun errore: la persona aspetta l'icona, l'icona aspetta la sessione
        assertTrue(server.iconUploads.isEmpty())
        assertTrue(server.accountRequests.isEmpty())
        val righe = db.outboxDao().active()
        assertEquals(setOf(OutboxOp.CREATE_ACCOUNT, OutboxOp.UPLOAD_ICON), righe.map { it.op }.toSet())
        assertTrue(righe.all { it.status == OutboxStatus.PENDING && it.entityId == ugo })
        assertEquals(pendingIcon(path), db.accountDao().byId(ugo)!!.icon)
        assertTrue(foto.files.containsKey(path))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))

        // Con la sessione partono tutte e due, prima l'icona
        foto.token = "sess"
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(server.iconUploads.single().id, server.accountRequests.single().icon)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun iconaSenzaReteNonSiPerde() = runBlocking {
        val foto = FakePictures(token = "sess")
        val (_, path) = ugoConIcona(foto)
        server.onUploadIcon = { Behaviour.Timeout }

        repeat(PushSync.MAX_ICON_ATTEMPTS + 1) { assertEquals(SyncState.Done(now), sync(foto).push()) }

        // La rete assente non conta come tentativo: l'immagine e la persona restano in coda
        assertTrue(server.accountRequests.isEmpty())
        assertEquals(OutboxStatus.PENDING, db.outboxDao().active().single { it.op == OutboxOp.UPLOAD_ICON }.status)
        assertTrue(foto.files.containsKey(path))
        server.onUploadIcon = { Behaviour.Ok }
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(1, server.accountRequests.single().iconType)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun iconaRifiutataLaPersonaParteComunque() = runBlocking {
        val foto = FakePictures(token = "sess")
        val (_, path) = ugoConIcona(foto)
        server.onUploadIcon = { Behaviour.Throw(EzbException.Api(200001, "immagine non valida", 400)) }

        assertEquals(SyncState.Done(now), sync(foto).push())

        // L'icona non arriverà: la persona parte con l'icona predefinita, e "pending:" non arriva mai al server
        val richiesta = server.accountRequests.single()
        assertEquals("900", richiesta.icon)
        assertEquals(0, richiesta.iconType)
        assertFalse(foto.files.containsKey(path))
        assertEquals(0, db.outboxDao().countActive())
        assertEquals(
            "Persona «Ugo»: icona non caricata: immagine non valida (codice 200001)",
            db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR),
        )
    }

    @Test
    fun iconaNuovaDiUnaPersonaSulServer() = runBlocking {
        val foto = FakePictures(token = null)
        albertoSulServer()
        val w = writer(foto)
        val path = w.stagePendingIcon(png)
        assertEquals(PersonResult.Saved("70"), w.updatePerson("70", PersonData("Alberto"), pendingIconPath = path))

        // Senza sessione la modifica aspetta, e il download non toglie l'immagine in attesa
        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(SyncState.Done(now), PullSync(db, server, clock = { now }).pull())
        assertTrue(server.accountModifyRequests.isEmpty())
        assertEquals(pendingIcon(path), db.accountDao().byId("70")!!.icon)
        assertEquals(1, db.accountDao().byId("70")!!.iconType)

        foto.token = "sess"
        assertEquals(SyncState.Done(now), sync(foto).push())
        val richiesta = server.accountModifyRequests.single()
        assertEquals(server.iconUploads.single().id, richiesta.icon)
        assertEquals(1, richiesta.iconType)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun iconaSceltaDuranteLaCreazioneSegueLaPersona() = runBlocking {
        val foto = FakePictures(token = "sess")
        val w = writer(foto)
        val locale = (w.createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        var path = ""
        // Mentre la creazione viaggia, l'utente sceglie un'icona personalizzata
        server.onAddAccount = {
            path = w.stagePendingIcon(png)
            w.updatePerson(locale, PersonData("Ugo"), pendingIconPath = path)
            Behaviour.Ok
        }

        assertEquals(SyncState.Done(now), sync(foto).push())
        assertEquals(SyncState.Done(now), sync(foto).push())

        // L'icona segue la persona sul suo nuovo id e arriva come modifica
        val ugo = server.accounts.single()
        val icona = server.iconUploads.single()
        assertEquals(icona.id, ugo.icon)
        assertEquals(1, ugo.iconType)
        assertEquals(icona.id, db.accountDao().byId(ugo.id)!!.icon)
        assertFalse(foto.files.containsKey(path))
        assertEquals(0, db.outboxDao().countActive())
    }

    // --- Eliminare una persona (ritocchi Debiti) ---

    /** Ugo è sul server e sul telefono, senza movimenti. */
    private suspend fun ugoSulServer() {
        server.accounts += AccountDto(id = "80", name = "Ugo", category = 6, type = 1, currency = "EUR", balance = "0")
        db.accountDao().insertLocal(server.accounts.single { it.id == "80" }.flatten().single())
    }

    /** Un trasferimento con Ugo sul server; [sulTelefono] se il telefono l'ha scaricato. Restituisce il localId. */
    private suspend fun movimentoConUgo(id: String, time: Long = 1_796_040_000, sulTelefono: Boolean = true): String {
        val dto = TransactionDto(
            id = id, type = TxType.TRANSFER, categoryId = "40", time = time, utcOffset = 60, sourceAccountId = "2",
            destinationAccountId = "80", sourceAmount = 300, destinationAmount = 300, editable = true,
        )
        return if (sulTelefono) sincronizzata(dto) else "".also { server.transactions += dto }
    }

    @Test
    fun eliminaPersonaSulServer() = runBlocking {
        ugoSulServer()
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = false))

        assertEquals(SyncState.Done(now), sync().push())

        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
        assertNull(db.outboxDao().byEntity("80"))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun purgeEliminaStoricoVecchio() = runBlocking {
        ugoSulServer()
        // Un movimento di anni fa che il telefono non ha, e la correzione del saldo iniziale
        movimentoConUgo("601", time = 1_500_000_000, sulTelefono = false)
        server.transactions += TransactionDto(
            id = "602", type = TxType.MODIFY_BALANCE, time = 1_400_000_000, sourceAccountId = "80", sourceAmount = 500,
        )
        val recente = movimentoConUgo("603")
        val ordine = mutableListOf<String>()
        server.onDelete = { ordine += it; Behaviour.Ok }
        server.onDeleteAccount = { ordine += "conto"; Behaviour.Ok }
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))

        assertEquals(SyncState.Done(now), sync().push())

        // Prima il movimento del telefono, poi quello vecchio; la correzione resta; per ultimo il conto
        assertEquals(listOf("603", "601", "conto"), ordine)
        assertEquals(listOf("602"), server.transactions.map { it.id })
        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
        assertNull(db.transactionDao().byLocalId(recente))
        assertEquals(0, db.outboxDao().countActive())
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun gambaGiaEliminataNonEErrore() = runBlocking {
        ugoSulServer()
        movimentoConUgo("601", time = 1_500_000_000, sulTelefono = false)
        server.listBothLegs = true
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))

        assertEquals(SyncState.Done(now), sync().push())

        // La seconda gamba risponde "transazione inesistente": era già eliminata con la prima
        assertEquals(2, server.deleteCalls)
        assertTrue(server.transactions.isEmpty())
        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
        assertNull(db.outboxDao().byEntity("80"))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun inUsoSenzaPurgeFallisceConMessaggio() = runBlocking {
        ugoSulServer()
        // Il telefono non ha il movimento (fuori dalla finestra): l'eliminazione semplice parte
        movimentoConUgo("601", time = 1_500_000_000, sulTelefono = false)
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = false))

        assertEquals(SyncState.Done(now), sync().push())

        val riga = db.outboxDao().byEntityOp("80", OutboxOp.DELETE_ACCOUNT)!!
        assertEquals(OutboxStatus.FAILED, riga.status)
        assertEquals(
            "ha movimenti sul server più vecchi di quelli sul telefono: eliminala di nuovo e scegli Elimina storico.",
            riga.lastError,
        )
        // L'etichetta ha già il nome: il motivo non lo ripete
        assertEquals(
            "Persona «Ugo»: ha movimenti sul server più vecchi di quelli sul telefono: eliminala di nuovo e scegli Elimina storico.",
            db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR),
        )
        assertTrue(server.accounts.any { it.id == "80" })
        assertEquals(0, server.deleteCalls)
        // La volta dopo il cestino propone "Elimina storico"
        assertEquals(PersonMovements(0, olderOnServer = true), writer().personMovements("80"))
        assertEquals(PersonDeleteResult.HasMovements(0), writer().deletePerson("80", withHistory = false))
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))
        assertEquals(SyncState.Done(now), sync().push())
        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
    }

    @Test
    fun eliminazioneAspettaIMovimenti() = runBlocking {
        ugoSulServer()
        val movimento = movimentoConUgo("603")
        // Un movimento sul telefono: senza storico non si elimina
        assertEquals(PersonDeleteResult.HasMovements(1), writer().deletePerson("80", withHistory = false))
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))
        server.onDelete = { Behaviour.Timeout }

        // Il movimento non si elimina: il conto non parte
        assertEquals(SyncState.Offline, sync().push())
        assertEquals(0, server.deleteAccountCalls)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntityOp("80", OutboxOp.DELETE_ACCOUNT)!!.status)
        assertTrue(server.accounts.any { it.id == "80" })

        val ordine = mutableListOf<String>()
        server.onDelete = { ordine += it; Behaviour.Ok }
        server.onDeleteAccount = { ordine += "conto"; Behaviour.Ok }
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("603", "conto"), ordine)
        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.transactionDao().byLocalId(movimento))
        assertEquals(0, db.outboxDao().countActive())
    }
    @Test
    fun purgeNonEliminaMovimentiDiAltri() = runBlocking {
        ugoSulServer()
        movimentoConUgo("601", time = 1_500_000_000, sulTelefono = false)
        // Una spesa di Contanti che con Ugo non c'entra: un elenco senza filtro la restituirebbe
        server.transactions += TransactionDto(
            id = "650", type = TxType.EXPENSE, categoryId = "40", time = 1_600_000_000, sourceAccountId = "2", sourceAmount = 100,
        )
        server.listIgnoresAccount = true
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))

        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(listOf("650"), server.transactions.map { it.id })
        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
    }

    /** Un modello (o una ricorrenza, con [stato]) che trasferisce da Contanti a Ugo. */
    private fun modelloConUgo(tipo: TemplateType = TemplateType.NORMAL, stato: Int? = null) {
        server.templateList += TemplateDto(
            id = "t1", type = TxType.TRANSFER, sourceAccountId = "2", destinationAccountId = "80", sourceAmount = 300,
            templateType = tipo, name = "Rata", scheduledStatus = stato,
        )
    }

    /** La `delete_account` di Ugo è ferma per il modello, e sul server non è cambiato nulla. */
    private suspend fun fermaPerIlModello() {
        val riga = db.outboxDao().byEntityOp("80", OutboxOp.DELETE_ACCOUNT)!!
        assertEquals(OutboxStatus.FAILED, riga.status)
        assertEquals(
            "Persona «Ugo»: è usata da un modello o una ricorrenza in ezBookkeeping: toglila da lì e riprova.",
            db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR),
        )
        assertEquals(0, server.deleteCalls)
        assertEquals(0, server.deleteAccountCalls)
        assertTrue(server.accounts.any { it.id == "80" })
        // Non è il caso "Elimina storico": lo storico non c'entra
        assertEquals(PersonMovements(0, olderOnServer = false), writer().personMovements("80"))
    }

    @Test
    fun modelloBloccaSenzaPurge() = runBlocking {
        ugoSulServer()
        modelloConUgo()
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = false))

        assertEquals(SyncState.Done(now), sync().push())

        fermaPerIlModello()
    }

    @Test
    fun ricorrenzaBloccaAncheLaPurge() = runBlocking {
        ugoSulServer()
        modelloConUgo(TemplateType.SCHEDULE, stato = 1)
        movimentoConUgo("601", time = 1_500_000_000, sulTelefono = false)
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = true))

        assertEquals(SyncState.Done(now), sync().push())

        fermaPerIlModello()
        // Lo storico sul server resta tutto
        assertEquals(listOf("601"), server.transactions.map { it.id })
    }

    @Test
    fun ricorrenzaScadutaNonBlocca() = runBlocking {
        ugoSulServer()
        modelloConUgo(TemplateType.SCHEDULE, stato = 3)
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = false))

        assertEquals(SyncState.Done(now), sync().push())

        assertTrue(server.accounts.none { it.id == "80" })
        assertNull(db.accountDao().byId("80"))
    }

    @Test
    fun eliminazioneArrivataSenzaRispostaContaComeFatta() = runBlocking {
        ugoSulServer()
        assertEquals(PersonDeleteResult.Deleted, writer().deletePerson("80", withHistory = false))
        server.onDeleteAccount = { Behaviour.SaveThenTimeout }

        // Il server elimina il conto, ma la risposta non arriva
        assertEquals(SyncState.Offline, sync().push())
        assertTrue(server.accounts.none { it.id == "80" })
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntityOp("80", OutboxOp.DELETE_ACCOUNT)!!.status)

        // Al nuovo tentativo il server risponde 204001: vale come fatto
        server.onDeleteAccount = { Behaviour.Ok }
        assertEquals(SyncState.Done(now), sync().push())

        assertEquals(2, server.deleteAccountCalls)
        assertNull(db.accountDao().byId("80"))
        assertNull(db.outboxDao().byEntity("80"))
        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }
}
