package it.finanze.app

import android.content.Context
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.PictureRef
import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.images.PictureMissing
import kotlinx.coroutines.flow.MutableStateFlow
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxRow
import it.finanze.app.ui.transactions.TransactionsUi
import it.finanze.app.ui.transactions.TxDetail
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
    private var scaricamenti = 0

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        db.openHelper.writableDatabase
        val writer = LocalWriter(db = { db }, clock = { 777 })
        vm = TransactionsViewModel(db, writer, clock = { 1_000_000L }, onQueued = { richieste++ }, onReverted = { scaricamenti++ })
    }

    /** ViewModel in più creati dai test, chiusi con [vm]. */
    private val altri = mutableListOf<TransactionsViewModel>()

    @After
    fun chiudi() = chiudiViewModelEDatabase(listOf(vm) + altri, db)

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
    fun dettaglioCompleto() = runBlocking {
        db.categoryDao().replaceAll(
            listOf(
                CategoryEntity("p", "0", "Ristorante", 3, false, 0, "1", "E8833A"),
                CategoryEntity("f", "p", "Pizzeria", 3, false, 0),
            ),
        )
        db.accountDao().replaceAll(listOf(AccountEntity("c1", "0", "Carta", 1, "EUR", 0, true, false, false, 0)))
        db.tagDao().replaceAll(
            listOf(
                TagEntity("t1", "Da Michele", "g1", false, 0),
                TagEntity("t2", "cena", "g2", false, 1),
                TagEntity("t3", "amici", "g2", false, 2),
            ),
            listOf(TagGroupEntity("g1", "Luogo", 0), TagGroupEntity("g2", "Altro", 1)),
        )
        db.transactionDao().insertLocal(
            tx("a", 1, 20, tag = "t1,t2,t3", cat = "f", conto = "c1", importo = 950, comment = "Pizza margherita — senza basilico"),
        )
        val d = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.detail("a").first { it != null } } } as TxDetail
        assertEquals("Ristorante › Pizzeria", d.categoryPath)
        assertEquals("Da Michele", d.place)
        assertEquals(listOf("cena", "amici"), d.tags)
        assertEquals("senza basilico", d.note)
        assertEquals("Carta", d.account)
        assertNull(d.destination)
        assertEquals("Pizza margherita", d.row.title)
        assertEquals("−9,50 €", d.row.amountText)
        assertTrue(d.pictures.isEmpty())
    }

    @Test
    fun gruppoDelloScontrino() = runBlocking {
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "Carta", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("p1", "0", "Nicola", 6, "EUR", 0, true, false, false, 1),
            ),
        )
        // Prima la spesa dell'utente, poi i trasferimenti, come nel piano: non conta l'ordine degli id
        db.transactionDao().insertLocal(tx("e2", 0, 12, conto = "c1", importo = 550, comment = "Panino\nAcqua").copy(groupId = "G"))
        db.transactionDao().insertLocal(
            tx("e1", 0, 12, type = 4, conto = "c1", dest = "p1", importo = 500, comment = "Spritz").copy(groupId = "G", syncStatus = SyncStatus.PENDING),
        )
        db.transactionDao().insertLocal(tx("c", 0, 9, conto = "c1"))
        val d = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.detail("e2").first { it != null && it.receipt.size == 2 } } } as TxDetail
        assertEquals(listOf("e2", "e1"), d.receipt.map { it.tx.localId })
        assertEquals(listOf(RowStatus.OK, RowStatus.PENDING), d.receipt.map { it.status })
        assertEquals("Carta → Nicola", d.receipt[1].subtitle)
        val sola = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.detail("c").first { it != null } } } as TxDetail
        assertTrue(sola.receipt.isEmpty())
    }

    private fun conFoto(vararg ids: String) =
        ids.joinToString(",", "[", "]") { "{\"pictureId\":\"$it\",\"originalUrl\":\"http://s/pictures/$it.jpg?token=x\"}" }

    @Test
    fun dettaglioConPercorsi() = runBlocking {
        db.transactionDao().insertLocal(tx("a", 1, 9).copy(remoteId = "77", pictures = conFoto("5", "6")))
        db.cachedImageDao().upsert(CachedImageEntity("pictures/5.jpg", ImageKind.PICTURE, "77", 10, 100, 1))
        val d = withContext(Dispatchers.Default) {
            withTimeout(5_000) { vm.detail("a").first { it != null && it.pictures.first().missing == null } }
        }!!
        assertEquals(listOf("pictures/5.jpg", "pictures/6.jpg"), d.pictures.map { it.path })
        assertNull(d.pictures[0].missing)
        // Niente riga e niente sessione: serve l'accesso
        assertEquals(PictureMissing.NO_SESSION, d.pictures[1].missing)
    }

    @Test
    fun fotoFuoriFinestraSiScaricaConSessione() = runBlocking {
        val chieste = java.util.concurrent.CopyOnWriteArrayList<PictureRef>()
        val vm2 = TransactionsViewModel(
            db, LocalWriter(db = { db }, clock = { 777 }), clock = { ADESSO * 1000 },
            session = MutableStateFlow(SessionStatus.Valid("u", "n", 1)), retentionDays = { 30 },
            fetchPicture = { chieste += it; true },
        ).also { altri += it }
        db.transactionDao().insertLocal(tx("a", 100, 9).copy(remoteId = "77", pictures = conFoto("5")))
        val d = withContext(Dispatchers.Default) { withTimeout(5_000) { vm2.detail("a").first { it != null } } }!!
        assertEquals(PictureMissing.OUT_OF_WINDOW, d.pictures.single().missing)
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (chieste.isEmpty()) kotlinx.coroutines.delay(10) } }
        assertEquals("pictures/5.jpg", chieste.single().path)
        assertEquals("77", chieste.single().transactionRemoteId)
    }

    @Test
    fun eliminaSincronizzataMetteInCoda() = runBlocking {
        db.transactionDao().insertLocal(tx("a", 1, 9).copy(remoteId = "77"))
        righe { it.isNotEmpty() }
        vm.delete("a")
        // La riga resta, nascosta da Movimenti, in attesa del server
        righe { it.isEmpty() }
        val riga = db.transactionDao().byLocalId("a")!!
        assertEquals(LocalChange.DELETE, riga.localChange)
        assertEquals(OutboxOp.DELETE_TRANSACTION, db.outboxDao().byEntity("a")!!.op)
        assertEquals(1, richieste)
    }

    @Test
    fun annullaLEliminazioneRimetteLaRiga() = runBlocking {
        db.transactionDao().insertLocal(tx("a", 1, 9).copy(remoteId = "77"))
        righe { it.isNotEmpty() }
        vm.delete("a")
        righe { it.isEmpty() }
        richieste = 0
        // Se il server rifiuta l'eliminazione la riga torna visibile: Annulla la rimette a posto
        db.outboxDao().byEntity("a")!!.let { db.outboxDao().update(it.copy(status = OutboxStatus.FAILED, lastError = "no")) }
        db.transactionDao().save(db.transactionDao().byLocalId("a")!!.copy(syncStatus = SyncStatus.FAILED))
        val riga = righe { it.isNotEmpty() }.single()
        assertEquals(LocalChange.DELETE, riga.pendingChange)
        vm.revert("a")
        righe { r -> r.singleOrNull()?.pendingChange == null && r.isNotEmpty() }
        assertNull(db.outboxDao().byEntity("a"))
        // Nessun invio da fare: un download riporta la versione del server
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (scaricamenti == 0) kotlinx.coroutines.delay(10) } }
        assertEquals(0, richieste)
    }

    @Test
    fun eliminaTogliLaSpesaInErrore() = runBlocking {
        semina(OutboxStatus.FAILED, "x")
        righe { it.isNotEmpty() }
        vm.delete("a")
        righe { it.isEmpty() }
        assertNull(db.outboxDao().byEntity("a"))
    }

    @Test
    fun modificaInCodaResteModificabile() = runBlocking {
        // Una modifica non ha mai un esito sconosciuto: la rilettura prima dell'invio la rende ripetibile
        db.withTransaction {
            db.transactionDao().insertLocal(
                tx("a", 1, 9).copy(remoteId = "77", localChange = LocalChange.MODIFY, syncStatus = SyncStatus.PENDING),
            )
            db.outboxDao().insert(
                it.finanze.app.data.local.OutboxEntity(
                    op = OutboxOp.MODIFY_TRANSACTION, entityId = "a", status = OutboxStatus.PENDING,
                    ambiguousSince = 5, createdAt = 1, updatedAt = 1,
                ),
            )
            // Una creazione con esito sconosciuto: quando si vede, la coda è stata letta
            db.transactionDao().insertLocal(tx("b", 2, 9).copy(syncStatus = SyncStatus.PENDING))
            db.outboxDao().insert(
                it.finanze.app.data.local.OutboxEntity(
                    op = OutboxOp.CREATE_TRANSACTION, entityId = "b", status = OutboxStatus.PENDING,
                    ambiguousSince = 5, createdAt = 1, updatedAt = 1,
                ),
            )
        }
        val riga = righe { r -> r.any { it.tx.localId == "b" && it.maybeOnServer } }.single { it.tx.localId == "a" }
        assertFalse(riga.maybeOnServer)
        assertTrue(riga.canEdit)
    }

    @Test
    fun dettaglioConDateRelative() = runBlocking {
        val writer = LocalWriter(db = { db }, clock = { 777 })
        val vmOggi = TransactionsViewModel(db, writer, clock = { ADESSO * 1000 }).also { altri += it }
        db.transactionDao().insertLocal(tx("a", 0, 9))
        db.transactionDao().insertLocal(tx("b", 1, 20))
        db.transactionDao().insertLocal(tx("c", 30, 21))
        db.transactionDao().insertLocal(tx("d", 400, 8))
        suspend fun quando(id: String) =
            withContext(Dispatchers.Default) { withTimeout(5_000) { vmOggi.detail(id).first { it != null } } }!!.whenText
        assertEquals("Oggi, 09:00", quando("a"))
        assertEquals("Ieri, 20:00", quando("b"))
        assertEquals("1 nov, 21:00", quando("c"))
        assertEquals("27 ott 2025, 08:00", quando("d"))
    }

    @Test
    fun annullaLaModificaChiedeUnDownloadSubito() = runBlocking {
        db.withTransaction {
            db.transactionDao().insertLocal(
                tx("a", 1, 9).copy(remoteId = "77", localChange = LocalChange.MODIFY, syncStatus = SyncStatus.PENDING, baseHash = "h"),
            )
            db.outboxDao().insert(
                it.finanze.app.data.local.OutboxEntity(
                    op = OutboxOp.MODIFY_TRANSACTION, entityId = "a", status = OutboxStatus.PENDING, createdAt = 1, updatedAt = 1,
                ),
            )
        }
        righe { r -> r.singleOrNull()?.pendingChange == LocalChange.MODIFY }
        vm.revert("a")
        righe { r -> r.singleOrNull()?.pendingChange == null && r.isNotEmpty() }
        assertNull(db.outboxDao().byEntity("a"))
        // Il download forzato riporta subito la versione del server
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (scaricamenti == 0) kotlinx.coroutines.delay(10) } }
        assertEquals(1, scaricamenti)
    }

    @Test
    fun eliminazioneRifiutataMostraUnMessaggio() = runBlocking {
        db.withTransaction {
            db.transactionDao().insertLocal(tx("a", 1, 9).copy(remoteId = "77", syncStatus = SyncStatus.CONFLICT, localChange = LocalChange.MODIFY))
            db.outboxDao().insert(
                it.finanze.app.data.local.OutboxEntity(
                    op = OutboxOp.MODIFY_TRANSACTION, entityId = "a", status = OutboxStatus.CONFLICT, createdAt = 1, updatedAt = 1,
                ),
            )
        }
        righe { it.isNotEmpty() }
        vm.delete("a")
        val testo = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.message.first { it != null } } }
        assertEquals("In conflitto con il server: prima va risolto", testo)
        assertEquals(0, richieste)
        vm.messageShown()
        assertNull(vm.message.value)
    }

    @Test
    fun annullaSenzaModificaMostraUnMessaggio() = runBlocking {
        db.transactionDao().insertLocal(tx("a", 1, 9).copy(remoteId = "77"))
        righe { it.isNotEmpty() }
        vm.revert("a")
        val testo = withContext(Dispatchers.Default) { withTimeout(5_000) { vm.message.first { it != null } } }
        assertEquals("Non c'è niente da annullare adesso: riprova tra poco", testo)
        assertEquals(0, scaricamenti)
    }
}
