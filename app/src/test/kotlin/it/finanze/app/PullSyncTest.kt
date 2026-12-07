package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEdit
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.serverVersion
import it.finanze.app.data.remote.EzbRemoteSource
import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.SyncState
import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbConfig
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import it.finanze.ezb.dto.UserInfoDto
import it.finanze.app.data.local.MetaKeys
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.IOException

// Il pull rispecchia il server senza mai lasciare il database a metà
@RunWith(AndroidJUnit4::class)
class PullSyncTest {

    private lateinit var db: FinanzeDatabase
    private val now = 1_796_047_500L
    private var idSeq = 0

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
    }

    @After
    fun chiudi() = db.close()

    private fun conto(id: String) = AccountDto(id = id, name = "c$id", category = 1, type = 1, currency = "EUR", balance = "100")
    private fun tx(id: String, time: Long = now - 3600, comment: String = "") =
        TransactionDto(
            id = id, type = TxType.EXPENSE, categoryId = "1", time = time, sourceAccountId = "1", sourceAmount = 120,
            comment = comment, editable = true,
        )

    /** Server finto: dati configurabili ed errori iniettabili su singole chiamate. */
    private class FakeRemote(
        var version: String = "2.2.0",
        var accounts: List<AccountDto> = emptyList(),
        var transactions: List<TransactionDto> = emptyList(),
        var failOnTransactions: Exception? = null,
        var failOnVersion: Exception? = null,
        var failOnGet: Exception? = null,
        var profile: UserInfoDto? = null,
        var failOnProfile: Exception? = null,
    ) : RemoteSource {
        var profileCalls = 0
        override suspend fun profile(): UserInfoDto? {
            profileCalls++
            failOnProfile?.let { throw it }
            return profile
        }
        val windows = mutableListOf<Pair<Long, Long>>()
        val gets = mutableListOf<String>()
        override suspend fun version(): String = failOnVersion?.let { throw it } ?: version
        override suspend fun accounts() = accounts
        override suspend fun account(id: String): AccountDto = accounts.single { it.id == id }
        override suspend fun uploadPicture(bytes: ByteArray, name: String, mime: String, sessionToken: String, clientSessionId: String) =
            throw UnsupportedOperationException()
        override suspend fun uploadCustomIcon(png: ByteArray, sessionToken: String, clientSessionId: String) =
            throw UnsupportedOperationException()
        override suspend fun categories() = listOf(CategoryDto(id = "1", name = "Bar", type = 2))
        override suspend fun tags() = listOf(TagDto(id = "31", name = "Coop", groupId = "5"))
        override suspend fun tagGroups() = listOf(TagGroupDto(id = "5", name = "Luogo"))
        override suspend fun templates(type: TemplateType) =
            listOf(TemplateDto(id = "t${type.code}", type = TxType.EXPENSE, templateType = type, name = "x"))
        override suspend fun transactionsBetween(start: Long, end: Long): List<TransactionDto> {
            windows += start to end
            failOnTransactions?.let { throw it }
            return transactions.filter { it.time in start..end }
        }
        /** Come EzbRemoteSource: null se il server risponde "transazione inesistente" (205001). */
        override suspend fun transactionsOfAccount(id: String): List<TransactionDto> =
            transactions.filter { it.sourceAccountId == id || it.destinationAccountId == id }
        override suspend fun transaction(id: String): TransactionDto? {
            gets += id
            failOnGet?.let { throw it }
            return transactions.firstOrNull { it.id == id }
        }
    }

    private fun sync(remote: RemoteSource) = PullSync(db, remote, clock = { now }, newId = { "L${idSeq++}" })

    private suspend fun contiLocali() = db.accountDao().observeAll().first().map { it.id }
    private suspend fun txLocali() = db.transactionDao().observeRecent(1000).first().mapNotNull { it.remoteId }.sorted()

    @Test
    fun primoPullScaricaTutto() = runBlocking {
        val remote = FakeRemote(accounts = listOf(conto("1"), conto("2")), transactions = listOf(tx("7"), tx("8"), tx("9")))
        val esito = sync(remote).pull()
        assertEquals(SyncState.Done(now), esito)
        assertEquals(listOf("1", "2"), contiLocali())
        assertEquals(listOf("7", "8", "9"), txLocali())
        assertEquals(0L, remote.windows.single().first)
        assertEquals(now.toString(), db.metadataDao().get("last_full_pull"))
        assertEquals(2, db.templateDao().observeAll().first().size)
    }

    @Test
    fun profiloSalvato() = runBlocking {
        val remote = FakeRemote(profile = UserInfoDto("mirko", "Mirko"))
        assertEquals(SyncState.Done(now), sync(remote).pull())
        assertEquals(1, remote.profileCalls)
        assertEquals("mirko", db.metadataDao().get(MetaKeys.PROFILE_USERNAME))
        assertEquals("Mirko", db.metadataDao().get(MetaKeys.PROFILE_NICKNAME))

        // Un errore del profilo non cambia l'esito né i metadati
        remote.profile = UserInfoDto("altro", "Altro")
        remote.failOnProfile = EzbException.Api(200001, "errore", 400)
        assertEquals(SyncState.Done(now), sync(remote).pull())
        assertEquals("mirko", db.metadataDao().get(MetaKeys.PROFILE_USERNAME))
        assertEquals("Mirko", db.metadataDao().get(MetaKeys.PROFILE_NICKNAME))
    }

    @Test
    fun pullSuccessivoUsaFinestra() = runBlocking {
        db.metadataDao().put("last_full_pull", (now - 3600).toString())
        val remote = FakeRemote()
        sync(remote).pull()
        assertEquals(now - 60 * 86_400, remote.windows.single().first)
        assertEquals(now + 86_400, remote.windows.single().second)
    }

    @Test
    fun cancellataSulServerSparisce() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("8"), tx("9")))
        sync(remote).pull()
        db.transactionDao().insertLocal(
            TransactionEntity("P", null, 3, "1", now - 60, 60, "1", null, 50, null, false, "", "", SyncStatus.PENDING, null, now),
        )
        remote.transactions = listOf(tx("8"))
        sync(remote).pull()
        assertEquals(listOf("8"), txLocali())
        assertEquals(2, db.transactionDao().count())
    }

    /** Spesa salvata sul telefono 100 s fa; con [inviata] l'invio è già partito una volta. */
    private suspend fun salva(time: Long, cents: Long = 120, comment: String = "", inviata: Boolean = true): String {
        val id = LocalWriter(db = { db }, newId = { "L${idSeq++}" }, clock = { now - 100 }).save(
            NewTransaction(
                type = 3, categoryId = "1", sourceAccountId = "1", destinationAccountId = null, amountCents = cents,
                tagIds = emptyList(), comment = comment, time = time, utcOffsetMinutes = 0,
            ),
        )!!
        if (inviata) db.outboxDao().update(db.outboxDao().byEntity(id)!!.copy(attempts = 1))
        return id
    }

    private suspend fun righe() = db.transactionDao().observeRecent(1000).first()

    @Test
    fun collegaLaSpesaInCoda() = runBlocking {
        val locale = salva(now - 3600)
        val remote = FakeRemote(transactions = listOf(tx("900")))
        sync(remote).pull()
        val r = righe().single()
        assertEquals(locale, r.localId)
        assertEquals(SyncStatus.SYNCED, r.syncStatus)
        assertEquals("900", r.remoteId)
        assertEquals(now - 100, r.localUpdatedAt)
        assertNull(db.outboxDao().byEntity(locale))
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun dueCaffeUguali() = runBlocking {
        val a = salva(now - 3600)
        val b = salva(now - 3590)
        val remote = FakeRemote(transactions = listOf(tx("900", now - 3600), tx("901", now - 3590)))
        sync(remote).pull()
        val r = righe().associateBy { it.remoteId }
        assertEquals(2, r.size)
        assertEquals(a, r.getValue("900").localId)
        assertEquals(b, r.getValue("901").localId)
        assertEquals(0, db.outboxDao().countActive())
    }

    @Test
    fun collegaSoloConEsitoSconosciuto() = runBlocking {
        val locale = salva(now - 3600, inviata = false)
        db.outboxDao().update(db.outboxDao().byEntity(locale)!!.copy(ambiguousSince = now - 50))
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        assertEquals("900", righe().single().remoteId)
    }

    @Test
    fun collegaSpesaFermaConEsitoSconosciuto() = runBlocking {
        val locale = salva(now - 3600)
        db.outboxDao().update(db.outboxDao().byEntity(locale)!!.copy(status = OutboxStatus.FAILED, ambiguousSince = now - 50))
        db.transactionDao().save(db.transactionDao().byLocalId(locale)!!.copy(syncStatus = SyncStatus.FAILED))
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        val r = righe().single()
        assertEquals(locale, r.localId)
        assertEquals("900", r.remoteId)
        assertNull(db.outboxDao().byEntity(locale))
    }

    @Test
    fun nonCollegaSpesaRifiutata() = runBlocking {
        val locale = salva(now - 3600)
        db.outboxDao().update(db.outboxDao().byEntity(locale)!!.copy(status = OutboxStatus.FAILED))
        db.transactionDao().save(db.transactionDao().byLocalId(locale)!!.copy(syncStatus = SyncStatus.FAILED))
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        assertEquals(2, righe().size)
        assertEquals(SyncStatus.FAILED, db.transactionDao().byLocalId(locale)!!.syncStatus)
    }

    @Test
    fun nonCollegaSpesaMaiInviata() = runBlocking {
        val locale = salva(now - 3600, inviata = false)
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        assertEquals(2, righe().size)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId(locale)!!.syncStatus)
        assertEquals(1, db.outboxDao().countActive())
    }

    @Test
    fun aggiornamentoConservaLOraLocale() = runBlocking {
        db.transactionDao().insertLocal(
            TransactionEntity("S", "900", 3, "1", now - 3600, 0, "1", null, 50, null, false, "", "", SyncStatus.SYNCED, null, 5),
        )
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        val r = righe().single()
        assertEquals("S", r.localId)
        assertEquals(120L, r.sourceAmount)
        assertEquals(5L, r.localUpdatedAt)
    }

    @Test
    fun nonCollegaSeDiversa() = runBlocking {
        val locale = salva(now - 3600, cents = 150)
        sync(FakeRemote(transactions = listOf(tx("900")))).pull()
        assertEquals(2, righe().size)
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId(locale)!!.syncStatus)
        assertEquals(1, db.outboxDao().countActive())
    }

    private val writer get() = LocalWriter(db = { db }, newId = { "L${idSeq++}" }, clock = { now - 50 })

    private suspend fun localeDi(remoteId: String) = db.transactionDao().byRemoteId(remoteId)!!

    private val modifica = TransactionEdit(
        type = 3, categoryId = "1", sourceAccountId = "1", destinationAccountId = null, sourceAmount = 150,
        destinationAmount = null, time = now - 3600, utcOffset = 0, tagIds = emptyList(), comment = "locale", hideAmount = false,
    )

    @Test
    fun cancellataSulServerEModificataQuiEConflitto() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("9")))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        remote.transactions = emptyList()
        sync(remote).pull()
        assertEquals(listOf("9"), remote.gets)
        val r = db.transactionDao().byLocalId(id)!!
        assertEquals(SyncStatus.CONFLICT, r.syncStatus)
        assertTrue(r.serverDeleted)
        assertNull(r.serverSnapshot)
        assertEquals("locale", r.comment)
        assertEquals(OutboxStatus.CONFLICT, db.outboxDao().byEntity(id)!!.status)
    }

    @Test
    fun oraSpostataNellaFinestraNonECancellata() = runBlocking {
        // Sul server la transazione è fuori dalla finestra; sul telefono la modifica l'ha spostata dentro
        val remote = FakeRemote(transactions = listOf(tx("9", time = now - 70 * 86_400)))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        db.metadataDao().put("last_full_pull", (now - 3600).toString())
        sync(remote).pull()
        assertEquals(listOf("9"), remote.gets)
        val r = db.transactionDao().byLocalId(id)!!
        assertEquals(SyncStatus.PENDING, r.syncStatus)
        assertFalse(r.serverDeleted)
        // La copia del server segue il download: serve al saldo mostrato
        assertEquals("9", r.serverVersion()!!.id)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity(id)!!.status)
    }

    @Test
    fun fuoriFinestraCambiataSulServerEConflitto() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("9", time = now - 70 * 86_400)))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        db.metadataDao().put("last_full_pull", (now - 3600).toString())
        remote.transactions = listOf(tx("9", time = now - 70 * 86_400, comment = "web"))
        sync(remote).pull()
        val r = db.transactionDao().byLocalId(id)!!
        assertEquals(SyncStatus.CONFLICT, r.syncStatus)
        assertFalse(r.serverDeleted)
        assertEquals("web", Json.decodeFromString(TransactionDto.serializer(), r.serverSnapshot!!).comment)
        assertEquals("locale", r.comment)
    }

    @Test
    fun eliminataQuiFuoriFinestraResta() = runBlocking {
        // Ancora sul server: la cancellazione la porta l'invio
        val remote = FakeRemote(transactions = listOf(tx("9", time = now - 70 * 86_400)))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        assertEquals(EditResult.OK, writer.delete(id))
        db.metadataDao().put("last_full_pull", (now - 3600).toString())
        sync(remote).pull()
        assertEquals(LocalChange.DELETE, db.transactionDao().byLocalId(id)!!.localChange)
        assertEquals(OutboxStatus.PENDING, db.outboxDao().byEntity(id)!!.status)
    }

    @Test
    fun rilettureSenzaReteNonScrivonoNulla() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("9")))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        remote.transactions = emptyList()
        remote.accounts = listOf(conto("1"))
        remote.failOnGet = EzbException.Network(IOException("caduta"))
        assertEquals(SyncState.Offline, sync(remote).pull())
        assertTrue(contiLocali().isEmpty())
        assertEquals(SyncStatus.PENDING, db.transactionDao().byLocalId(id)!!.syncStatus)
    }

    @Test
    fun cancellataQuiESulServerSparisce() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("8"), tx("9")))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.delete(id))
        remote.transactions = listOf(tx("8"))
        sync(remote).pull()
        assertNull(db.transactionDao().byLocalId(id))
        assertNull(db.outboxDao().byEntity(id))
        assertEquals(listOf("8"), txLocali())
    }

    @Test
    fun conflittoAggiornaSoloLaCopiaDelServer() = runBlocking {
        val remote = FakeRemote(transactions = listOf(tx("9")))
        sync(remote).pull()
        val id = localeDi("9").localId
        assertEquals(EditResult.OK, writer.modify(id, modifica))
        // Conflitto "cancellata sul server", poi la transazione ricompare cambiata nella web UI
        remote.transactions = emptyList()
        sync(remote).pull()
        remote.transactions = listOf(tx("9", comment = "web"))
        sync(remote).pull()
        val r = db.transactionDao().byLocalId(id)!!
        assertEquals(SyncStatus.CONFLICT, r.syncStatus)
        assertEquals(LocalChange.MODIFY, r.localChange)
        assertEquals("locale", r.comment)
        assertEquals(150L, r.sourceAmount)
        assertFalse(r.serverDeleted)
        assertEquals("web", Json.decodeFromString(TransactionDto.serializer(), r.serverSnapshot!!).comment)
        assertEquals(OutboxStatus.CONFLICT, db.outboxDao().byEntity(id)!!.status)
    }

    @Test
    fun interruzioneNonLasciaMezzi() = runBlocking {
        val remote = FakeRemote(accounts = listOf(conto("1")), transactions = listOf(tx("9")))
        sync(remote).pull()
        remote.accounts = listOf(conto("2"))
        remote.transactions = emptyList()
        remote.failOnTransactions = EzbException.Network(IOException("caduta"))
        assertEquals(SyncState.Offline, sync(remote).pull())
        assertEquals(listOf("1"), contiLocali())
        assertEquals(listOf("9"), txLocali())
    }

    @Test
    fun tokenRevocato() = runBlocking {
        val remote = FakeRemote(accounts = listOf(conto("1")))
        sync(remote).pull()
        remote.failOnVersion = EzbException.Unauthorized()
        val s = sync(remote)
        assertEquals(SyncState.TokenInvalid(), s.pull())
        assertEquals(SyncState.TokenInvalid(), s.state.value)
        assertEquals(listOf("1"), contiLocali())
    }

    @Test
    fun erroreImprevistoNonFaCrashare() = runBlocking {
        // Es. database chiuso dal blocco mentre il download era in corso
        val remote = FakeRemote(failOnTransactions = IllegalStateException("database chiuso"))
        assertTrue(sync(remote).pull() is SyncState.Error)
    }

    @Test
    fun motivoDelRifiutoConservato() = runBlocking {
        val remote = FakeRemote(failOnVersion = EzbException.Unauthorized(202001, "token is invalid"))
        assertEquals(SyncState.TokenInvalid("codice 202001: token is invalid"), sync(remote).pull())
    }

    @Test
    fun versioneNonSupportata() = runBlocking {
        val esito = sync(FakeRemote(version = "2.3.0", accounts = listOf(conto("1")))).pull()
        assertTrue(esito is SyncState.Error)
        assertTrue(contiLocali().isEmpty())
    }

    @Test
    fun saldoIllegibileDiventaErrore() = runBlocking {
        val conto = AccountDto(id = "1", name = "x", category = 1, type = 1, currency = "EUR", balance = "abc")
        val esito = sync(FakeRemote(accounts = listOf(conto))).pull()
        assertTrue(esito is SyncState.Error)
    }

    @Test
    fun offlineRapido() = runBlocking {
        // IP non instradabile: la connessione non risponde mai, conta il timeout di connessione (5 s)
        val client = EzbClient(EzbConfig("http://10.255.255.1/".toHttpUrl(), "tok"))
        val inizio = System.nanoTime()
        val esito = sync(EzbRemoteSource(client)).pull()
        val secondi = (System.nanoTime() - inizio) / 1e9
        assertEquals(SyncState.Offline, esito)
        assertTrue("troppo lento: $secondi s", secondi < 7)
    }

    @Test
    fun personaInEliminazioneResta() = runBlocking {
        val ugo = AccountDto(id = "80", name = "Ugo", category = 6, type = 1, currency = "EUR", balance = "0")
        val remote = FakeRemote(accounts = listOf(conto("1"), ugo))
        sync(remote).pull()
        // Eliminata sul telefono, senza rete: la sua eliminazione è in coda
        db.accountDao().update(db.accountDao().byId("80")!!.copy(hidden = true))
        val id = db.outboxDao().insert(
            OutboxEntity(op = OutboxOp.DELETE_ACCOUNT, entityId = "80", status = OutboxStatus.PENDING, createdAt = 1, updatedAt = 1),
        )

        assertEquals(SyncState.Done(now), sync(remote).pull())
        assertTrue(db.accountDao().byId("80")!!.hidden)

        // Eliminazione rifiutata: torna come la vuole il server
        db.outboxDao().update(db.outboxDao().byId(id)!!.copy(status = OutboxStatus.FAILED, lastError = "no"))
        assertEquals(SyncState.Done(now), sync(remote).pull())
        assertFalse(db.accountDao().byId("80")!!.hidden)
    }
}
