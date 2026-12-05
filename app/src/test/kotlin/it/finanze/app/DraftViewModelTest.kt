package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.draft.DraftRepository
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.DraftEngine
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineLine
import it.finanze.app.draft.engine.EngineOffline
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.EnginePerson
import it.finanze.app.draft.engine.GeminiException
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.OllamaException
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.draft.engine.toDraft
import it.finanze.app.images.ImageCrypto
import it.finanze.app.images.ImageStore
import it.finanze.app.ui.draft.DraftPhase
import it.finanze.app.ui.draft.DraftUi
import it.finanze.app.ui.draft.DraftViewModel
import it.finanze.app.ui.draft.confirmEnabled
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

// Sessione della bozza: eventi del motore in stato, bozza salvata e ripresa dopo il blocco, conferma e annullo
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class DraftViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private lateinit var db: FinanzeDatabase
    private lateinit var images: ImageStore
    private lateinit var repo: DraftRepository
    private val vms = mutableListOf<DraftViewModel>()

    private val adesso = ZonedDateTime.of(2026, 12, 5, 12, 0, 0, 0, ZoneId.of("Europe/Rome")).toEpochSecond() * 1000
    private val foto = byteArrayOf(1, 2, 3)

    private val catalog = Catalog(
        categories = listOf(Named("5", "Bar e caffè")),
        accounts = listOf(Named("2", "Contanti")),
        people = emptyList(),
        places = listOf(Named("31", "Bar Centrale")),
        tags = listOf(Named("9", "Lavoro")),
        defaultAccountId = "2",
    )

    private val panino = EngineLine("Panino", 450)
    private val acqua = EngineLine("Acqua", 100)
    private val spritz = EngineLine("Spritz", 500, role = "OF_PERSON", people = listOf(EnginePerson(name = "Nicola")))
    private val output = EngineOutput(
        place = "Bar Centrale", placeTagId = "31", receiptTotalCents = 1050,
        lines = listOf(panino, acqua, spritz), categoryId = "5", accountId = "2", tagIds = listOf("9"),
    )

    private fun parsed(l: EngineLine) =
        EngineEvent.LineParsed(EngineOutput(lines = listOf(l)).toDraft(catalog, "", null, adesso).lines.single())

    /** Lo stato dell'ultimo ViewModel creato dopo ogni evento del motore, senza i salti di uno StateFlow. */
    private val stati = mutableListOf<DraftUi>()
    private var osservato: DraftViewModel? = null

    private fun diario() = stati.flatMap { s -> s.diary.map { it.text } }.distinct()

    /** Motore finto: ogni giro registra la foto ricevuta e recita [script]; dopo ogni evento si guarda lo stato. */
    private inner class FakeEngine(override val name: String, val script: suspend FlowCollector<EngineEvent>.() -> Unit) : DraftEngine {
        val photos = mutableListOf<ByteArray?>()
        override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
            photos += photo
            val out = this
            FlowCollector<EngineEvent> { e ->
                out.emit(e)
                osservato?.let { stati += it.ui.value }
            }.script()
        }
    }

    /** Lettura dello scontrino, tre righe capite una alla volta, poi il risultato. */
    private suspend fun FlowCollector<EngineEvent>.completo() {
        emit(EngineEvent.Diary("Leggo lo scontrino"))
        listOf("PANINO 4,50", "ACQUA 1,00", "SPRITZ 5,00").forEachIndexed { i, t -> emit(EngineEvent.LineRead(i, OcrLine(t, null))) }
        emit(EngineEvent.Progress(20))
        emit(EngineEvent.Diary("Preparo il modello"))
        emit(EngineEvent.Progress(25))
        emit(EngineEvent.Diary("Interpreto le righe"))
        emit(parsed(panino))
        emit(EngineEvent.Progress(50))
        emit(EngineEvent.Diary("Ho capito Acqua"))
        emit(parsed(acqua))
        emit(EngineEvent.Progress(70))
        emit(EngineEvent.Diary("Ho capito Spritz"))
        emit(parsed(spritz))
        emit(EngineEvent.Progress(100))
        emit(EngineEvent.Done(output))
    }

    private fun telefono() = FakeEngine("Telefono") { completo() }

    private fun vm(
        engine: DraftEngine,
        fallback: DraftEngine = engine,
        cat: suspend () -> Catalog = { catalog },
        ids: () -> String = { "D1" },
        writerDb: () -> FinanzeDatabase? = { db },
    ) = DraftViewModel(
        engineFor = { engine },
        fallback = fallback,
        catalog = cat,
        repo = repo,
        writer = LocalWriter(db = writerDb, clock = { adesso / 1000 }),
        clock = { adesso },
        newId = ids,
    ).also {
        vms += it
        osservato = it
    }

    private suspend fun DraftViewModel.until(test: (DraftUi) -> Boolean): DraftUi =
        withContext(Dispatchers.Default) { withTimeout(5_000) { ui.first(test) } }

    private suspend fun <T> Flow<T>.until(test: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(test) } }

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
        images = ImageStore(tmp.newFolder()).apply { open(ImageCrypto(ByteArray(32) { 7 })) }
        repo = DraftRepository(db = { db }, images = images, clock = { adesso })
    }

    @After
    fun tearDown() = chiudiViewModelEDatabase(vms, db)

    @Test
    fun eventiDiventanoStato() = runTest {
        val vm = vm(telefono())

        vm.start(foto, "")
        val fine = vm.until { it.phase == DraftPhase.Ready }
        stati += fine

        assertTrue(stati.all { it.diary.size <= 3 })
        val percentuali = stati.map { it.percent }
        assertEquals(percentuali.sorted(), percentuali)
        assertEquals(100, fine.percent)
        assertTrue(stati.any { it.phase == DraftPhase.Reading })
        assertTrue(stati.any { it.phase == DraftPhase.Thinking })
        // Al massimo una riga in corso, l'ultima; alla fine tutte fatte
        assertTrue(stati.filter { it.diary.isNotEmpty() && it.phase != DraftPhase.Ready }.all { s -> s.diary.dropLast(1).none { it.running } && s.diary.last().running })
        assertEquals(listOf("Interpreto le righe", "Ho capito Acqua", "Ho capito Spritz"), fine.diary.map { it.text })
        assertTrue(fine.diary.none { it.running })
        assertEquals(listOf("PANINO 4,50", "ACQUA 1,00", "SPRITZ 5,00"), fine.ocrLines.map { it.text })
        assertEquals(setOf(0, 1, 2), fine.lit)
        assertEquals(listOf("Panino", "Acqua", "Spritz"), fine.lines.map { it.text })
        assertEquals(1050L, fine.plan!!.outOfPocketCents)
        assertEquals("Bar Centrale", fine.draft!!.place)
        assertEquals("drafts/D1.jpg", fine.draft!!.photoPath)
        assertArrayEquals(foto, images.read("drafts/D1.jpg"))
    }

    @Test
    fun ilRisultatoFinaleSostituisceLeRighe() = runTest {
        // Il modello capisce una riga sbagliata, poi il ripiego dà il risultato buono
        val engine = FakeEngine("Telefono") {
            emit(parsed(EngineLine("Pnaino", 9999)))
            emit(EngineEvent.Done(output))
        }
        val fine = vm(engine).apply { start(null, "panino acqua spritz") }.until { it.phase == DraftPhase.Ready }

        assertEquals(listOf("Panino", "Acqua", "Spritz"), fine.lines.map { it.text })
        assertEquals(listOf("Panino", "Acqua", "Spritz"), repo.pending().until { it?.lines?.size == 3 }!!.lines.map { it.text })
    }

    @Test
    fun bozzaSopravviveAlBlocco() = runTest {
        val mai = CompletableDeferred<Unit>()
        val interrotto = FakeEngine("Telefono") {
            emit(EngineEvent.LineRead(0, OcrLine("PANINO 4,50", null)))
            emit(parsed(panino))
            mai.await()
        }
        val primo = vm(interrotto)
        primo.start(foto, "con Nicola")
        primo.until { it.lines.size == 1 }
        assertEquals(listOf("Panino"), repo.pending().until { it?.lines?.isNotEmpty() == true }!!.lines.map { it.text })

        // Blocco: la sessione svuota i ViewModel, l'analisi si ferma
        primo.viewModelScope.coroutineContext[Job]!!.cancelAndJoin()

        val engine = telefono()
        val secondo = vm(engine)
        val bozza = repo.pending().first()!!
        assertEquals("D1", bozza.id)
        secondo.resume(bozza.id)
        val fine = secondo.until { it.phase == DraftPhase.Ready }

        assertEquals(listOf("Panino", "Acqua", "Spritz"), fine.lines.map { it.text })
        assertArrayEquals(foto, engine.photos.single())
        assertEquals(3, repo.pending().until { it?.lines?.size == 3 }!!.lines.size)

        // Bozza già completa: la ripresa la mostra senza rifare l'analisi
        val terzo = vm(engine)
        terzo.resume("D1")
        assertEquals(3, terzo.until { it.phase == DraftPhase.Ready }.lines.size)
        assertEquals(1, engine.photos.size)
    }

    @Test
    fun bozzaSalvataPrimaDellaPrimaRiga() = runTest {
        // Il motore non dice nulla (OCR, modello che si carica, PC che pensa) e l'app si blocca
        val mai = CompletableDeferred<Unit>()
        val muto = FakeEngine("PC di casa") { mai.await() }
        val primo = vm(muto)
        primo.start(foto, "con Nicola")
        assertEquals("D1", repo.pending().until { it != null }!!.id)

        primo.viewModelScope.coroutineContext[Job]!!.cancelAndJoin()

        val salvata = repo.load("D1")!!
        assertEquals("con Nicola", salvata.phrase)
        assertEquals(false, salvata.complete)
        assertEquals(false, salvata.waiting)
        assertEquals(adesso, salvata.startedAt)
        assertEquals("drafts/D1.jpg", salvata.draft.photoPath)
        assertArrayEquals(foto, images.read("drafts/D1.jpg"))

        // Si riprende dall'inizio, con la foto e la frase
        val engine = telefono()
        val fine = vm(engine).apply { resume("D1") }.until { it.phase == DraftPhase.Ready && it.draft != null }
        assertEquals(3, fine.lines.size)
        assertArrayEquals(foto, engine.photos.single())
    }

    @Test
    fun confermaSenzaCategoriaChiedeLaCategoria() = runTest {
        db.seedReceipt()
        val senza = FakeEngine("Regole") { emit(EngineEvent.Done(output.copy(categoryId = null))) }
        val vm = vm(senza)
        vm.start(null, "")
        vm.until { it.phase == DraftPhase.Ready && it.draft != null }

        assertNull(vm.confirm())

        val ui = vm.ui.value
        assertEquals("Scegli la categoria", ui.notice)
        assertTrue(ui.askCategory)
        assertNotNull(ui.draft)
        assertTrue(confirmEnabled(ui))
        assertEquals(0, db.transactionDao().count())

        // Scelta la categoria in Modifica, l'avviso sparisce e la conferma va
        vm.edit { it.copy(categoryId = "5") }
        assertNull(vm.ui.value.notice)
        assertEquals(false, vm.ui.value.askCategory)
        assertNotNull(vm.confirm())
    }

    @Test
    fun erroreImprevistoNellaConfermaLasciaLaBozza() = runTest {
        val vm = vm(telefono(), writerDb = { throw RuntimeException("disco pieno") })
        vm.start(null, "")
        vm.until { it.phase == DraftPhase.Ready && it.draft != null }

        assertNull(vm.confirm())

        assertEquals("Non è stato possibile salvare la bozza: riprova", vm.ui.value.notice)
        assertNotNull(vm.ui.value.draft)
    }

    @Test
    fun startOnceAvviaUnaSolaVolta() = runTest {
        val engine = telefono()
        val vm = vm(engine)
        vm.startOnce(foto, "con Nicola")
        vm.until { it.phase == DraftPhase.Ready }
        // Rotazione: la pagina riparte, ma l'analisi non si rifa
        vm.startOnce(foto, "con Nicola")
        assertEquals(1, engine.photos.size)
        assertEquals(DraftPhase.Ready, vm.ui.value.phase)
    }

    @Test
    fun ilBloccoSvuotaIlViewModelVeroEChiudeLaPagina() = runTest {
        val mai = CompletableDeferred<Unit>()
        val interrotto = FakeEngine("Telefono") {
            emit(EngineEvent.LineRead(0, OcrLine("PANINO 4,50", null)))
            emit(parsed(panino))
            mai.await()
        }
        val hooks = it.finanze.app.SessionHooks(Dispatchers.Unconfined)
        val stato = it.finanze.app.ui.shell.ShellState(hooks)
        val store = stato.storeFor(it.finanze.app.ui.shell.ShellState.PAGINA, Any())
        val vm = androidx.lifecycle.ViewModelProvider.create(
            store,
            viewModelFactory { initializer { vm(interrotto) } },
        )[DraftViewModel::class]
        stato.overlay = it.finanze.app.ui.shell.Overlay.Draft(it.finanze.app.ui.draft.DraftStart(foto, "con Nicola"))
        vm.startOnce(foto, "con Nicola")
        vm.until { it.lines.size == 1 }
        repo.pending().until { it?.lines?.isNotEmpty() == true }

        hooks.beforeClose()

        assertNull(stato.overlay)
        assertEquals(false, vm.viewModelScope.coroutineContext[Job]!!.isActive)
        // La bozza resta: alla prossima apertura ricompare fra quelle da riprendere
        assertEquals(listOf("Panino"), repo.pending().until { it?.lines?.isNotEmpty() == true }!!.lines.map { it.text })
    }

    @Test
    fun cambioRuoloRicalcola() = runTest {
        val vm = vm(telefono())
        vm.start(null, "")
        val prima = vm.until { it.phase == DraftPhase.Ready }.plan!!
        assertEquals(listOf("Nicola"), prima.newPeople)

        vm.setRole(2, LineRole.MINE, emptyList(), emptyList(), null)

        val dopo = vm.ui.value
        assertEquals(prima.outOfPocketCents, dopo.plan!!.outOfPocketCents)
        assertTrue(dopo.plan!!.people.isEmpty())
        assertTrue(dopo.plan!!.newPeople.isEmpty())
        assertEquals(LineRole.MINE, dopo.lines[2].role)
        assertTrue(dopo.lines[2].people.isEmpty())
        repo.pending().until { it?.lines?.getOrNull(2)?.role == LineRole.MINE }
    }

    @Test
    fun confermaScriveEPulisce() = runTest {
        db.seedReceipt()
        val vm = vm(telefono())
        vm.start(foto, "")
        vm.until { it.phase == DraftPhase.Ready }

        val groupId = vm.confirm()

        assertNotNull(groupId)
        val txs = db.transactionDao().inGroup(groupId!!)
        assertEquals(2, txs.size)
        assertTrue(txs.all { it.time == adesso / 1000 })
        assertNull(repo.pending().until { it == null })
        assertNull(vm.ui.value.draft)
        // La foto resta: aspetta il caricamento con la prima transazione
        assertNotNull(images.read("drafts/D1.jpg"))
    }

    @Test
    fun geminiOfflineUsaIlTelefono() = runTest {
        val gemini = FakeEngine("Gemini") {
            emit(EngineEvent.Diary("Analisi con Gemini"))
            throw EngineOffline()
        }
        val vm = vm(gemini, fallback = telefono())

        vm.start(foto, "")
        val fine = vm.until { it.phase == DraftPhase.Ready }

        assertEquals(listOf("Panino", "Acqua", "Spritz"), fine.lines.map { it.text })
        assertNull(fine.notice)
        assertEquals(listOf("Analisi con Gemini", "Senza rete: analisi sul telefono", "Leggo lo scontrino"), diario().take(3))
    }

    @Test
    fun geminiNonDisponibileUsaIlTelefono() = runTest {
        val gemini = FakeEngine("Gemini") { throw GeminiException("Gemini ha risposto 500") }
        val vm = vm(gemini, fallback = telefono())

        vm.start(null, "")
        val fine = vm.until { it.phase == DraftPhase.Ready }

        assertEquals(3, fine.lines.size)
        assertEquals("Gemini non disponibile: analisi sul telefono", diario().first())
        assertTrue("Senza rete: analisi sul telefono" !in diario())
    }

    @Test
    fun annullaMentreParteScartaLaFoto() = runTest {
        // La foto è salvata, l'elenco non è ancora arrivato
        val elenco = CompletableDeferred<Catalog>()
        val vm = vm(telefono(), cat = { elenco.await() })
        vm.start(foto, "")
        withContext(Dispatchers.Default) { withTimeout(5_000) { while (images.read("drafts/D1.jpg") == null) delay(10) } }

        vm.cancel()

        withContext(Dispatchers.Default) { withTimeout(5_000) { while (images.read("drafts/D1.jpg") != null) delay(10) } }
        assertEquals(DraftUi(), vm.ui.value)
    }

    @Test
    fun nuovoInizioScartaLaBozzaPrecedente() = runTest {
        val mai = CompletableDeferred<Unit>()
        var giri = 0
        val engine = FakeEngine("Telefono") {
            if (++giri == 1) {
                emit(parsed(panino))
                mai.await()
            } else {
                completo()
            }
        }
        var n = 0
        val vm = vm(engine, ids = { "D${++n}" })
        vm.start(foto, "")
        repo.pending().until { it?.id == "D1" }

        vm.start(byteArrayOf(9), "")
        vm.until { it.phase == DraftPhase.Ready }

        assertEquals("D2", repo.pending().until { it?.lines?.size == 3 }!!.id)
        assertNull(repo.load("D1"))
        assertNull(images.read("drafts/D1.jpg"))
        assertArrayEquals(byteArrayOf(9), images.read("drafts/D2.jpg"))
    }

    @Test
    fun modificaDuranteLaConfermaIgnorataEConfermaUnaVolta() = runTest {
        db.seedReceipt()
        val vm = vm(telefono())
        vm.start(foto, "")
        vm.until { it.phase == DraftPhase.Ready }
        repo.pending().until { it?.lines?.size == 3 }

        val prima = async(Dispatchers.Main) { vm.confirm() }
        vm.setRole(2, LineRole.MINE, emptyList(), emptyList(), null)
        val seconda = vm.confirm()
        val groupId = prima.await()

        assertNotNull(groupId)
        assertNull(seconda)
        assertNull(vm.confirm())
        assertEquals(2, db.transactionDao().inGroup(groupId!!).size)
        assertNull(repo.load("D1"))
        assertNull(repo.pending().first())
        assertNull(vm.ui.value.draft)
    }

    @Test
    fun ilTelefonoRipartiDaZero() = runTest {
        val gemini = FakeEngine("Gemini") {
            emit(EngineEvent.Progress(60))
            throw EngineOffline()
        }
        vm(gemini, fallback = telefono()).apply { start(foto, "") }.until { it.phase == DraftPhase.Ready }

        assertEquals(60, stati.first().percent)
        val primoDelTelefono = stati.first { it.diary.lastOrNull()?.text == "Leggo lo scontrino" }
        assertEquals(0, primoDelTelefono.percent)
        assertTrue(primoDelTelefono.lines.isEmpty())
    }

    @Test
    fun elencoIlleggibileChiudeLAnalisi() = runTest {
        val rotto: suspend () -> Catalog = { throw IllegalStateException("database chiuso") }
        val fine = vm(telefono(), cat = rotto).apply { start(null, "") }.until { it.phase == DraftPhase.Ready }
        assertEquals("Analisi non riuscita", fine.notice)
        assertNull(fine.draft)

        // Anche riprendendo una bozza finita
        vm(telefono()).apply { start(null, "") }.until { it.phase == DraftPhase.Ready }
        repo.pending().until { it?.lines?.size == 3 }
        val ripresa = vm(telefono(), cat = rotto).apply { resume("D1") }.until { it.phase == DraftPhase.Ready }
        assertEquals("Analisi non riuscita", ripresa.notice)
    }

    @Test
    fun pcIrraggiungibileBozzaInAttesa() = runTest {
        val pc = FakeEngine("PC di casa") {
            emit(EngineEvent.Diary("Analisi sul PC di casa"))
            throw PcUnreachable()
        }
        val telefono = telefono()
        val vm = vm(pc, fallback = telefono)

        vm.start(foto, "con Nicola")
        val fine = vm.until { it.waiting }

        assertTrue(telefono.photos.isEmpty())
        assertNull(fine.draft)
        assertNull(fine.notice)
        assertEquals("PC di casa non raggiungibile: la bozza aspetta", fine.diary.last().text)
        val salvata = repo.waitingDrafts().until { it.isNotEmpty() }.single()
        assertEquals("D1", salvata.draft.id)
        assertEquals("con Nicola", salvata.phrase)
        assertEquals(false, salvata.complete)
        assertEquals(adesso, salvata.startedAt)
        assertEquals("drafts/D1.jpg", salvata.draft.photoPath)
        assertArrayEquals(foto, images.read("drafts/D1.jpg"))
        // In attesa non è "la bozza in sospeso": iniziarne una nuova non chiede di scartarla
        assertNull(repo.pending().first())
    }

    @Test
    fun erroreOllamaPassaAlTelefono() = runTest {
        val pc = FakeEngine("PC di casa") { throw OllamaException("modello assente") }
        val vm = vm(pc, fallback = telefono())

        vm.start(foto, "")
        val fine = vm.until { it.phase == DraftPhase.Ready }

        assertEquals(3, fine.lines.size)
        assertEquals(false, fine.waiting)
        assertEquals("PC di casa: modello assente; analisi sul telefono", diario().first())
        assertTrue(repo.waitingDrafts().first().isEmpty())
    }

    @Test
    fun nuovaBozzaNonCancellaQuelleInAttesa() = runTest {
        var giri = 0
        val pc = FakeEngine("PC di casa") { if (++giri == 1) throw PcUnreachable() else completo() }
        var n = 0
        val vm = vm(pc, fallback = telefono(), ids = { "D${++n}" })
        vm.start(foto, "prima")
        vm.until { it.waiting }
        repo.waitingDrafts().until { it.isNotEmpty() }

        vm.start(byteArrayOf(9), "seconda")
        vm.until { it.phase == DraftPhase.Ready && it.draft != null }

        assertEquals("D2", repo.pending().until { it?.lines?.size == 3 }!!.id)
        val attesa = repo.load("D1")!!
        assertTrue(attesa.waiting)
        assertEquals("prima", attesa.phrase)
        assertArrayEquals(foto, images.read("drafts/D1.jpg"))
    }

    @Test
    fun analizzaSulTelefonoDaInAttesa() = runTest {
        val pc = FakeEngine("PC di casa") { throw PcUnreachable() }
        val telefono = telefono()
        val vm = vm(pc, fallback = telefono)
        vm.start(foto, "")
        vm.until { it.waiting }
        repo.waitingDrafts().until { it.isNotEmpty() }

        vm.analyzeOnPhone()
        val fine = vm.until { it.phase == DraftPhase.Ready && it.draft != null }

        assertEquals(1, pc.photos.size)
        assertArrayEquals(foto, telefono.photos.single())
        assertEquals(3, fine.lines.size)
        val salvata = repo.pending().until { it?.lines?.size == 3 }!!
        assertEquals("D1", salvata.id)
        assertEquals(false, repo.load("D1")!!.waiting)
        assertTrue(repo.waitingDrafts().first().isEmpty())
    }

    @Test
    fun annullaScarta() = runTest {
        val mai = CompletableDeferred<Unit>()
        val engine = FakeEngine("Telefono") {
            emit(parsed(panino))
            mai.await()
        }
        val vm = vm(engine)
        vm.start(foto, "")
        vm.until { it.lines.size == 1 }
        repo.pending().until { it != null }

        vm.cancel()

        assertNull(repo.pending().until { it == null })
        assertNull(images.read("drafts/D1.jpg"))
        assertEquals(DraftUi(), vm.ui.value)
    }
}
