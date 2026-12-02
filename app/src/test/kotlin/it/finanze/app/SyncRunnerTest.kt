package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.FakeServer.Behaviour
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.PushSync
import it.finanze.app.sync.SyncRunner
import it.finanze.app.sync.SyncState
import it.finanze.ezb.EzbException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Un giro di sincronizzazione: prima l'invio della coda, poi il download se serve, uno alla volta
@RunWith(AndroidJUnit4::class)
class SyncRunnerTest {

    private lateinit var db: FinanzeDatabase
    private val now = 1_796_047_500L
    private val server = FakeServer(now)
    private var nextId = 0

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
    }

    @After
    fun chiudi() = db.close()

    private fun runner(
        gate: Mutex = Mutex(),
        state: MutableStateFlow<SyncState> = MutableStateFlow(SyncState.Idle),
    ) = SyncRunner(
        push = PushSync(db, server, server, clock = { now }, holdSeconds = { 0L }),
        pull = PullSync(db, server, clock = { now }, newId = { "srv-${nextId++}" }),
        db = db,
        clock = { now },
        gate = gate,
        sharedState = state,
    )

    private val spesa = NewTransaction(
        type = 3, categoryId = "5", sourceAccountId = "2", destinationAccountId = null,
        amountCents = 1250, tagIds = emptyList(), comment = "caffè", time = 1_796_040_000, utcOffsetMinutes = 60,
    )

    private suspend fun inCoda() = LocalWriter(db = { db }, clock = { now }).save(spesa)!!

    @Test
    fun primaInvioPoiDownload() = runBlocking {
        val id = inCoda()

        assertEquals(SyncState.Done(now), runner().run(force = true))

        assertEquals(1, server.transactions.size)
        assertEquals(1, server.listCalls)
        val righe = db.transactionDao().since(0)
        assertEquals(1, righe.size)
        assertEquals(id, righe.single().localId)
        assertEquals(SyncStatus.SYNCED, righe.single().syncStatus)
    }

    @Test
    fun tokenRevocatoNienteDownload() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Unauthorized()) }
        inCoda()
        val runner = runner()

        val esito = runner.run(force = true)

        assertTrue(esito is SyncState.TokenInvalid)
        assertEquals(esito, runner.state.value)
        assertEquals(0, server.listCalls)
    }

    @Test
    fun soloInvioSeDatiFreschi() = runBlocking {
        db.metadataDao().put(PullSync.KEY_LAST_PULL, (now - 10).toString())
        inCoda()

        assertEquals(SyncState.Done(now), runner().run(force = false))

        assertEquals(1, server.addCalls)
        assertEquals(0, server.listCalls)
    }

    @Test
    fun dueRichiesteNonSiSovrappongono() = runBlocking {
        val via = CompletableDeferred<Behaviour>()
        server.onAdd = { via.await() }
        inCoda()
        val runner = runner()

        val primo = async { runner.run(force = true) }
        val secondo = async { runner.run(force = true) }
        withTimeout(5_000) { while (server.addCalls == 0) delay(10) }
        delay(200) // tempo per il secondo giro di partire, se potesse
        via.complete(Behaviour.Ok)
        primo.await()
        secondo.await()

        assertEquals(1, server.maxActiveCalls)
        assertEquals(1, server.addCalls)
        assertEquals(1, server.transactions.size)
    }

    @Test
    fun dueRunnerConLoStessoLucchettoNonSiSovrappongono() = runBlocking {
        val via = CompletableDeferred<Behaviour>()
        server.onAdd = { via.await() }
        inCoda()
        val gate = Mutex()
        val stato = MutableStateFlow<SyncState>(SyncState.Idle)
        val vecchio = runner(gate, stato)
        val nuovo = runner(gate, stato) // come dopo un cambio di token

        val primo = async { vecchio.run(force = true) }
        withTimeout(5_000) { while (server.addCalls == 0) delay(10) }
        val secondo = async { nuovo.run(force = true) }
        delay(200) // tempo per il secondo giro di partire, se potesse
        via.complete(Behaviour.Ok)
        primo.await()
        secondo.await()

        assertEquals(1, server.maxActiveCalls)
        assertEquals(1, server.addCalls)
        assertEquals(1, server.transactions.size)
        assertEquals(SyncState.Done(now), nuovo.state.value)
    }

    @Test
    fun ultimoErroreSparisceConLaSpesaEliminata() = runBlocking {
        server.onAdd = { Behaviour.Throw(EzbException.Api(200001, "rifiutata", 400)) }
        val id = inCoda()
        runner().run(force = true)
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
        runner().run(force = true)
        // Finché la spesa in errore c'è, l'errore resta
        assertNotNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))

        assertTrue(LocalWriter(db = { db }, clock = { now }).discard(id))
        runner().run(force = true)

        assertNull(db.metadataDao().get(MetaKeys.LAST_PUSH_ERROR))
    }

    @Test
    fun giroAnnullatoNonRestaInCorso() = runBlocking {
        server.onAdd = { awaitCancellation() }
        inCoda()
        val runner = runner()

        val giro = launch { runner.run(force = true) }
        withTimeout(5_000) { while (server.addCalls == 0) delay(10) }
        assertEquals(SyncState.Running, runner.state.value)
        giro.cancelAndJoin()

        assertEquals(SyncState.Idle, runner.state.value)
    }
}
