package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftQueue
import it.finanze.app.draft.DraftRepository
import it.finanze.app.draft.OpenDrafts
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.DraftEngine
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineLine
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.OllamaException
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.images.ImageCrypto
import it.finanze.app.images.ImageStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

// Bozze in attesa del PC: la più vecchia per prima, una alla volta, solo ad app sbloccata
@RunWith(AndroidJUnit4::class)
class DraftQueueTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: FinanzeDatabase
    private lateinit var images: ImageStore
    private lateinit var repo: DraftRepository
    private var adesso = 1_000L
    private var aperto: FinanzeDatabase? = null
    private val open = OpenDrafts()

    private val catalog = Catalog(
        categories = listOf(Named("5", "Bar e caffè")),
        accounts = listOf(Named("2", "Contanti")),
        people = emptyList(),
        places = listOf(Named("31", "Bar Centrale")),
        tags = emptyList(),
        defaultAccountId = "2",
    )
    private val output = EngineOutput(
        place = "Bar Centrale", categoryId = "5", accountId = "2",
        lines = listOf(EngineLine("Panino", 450), EngineLine("Acqua", 100)),
    )

    /** Motore finto: registra frase, foto e ora di ogni giro e poi fa [script]. */
    private inner class FakeEngine(val script: suspend kotlinx.coroutines.flow.FlowCollector<EngineEvent>.() -> Unit) : DraftEngine {
        override val name = "PC di casa"
        val runs = mutableListOf<Triple<String, ByteArray?, Long>>()
        override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
            runs += Triple(phrase, photo, now)
            script()
        }
    }

    private fun riuscito() = FakeEngine { emit(EngineEvent.Done(output)) }

    private fun queue(engine: DraftEngine) = DraftQueue(
        db = { aperto },
        images = images,
        engine = { engine },
        catalog = { catalog },
        open = open,
        clock = { adesso },
    )

    private fun vuota(id: String, photo: String? = null) = Draft(
        id = id, place = null, placeTagId = null, time = null, receiptTotalCents = null, lines = emptyList(),
        categoryId = null, accountId = "2", tagIds = emptyList(), uncertain = setOf(DraftField.PLACE), photoPath = photo,
    )

    /** Due bozze in attesa: D1 iniziata alle 100, D2 alle 200 ma salvata prima. */
    private suspend fun dueInAttesa() {
        val foto = repo.savePhoto("D1", byteArrayOf(4, 5))
        adesso = 2_000
        repo.save(vuota("D2"), "acqua", complete = false, waiting = true, startedAt = 200)
        adesso = 3_000
        repo.save(vuota("D1", foto), "panino", complete = false, waiting = true, startedAt = 100)
    }

    @Before
    fun setUp() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
        aperto = db
        images = ImageStore(tmp.newFolder()).apply { open(ImageCrypto(ByteArray(32) { 7 })) }
        repo = DraftRepository(db = { db }, images = images, clock = { adesso })
    }

    @After
    fun tearDown() = db.close()

    @Test
    fun riprovaLaPiuVecchia() = runBlocking {
        dueInAttesa()
        val engine = riuscito()

        assertEquals(DraftQueue.Outcome.DONE, queue(engine).retryNext())

        assertEquals("panino", engine.runs.single().first)
        assertArrayEquals(byteArrayOf(4, 5), engine.runs.single().second)
        assertTrue(repo.load("D2")!!.waiting)
        assertFalse(repo.load("D1")!!.waiting)
    }

    @Test
    fun riuscitaDiventaCompleta() = runBlocking {
        dueInAttesa()
        val engine = riuscito()

        queue(engine).retryAll()

        assertEquals(listOf("panino", "acqua"), engine.runs.map { it.first })
        // L'ora della bozza è quella in cui è stata iniziata, non quella del nuovo tentativo
        assertEquals(listOf(100L, 200L), engine.runs.map { it.third })
        val d1 = repo.load("D1")!!
        assertTrue(d1.complete)
        assertFalse(d1.waiting)
        assertEquals("panino", d1.phrase)
        assertEquals(listOf("Panino", "Acqua"), d1.draft.lines.map { it.text })
        assertEquals("Bar Centrale", d1.draft.place)
        assertEquals("drafts/D1.jpg", d1.draft.photoPath)
        assertTrue(repo.waitingNow().isEmpty())
    }

    @Test
    fun ancoraIrraggiungibileRestaInAttesa() = runBlocking {
        dueInAttesa()
        val engine = FakeEngine { throw PcUnreachable() }

        queue(engine).retryAll()

        // Il PC è giù: ci si ferma alla prima, che resta in attesa
        assertEquals(1, engine.runs.size)
        assertEquals(listOf("D1", "D2"), repo.waitingNow().map { it.draft.id })
        assertFalse(repo.load("D1")!!.complete)
    }

    @Test
    fun erroreVeroLasciaLaBozzaDaRiprendere() = runBlocking {
        dueInAttesa()

        assertEquals(DraftQueue.Outcome.FAILED, queue(FakeEngine { throw OllamaException("modello assente") }).retryNext())

        val d1 = repo.load("D1")!!
        assertFalse(d1.waiting)
        assertFalse(d1.complete)
        assertEquals("panino", d1.phrase)
    }

    @Test
    fun saltaQuellaAperta() = runBlocking {
        dueInAttesa()
        open.add("D1")
        val engine = riuscito()

        queue(engine).retryNext()

        assertEquals("acqua", engine.runs.single().first)
        assertTrue(repo.load("D1")!!.waiting)
    }

    @Test
    fun tutteLeBozzeInSospesoRestanoRaggiungibili() = runBlocking {
        // Una bozza già in sospeso, poi due bozze in attesa che la coda completa
        adesso = 500
        repo.save(vuota("D0"), "vecchia", complete = true, startedAt = 50)
        dueInAttesa()

        queue(riuscito()).retryAll()

        val inSospeso = repo.pendingDrafts().first()
        assertEquals(setOf("D0", "D1", "D2"), inSospeso.map { it.id }.toSet())
        assertEquals(3, inSospeso.size)
        // La più recente per prima: è quella della scheda in Inserisci
        assertEquals(inSospeso.first().id, repo.pending().first()!!.id)
    }

    @Test
    fun erroreDelDatabaseNonFermaIlGiro() = runBlocking {
        // Il database si chiude a metà (blocco): il giro finisce senza eccezioni e il prossimo riparte
        var rotto = true
        val engine = riuscito()
        val queue = DraftQueue(
            db = { if (rotto) throw IllegalStateException("database chiuso") else db },
            images = images,
            engine = { engine },
            catalog = { catalog },
            open = open,
            clock = { adesso },
        )

        queue.retryAll()
        assertEquals(DraftQueue.Outcome.NONE, queue.retryNext())

        rotto = false
        dueInAttesa()
        queue.retryAll()
        assertTrue(repo.waitingNow().isEmpty())
    }

    @Test
    fun bloccataNonFaNulla() = runBlocking {
        dueInAttesa()
        aperto = null
        val engine = riuscito()

        assertEquals(DraftQueue.Outcome.NONE, queue(engine).retryNext())
        queue(engine).retryAll()

        assertTrue(engine.runs.isEmpty())
        assertEquals(2, repo.waitingNow().size)
    }
}
