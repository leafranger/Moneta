package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.QuickEntry
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.insert.InsertEvent
import it.finanze.app.ui.insert.InsertUi
import it.finanze.app.ui.insert.InsertInput
import it.finanze.app.ui.insert.InsertViewModel
import it.finanze.app.ui.insert.monthChangeText
import it.finanze.app.ui.insert.statusText
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Inserisci: un tocco su un'abituale salva subito, i totali seguono il giorno e il mese di Roma
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class InsertViewModelTest {

    private val roma = ZoneId.of("Europe/Rome")
    private lateinit var db: FinanzeDatabase
    private lateinit var prefs: UserPrefs
    private val vms = mutableListOf<InsertViewModel>()

    /** Orologio dei test, in millisecondi. */
    private var adesso = ms(2026, 11, 30, 9, 0)

    private fun ms(y: Int, m: Int, d: Int, h: Int, min: Int, s: Int = 0) =
        ZonedDateTime.of(y, m, d, h, min, s, 0, roma).toEpochSecond() * 1000

    private fun sec(y: Int, m: Int, d: Int, h: Int, min: Int, s: Int = 0) = ms(y, m, d, h, min, s) / 1000

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = FinanzeDatabase.create(context, passphrase = null)
        // Aperto subito: la prima query non apre il database in concorrenza con i ViewModel
        db.openHelper.writableDatabase
        prefs = UserPrefs(context.getSharedPreferences("test_inserisci", Context.MODE_PRIVATE))
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(vms, db)

    private fun vm(): InsertViewModel {
        val writer = LocalWriter(db = { db }, clock = { adesso / 1000 })
        return InsertViewModel(db, writer, prefs, clock = { adesso }, zone = roma).also { vms += it }
    }

    private suspend fun semina() {
        db.accountDao().replaceAll(listOf(AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0)))
        db.categoryDao().replaceAll(
            listOf(
                CategoryEntity("caffe", "1", "Caffè", 3, false, 0),
                CategoryEntity("stip", "2", "Stipendio", 2, false, 1),
            ),
        )
        db.templateDao().replaceAll(
            listOf(
                TemplateEntity("1", 1, "Caffè", 3, "caffe", "c1", null, 120, "", "", null, null, null, false, 0),
                TemplateEntity("2", 1, "Stipendio", 2, "stip", "c1", null, 135000, "", "", null, null, null, false, 1),
            ),
        )
    }

    private suspend fun spesa(id: String, time: Long, cents: Long, type: Int = 3) =
        db.transactionDao().insertLocal(
            TransactionEntity(
                localId = id, remoteId = "r$id", type = type, categoryId = "caffe", time = time, utcOffset = 60,
                sourceAccountId = "c1", destinationAccountId = null, sourceAmount = cents, destinationAmount = null,
                hideAmount = false, tagIds = "", comment = "", syncStatus = SyncStatus.SYNCED, baseHash = null,
                localUpdatedAt = 0,
            ),
        )

    private fun voce(amount: Long?, directSave: Boolean = amount != null) = QuickEntry(
        key = "t:1", label = "Caffè", place = null, icon = IconKey.CAFE, type = 3, categoryId = "caffe",
        sourceAccountId = "c1", destinationAccountId = null, tagIds = listOf("bar"),
        amountCents = amount, typicalCents = if (amount == null) 250 else null, directSave = directSave, pinned = false,
    )

    /** Aspetta (al massimo 5 s veri: Room lavora sui suoi thread) che lo stato soddisfi [cond]. */
    private suspend fun InsertViewModel.attendi(cond: (InsertUi) -> Boolean): InsertUi =
        withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { ui.first(cond) } }
            ?: throw AssertionError("Stato atteso mai raggiunto; ultimo: ${ui.value}")

    private suspend fun InsertViewModel.prossimoEvento(): InsertEvent =
        withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { events.first() } }
            ?: throw AssertionError("Nessun evento")

    @Test
    fun tapSalvaDiretto() = runTest {
        semina()
        val vm = vm()
        vm.tap(voce(120))
        val e = vm.prossimoEvento() as InsertEvent.Saved
        assertEquals("Caffè · 1,20 €", e.message)
        assertEquals("t:1", e.entryKey)
        val riga = db.transactionDao().since(0).single()
        assertEquals(e.localId, riga.localId)
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        assertNull(riga.remoteId)
        assertEquals(adesso / 1000, riga.time)
        assertEquals(60, riga.utcOffset)
        assertEquals(120L, riga.sourceAmount)
        assertEquals("caffe", riga.categoryId)
        assertEquals("bar", riga.tagIds)
        assertEquals(1, vm.attendi { it.pending == 1 }.pending)
    }

    @Test
    fun tapSalvaArticolo() = runTest {
        semina()
        val vm = vm()
        vm.tap(voce(120).copy(label = "Tè al limone", item = "Tè al limone"))
        vm.prossimoEvento()
        assertEquals("Tè al limone", db.transactionDao().since(0).single().comment)
    }

    @Test
    fun tapSenzaArticoloDescrizioneVuota() = runTest {
        semina()
        val vm = vm()
        vm.tap(voce(120))
        vm.prossimoEvento()
        assertEquals("", db.transactionDao().since(0).single().comment)
    }

    @Test
    fun tapVariabileApreImporto() = runTest {
        val vm = vm()
        val variabile = voce(null)
        vm.tap(variabile)
        assertEquals(InsertEvent.OpenAmount(variabile), vm.prossimoEvento())
        // Importo fisso ma "salva con un tocco" disattivato: anche qui il tastierino
        val senzaTocco = voce(120, directSave = false)
        vm.tap(senzaTocco)
        assertEquals(InsertEvent.OpenAmount(senzaTocco), vm.prossimoEvento())
        assertEquals(0, db.transactionDao().count())
    }

    @Test
    fun doppioTapUnSoloSalvataggio() = runTest {
        val vm = vm()
        vm.tap(voce(120))
        adesso += 300
        vm.tap(voce(120))
        vm.prossimoEvento()
        assertEquals(1, db.transactionDao().count())
        adesso += 600 // 900 ms dal salvataggio
        vm.tap(voce(120))
        vm.prossimoEvento()
        assertEquals(2, db.transactionDao().count())
    }

    @Test
    fun annulla() = runTest {
        semina()
        val vm = vm()
        vm.tap(voce(120))
        val e = vm.prossimoEvento() as InsertEvent.Saved
        vm.attendi { it.pending == 1 }
        vm.undo(e.localId)
        vm.attendi { it.pending == 0 }
        assertEquals(0, db.transactionDao().count())
    }

    @Test
    fun oggiAMezzanotte() = runTest {
        semina()
        spesa("a", sec(2026, 11, 30, 23, 59), 100)
        spesa("b", sec(2026, 12, 1, 0, 1), 200)
        adesso = ms(2026, 11, 30, 23, 59, 30)
        val vm = vm()
        assertEquals(100L, vm.attendi { it.todayCents != 0L }.todayCents)
        adesso = ms(2026, 12, 1, 0, 2)
        vm.refresh()
        assertEquals(200L, vm.attendi { it.todayCents != 100L }.todayCents)
    }

    @Test
    fun confrontoMese() = runTest {
        semina()
        spesa("n1", sec(2026, 11, 1, 0, 0), 100)
        spesa("n21", sec(2026, 11, 21, 20, 0), 200)
        spesa("n22", sec(2026, 11, 22, 0, 30), 400)
        spesa("entrata", sec(2026, 11, 5, 12, 0), 50_000, type = 2)
        spesa("o1", sec(2026, 10, 1, 0, 0), 1000)
        spesa("o21", sec(2026, 10, 21, 23, 0), 2000)
        spesa("o22", sec(2026, 10, 22, 0, 30), 4000)
        spesa("s30", sec(2026, 9, 30, 23, 0), 8000)
        adesso = ms(2026, 11, 21, 12, 0)
        val vm = vm()
        val ui = vm.attendi { it.monthCents != 0L }
        assertEquals(300L, ui.monthCents)
        assertEquals(3000L, ui.prevMonthSameSpanCents)
        assertEquals("novembre", vm.monthName())
    }

    @Test
    fun senzaDati() = runTest {
        assertFalse(vm().attendi { it.loaded && !it.hasData }.hasData)
        // Solo categorie, nessun conto: ancora niente
        db.categoryDao().replaceAll(listOf(CategoryEntity("caffe", "1", "Caffè", 3, false, 0)))
        assertFalse(vm().attendi { it.loaded && !it.hasData }.hasData)
        semina()
        assertTrue(vm().attendi { it.loaded && it.hasData }.hasData)
    }

    @Test
    fun primaDelDatabaseNonSiAnnunciaNulla() {
        // Il database non ha ancora risposto: niente "Ancora nessun dato" né "Nessuna abituale"
        val ui = InsertViewModel(db, LocalWriter(db = { db }, clock = { adesso / 1000 }), prefs, clock = { adesso }, zone = roma)
            .also { vms += it }.ui.value
        assertFalse(ui.loaded)
        assertTrue(ui.hasData)
    }

    @Test
    fun cambioTipo() = runTest {
        semina()
        val vm = vm()
        assertEquals(listOf("t:1"), vm.attendi { it.entries.isNotEmpty() }.entries.map { it.key })
        vm.selectKind(TxKind.INCOME)
        val ui = vm.attendi { it.kind == TxKind.INCOME }
        assertEquals(listOf("t:2"), ui.entries.map { it.key })
    }

    @Test
    fun preferenzeDaiMetadati() = runTest {
        semina()
        db.metadataDao().put(MetaKeys.NO_DIRECT_SAVE, "t:1,t:9")
        val e = vm().attendi { it.entries.isNotEmpty() }.entries.single()
        assertFalse(e.directSave)
    }

    @Test
    fun testiDiStato() {
        assertNull(statusText(offline = false, pending = 0))
        assertEquals("offline", statusText(offline = true, pending = 0))
        assertEquals("2 in coda", statusText(offline = false, pending = 2))
        assertEquals("offline · 1 in coda", statusText(offline = true, pending = 1))
    }

    @Test
    fun variazioneMese() {
        assertEquals("−6%", monthChangeText(month = 94_00, previous = 100_00))
        assertEquals("+25%", monthChangeText(month = 125_00, previous = 100_00))
        assertEquals("0%", monthChangeText(month = 100_00, previous = 100_00))
        assertNull(monthChangeText(month = 100_00, previous = 0))
    }

    @Test
    fun ScriviApreLaFraseSenzaFoto() {
        val vm = vm()
        assertNull(vm.input.value)
        vm.open(InsertInput.PHRASE)
        assertEquals(InsertInput.PHRASE, vm.input.value)
        assertNull(vm.photo.value)
    }

    @Test
    fun VoceApreLaFraseConLaDettatura() {
        val vm = vm()
        vm.open(InsertInput.VOICE)
        assertEquals(InsertInput.VOICE, vm.input.value)
    }

    @Test
    fun FotoApreLaFotocameraEDopoLoScattoLaFraseConLaFoto() {
        val vm = vm()
        vm.open(InsertInput.PHOTO)
        assertEquals(InsertInput.PHOTO, vm.input.value)
        val scatto = byteArrayOf(1, 2, 3)
        vm.photoTaken(scatto)
        assertEquals(InsertInput.PHRASE, vm.input.value)
        assertArrayEquals(scatto, vm.photo.value)
        vm.closeInput()
        assertNull(vm.input.value)
        assertNull(vm.photo.value)
    }
}
