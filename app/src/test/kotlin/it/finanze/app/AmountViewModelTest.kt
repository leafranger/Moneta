package it.finanze.app

import android.content.Context
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.QuickEntry
import it.finanze.app.ui.amount.AmountUi
import it.finanze.app.ui.amount.AmountViewModel
import it.finanze.app.ui.amount.epochAt
import it.finanze.app.ui.amount.saveMessage
import it.finanze.app.ui.amount.whenText
import it.finanze.app.ui.components.TxKind
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// "+ Importo": negozio e categoria dallo storico, conto predefinito, data scelta nei Dettagli
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class AmountViewModelTest {

    private val roma = ZoneId.of("Europe/Rome")
    private lateinit var db: FinanzeDatabase
    private val vms = mutableListOf<AmountViewModel>()

    /** Orologio dei test in secondi epoch: 1 dicembre 2026, 12:00 a Roma (vedi PlacesTest). */
    private val adesso = ADESSO

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
    }

    @After
    fun chiudi() {
        vms.forEach { it.viewModelScope.cancel() }
        Dispatchers.resetMain()
        db.close()
    }

    private fun vm(prefill: QuickEntry? = null, kind: TxKind = TxKind.EXPENSE): AmountViewModel {
        val writer = LocalWriter(db = { db }, clock = { adesso })
        return AmountViewModel(db, writer, clock = { adesso }, zone = roma, prefill = prefill, initialKind = kind)
            .also { vms += it }
    }

    /** Due conti, categorie (padri con parentId "0" e figlie), il gruppo Luogo con due negozi. */
    private suspend fun semina() {
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("c2", "0", "Cash", 1, "EUR", 0, true, false, false, 1),
            ),
        )
        db.categoryDao().replaceAll(
            listOf(
                CategoryEntity("cibo", "0", "Cibo", 2, false, 0),
                CategoryEntity("caffe", "cibo", "Caffè", 2, false, 1),
                CategoryEntity("spesa", "cibo", "Spesa", 2, false, 2),
                CategoryEntity("entrate", "0", "Entrate", 1, false, 3),
                CategoryEntity("stip", "entrate", "Stipendio", 1, false, 4),
                CategoryEntity("rimb", "entrate", "Rimborso", 1, false, 5),
                CategoryEntity("giri", "0", "Giri", 3, false, 6),
                CategoryEntity("giro", "giri", "Giroconto", 3, false, 7),
            ),
        )
        db.tagDao().replaceAll(
            tags = listOf(
                TagEntity("bar", "Bar Centrale", "g1", false, 0),
                TagEntity("conad", "Conad", "g1", false, 1),
                TagEntity("amici", "Con amici", "g2", false, 2),
            ),
            groups = listOf(TagGroupEntity("g1", "Luogo", 0), TagGroupEntity("g2", "Con chi", 1)),
        )
    }

    private suspend fun storico(vararg righe: TransactionEntity) = righe.forEach { db.transactionDao().insertLocal(it) }

    /** Caffè al bar verso mezzogiorno (3 volte), spesa alla Conad la sera (2 volte), tutto da PostePay. */
    private suspend fun storicoUscite() = storico(
        tx("b1", 1, 12, "bar"), tx("b2", 2, 12, "bar"), tx("b3", 3, 11, "bar"),
        tx("s1", 1, 18, "conad", cat = "spesa"), tx("s2", 4, 19, "conad", cat = "spesa"),
    )

    /** Aspetta (al massimo 5 s veri: Room lavora sui suoi thread) che lo stato soddisfi [cond]. */
    private suspend fun AmountViewModel.attendi(cond: (AmountUi) -> Boolean): AmountUi =
        withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { ui.first(cond) } }
            ?: throw AssertionError("Stato atteso mai raggiunto; ultimo: ${ui.value}")

    private fun AmountViewModel.digita(testo: String) = testo.forEach { key(it) }

    @Test
    fun primoNegozioPreselezionato() = runTest {
        semina()
        storicoUscite()
        val ui = vm().attendi { it.places.isNotEmpty() }
        assertEquals(listOf("bar", "conad"), ui.places.map { it.id })
        assertEquals("Bar Centrale", ui.places.first().name)
        assertEquals(IconKey.CAFE, ui.places.first().icon)
        assertEquals("bar", ui.selectedPlaceId)
        assertFalse(ui.missingData)
    }

    @Test
    fun categoriaDalNegozio() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        val ui = vm.attendi { it.places.isNotEmpty() }
        assertEquals("caffe", ui.categoryId)
        assertEquals("Caffè", ui.categoryName)
        vm.selectPlace("conad")
        assertEquals("spesa", vm.ui.value.categoryId)
        assertEquals("conad", vm.ui.value.selectedPlaceId)
    }

    @Test
    fun negozioSenzaStoricoAzzeraCategoria() = runTest {
        semina()
        storicoUscite()
        db.tagDao().replaceAll(
            tags = listOf(
                TagEntity("bar", "Bar Centrale", "g1", false, 0),
                TagEntity("conad", "Conad", "g1", false, 1),
                TagEntity("forno", "Forno Rossi", "g1", false, 2),
            ),
            groups = listOf(TagGroupEntity("g1", "Luogo", 0)),
        )
        val vm = vm()
        vm.attendi { it.categoryId == "caffe" }
        vm.digita("3")
        // Forno Rossi non ha storico: nessuna categoria, non si salva finché non la si sceglie
        vm.selectPlace("forno")
        assertEquals("forno", vm.ui.value.selectedPlaceId)
        assertNull(vm.ui.value.categoryId)
        assertFalse(vm.ui.value.canSave)
        // Una categoria scelta dall'utente resta, anche passando a un negozio con storico
        vm.setCategory("spesa")
        vm.selectPlace("bar")
        assertEquals("spesa", vm.ui.value.categoryId)
        vm.selectPlace("forno")
        assertEquals("spesa", vm.ui.value.categoryId)
        assertTrue(vm.ui.value.canSave)
    }

    @Test
    fun deselezioneNegozioAzzeraCategoria() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.categoryId == "caffe" }
        vm.digita("3")
        // Un secondo tocco sul negozio scelto lo toglie, e con lui la categoria che veniva da lì
        vm.selectPlace("bar")
        assertNull(vm.ui.value.selectedPlaceId)
        assertNull(vm.ui.value.categoryId)
        assertFalse(vm.ui.value.canSave)
        // Scelta a mano nei Dettagli, invece, resta
        vm.selectPlace("bar")
        vm.setCategory("spesa")
        vm.selectPlace("bar")
        assertNull(vm.ui.value.selectedPlaceId)
        assertEquals("spesa", vm.ui.value.categoryId)
    }

    @Test
    fun salvaUscita() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("2,50")
        vm.setNote("x".repeat(300))
        val ui = vm.ui.value
        assertTrue(ui.canSave)
        assertEquals("c1", ui.accountId) // il più usato negli ultimi 90 giorni
        assertEquals("PostePay", ui.accountName)
        assertEquals(255, ui.note.length)
        assertEquals("Caffè · 2,50 €", saveMessage(ui))
        val localId = vm.save()!!
        val riga = db.transactionDao().since(adesso).single()
        assertEquals(localId, riga.localId)
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        assertNull(riga.remoteId)
        assertEquals(3, riga.type)
        assertEquals(250L, riga.sourceAmount)
        assertEquals("caffe", riga.categoryId)
        assertEquals("c1", riga.sourceAccountId)
        assertNull(riga.destinationAccountId)
        assertEquals("bar", riga.tagIds)
        assertEquals(adesso, riga.time)
        assertEquals(60, riga.utcOffset)
        assertEquals(255, riga.comment.length)
        // Un secondo Salva (doppio tocco) non duplica
        assertNull(vm.save())
        assertEquals(1, db.transactionDao().since(adesso).size)
    }

    @Test
    fun contoPredefinito() = runTest {
        semina()
        storicoUscite()
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c2")
        assertEquals("c2", vm().attendi { it.accountId != null }.accountId)
    }

    @Test
    fun zeroNonSalva() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        val ui = vm.attendi { it.categoryId != null }
        assertFalse(ui.canSave)
        assertNull(vm.save())
        vm.digita("0,0")
        assertFalse(vm.ui.value.canSave)
        assertEquals(5, db.transactionDao().count())
    }

    @Test
    fun categorieDelTipoGiusto() = runTest {
        semina()
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        val vm = vm()
        vm.attendi { it.accountId != null }
        fun nomi() = vm.choices.value.tree.flatMap { g -> g.children.map { it.name } }
        assertEquals(listOf("Caffè", "Spesa"), nomi())
        vm.selectKind(TxKind.INCOME)
        vm.attendi { it.kind == TxKind.INCOME }
        assertEquals(listOf("Stipendio", "Rimborso"), nomi())
        vm.selectKind(TxKind.TRANSFER)
        vm.attendi { it.kind == TxKind.TRANSFER }
        assertEquals(listOf("Giroconto"), nomi())
        vm.setCategory("stip")
        assertNull(vm.ui.value.categoryId)
        vm.setCategory("giro")
        assertEquals("giro", vm.ui.value.categoryId)
    }

    @Test
    fun senzaCategoriaNonSalva() = runTest {
        semina()
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        val vm = vm()
        val ui = vm.attendi { it.accountId != null }
        assertTrue(ui.places.isEmpty())
        assertNull(ui.categoryId)
        vm.digita("3")
        assertFalse(vm.ui.value.canSave)
        assertNull(vm.save())
        // Solo categorie figlie del tipo giusto
        vm.setCategory("cibo")
        assertNull(vm.ui.value.categoryId)
        vm.setCategory("stip")
        assertNull(vm.ui.value.categoryId)
        vm.setCategory("caffe")
        assertTrue(vm.ui.value.canSave)
    }

    @Test
    fun dataPassata() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("18")
        // 15 luglio, ora legale: +2 ore
        val luglio = ZonedDateTime.of(2026, 7, 15, 21, 0, 0, 0, roma).toEpochSecond()
        vm.setTime(luglio)
        assertEquals(luglio, vm.ui.value.time)
        vm.save()!!
        val riga = db.transactionDao().since(luglio).first { it.syncStatus == SyncStatus.PENDING }
        assertEquals(luglio, riga.time)
        assertEquals(120, riga.utcOffset)
    }

    @Test
    fun prefillDaAbituale() = runTest {
        semina()
        storicoUscite()
        val abituale = QuickEntry(
            key = "s:spesa|conad|c2", label = "Spesa", place = "Conad", icon = IconKey.GROCERY, type = 3,
            categoryId = "spesa", sourceAccountId = "c2", destinationAccountId = null, tagIds = listOf("amici", "conad"),
            amountCents = null, typicalCents = 2500, directSave = false, pinned = false,
        )
        val vm = vm(prefill = abituale, kind = TxKind.INCOME)
        val ui = vm.attendi { it.places.isNotEmpty() }
        assertEquals(TxKind.EXPENSE, ui.kind)
        assertEquals("conad", ui.selectedPlaceId)
        assertEquals("spesa", ui.categoryId)
        assertEquals("c2", ui.accountId)
        assertEquals("", ui.input.text)
        assertFalse(ui.canSave)
        vm.digita("24,90")
        vm.save()!!
        val riga = db.transactionDao().since(adesso).single()
        assertEquals("amici,conad", riga.tagIds)
        assertEquals("c2", riga.sourceAccountId)
    }

    @Test
    fun prefillConArticolo() = runTest {
        semina()
        storicoUscite()
        val abituale = QuickEntry(
            key = "s:spesa|conad|c2||monster", label = "Monster", item = "Monster", place = "Conad", icon = IconKey.GROCERY,
            type = 3, categoryId = "spesa", sourceAccountId = "c2", destinationAccountId = null, tagIds = listOf("conad"),
            amountCents = null, typicalCents = 250, directSave = false, pinned = false,
        )
        val vm = vm(prefill = abituale)
        assertEquals("Monster", vm.attendi { it.places.isNotEmpty() }.item)
        vm.digita("2,50")
        vm.save()!!
        assertEquals("Monster", db.transactionDao().since(adesso).single().comment)
    }

    @Test
    fun entrataSenzaNegozi() = runTest {
        semina()
        storicoUscite()
        storico(
            tx("e1", 30, 9, type = 2, cat = "stip", importo = 135_000),
            tx("e2", 60, 9, type = 2, cat = "stip", importo = 135_000),
            tx("e3", 5, 9, type = 2, cat = "rimb", importo = 1_000),
        )
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.selectKind(TxKind.INCOME)
        val ui = vm.attendi { it.kind == TxKind.INCOME && it.places.isNotEmpty() }
        assertEquals(listOf("stip", "rimb"), ui.places.map { it.id })
        assertEquals(IconKey.SALARY, ui.places.first().icon)
        assertEquals("stip", ui.selectedPlaceId)
        assertEquals("stip", ui.categoryId)
        vm.selectPlace("rimb")
        assertEquals("rimb", vm.ui.value.categoryId)
        assertEquals("rimb", vm.ui.value.selectedPlaceId)
        vm.digita("10")
        vm.save()!!
        val riga = db.transactionDao().since(adesso).single()
        assertEquals(2, riga.type)
        assertEquals("rimb", riga.categoryId)
        assertEquals("", riga.tagIds)
    }

    @Test
    fun trasferimentoRichiedeDestinazione() = runTest {
        semina()
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        val vm = vm(kind = TxKind.TRANSFER)
        vm.attendi { it.accountId != null }
        vm.digita("50")
        vm.setCategory("giro")
        assertFalse(vm.ui.value.canSave)
        vm.setDestination("c1") // stesso conto: non vale
        assertFalse(vm.ui.value.canSave)
        vm.setDestination("c2")
        assertTrue(vm.ui.value.canSave)
        assertEquals("c2", vm.ui.value.destinationAccountId)
        vm.save()!!
        val riga = db.transactionDao().since(adesso).single()
        assertEquals(4, riga.type)
        assertEquals("c1", riga.sourceAccountId)
        assertEquals("c2", riga.destinationAccountId)
        assertEquals(5000L, riga.destinationAmount)
    }

    @Test
    fun trasferimentoCoppieUsate() = runTest {
        semina()
        storico(
            tx("t1", 2, 10, type = 4, cat = "giro", conto = "c1", dest = "c2"),
            tx("t2", 9, 10, type = 4, cat = "giro", conto = "c1", dest = "c2"),
            tx("t3", 3, 10, type = 4, cat = "giro", conto = "c2", dest = "c1"),
        )
        val ui = vm(kind = TxKind.TRANSFER).attendi { it.places.isNotEmpty() }
        assertEquals(listOf("PostePay → Cash", "Cash → PostePay"), ui.places.map { it.name })
        assertEquals(ui.places.first().id, ui.selectedPlaceId)
        assertEquals("c1", ui.accountId)
        assertEquals("c2", ui.destinationAccountId)
        assertEquals("giro", ui.categoryId)
    }

    @Test
    fun databaseVuoto() = runTest {
        val vm = vm()
        val ui = vm.attendi { it.missingData }
        assertTrue(ui.missingData)
        vm.digita("5")
        assertFalse(vm.ui.value.canSave)
        assertNull(vm.save())
    }

    /** Al bar: "Tè al limone" (categoria Spesa) l'ultima volta, "Caffè" due volte. */
    private suspend fun storicoArticoli() = storico(
        tx("a1", 1, 12, "bar").copy(comment = "Caffè"),
        tx("a2", 2, 12, "bar").copy(comment = "caffè — macchiato"),
        tx("a3", 3, 11, "bar", cat = "spesa").copy(comment = "Tè al limone"),
    )

    @Test
    fun salvaConArticoloENota() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("3,50")
        vm.setItem("Tè al limone")
        vm.setNote("senza zucchero")
        assertEquals("Tè al limone · 3,50 €", saveMessage(vm.ui.value))
        vm.save()!!
        assertEquals("Tè al limone — senza zucchero", db.transactionDao().since(adesso).single().comment)
    }

    @Test
    fun articoloSceglieCategoria() = runTest {
        semina()
        storicoUscite()
        storicoArticoli()
        val vm = vm()
        val ui = vm.attendi { it.places.isNotEmpty() }
        assertEquals("caffe", ui.categoryId)
        assertEquals(listOf("Caffè", "Tè al limone"), ui.itemSuggestions)
        // Stesso articolo scritto in un altro modo: la categoria dell'ultima volta in quel negozio
        vm.setItem(" tè al LIMONE")
        assertEquals("spesa", vm.ui.value.categoryId)
        assertEquals("Cibo", vm.ui.value.categoryParentName)
        // Articolo mai visto: torna la categoria del negozio
        vm.setItem("Cornetto")
        assertEquals("caffe", vm.ui.value.categoryId)
        // Cambiando negozio conta ancora l'articolo
        vm.setItem("Tè al limone")
        vm.selectPlace("conad")
        assertEquals("spesa", vm.ui.value.categoryId)
        assertTrue(vm.ui.value.itemSuggestions.isEmpty())
    }

    @Test
    fun categoriaEsplicitaNonSovrascritta() = runTest {
        semina()
        storicoUscite()
        storicoArticoli()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.setCategory("caffe")
        vm.setItem("Tè al limone")
        assertEquals("caffe", vm.ui.value.categoryId)
        // Anche cambiando tipo e tornando indietro la scelta riparte dai suggerimenti
        vm.selectKind(TxKind.INCOME)
        vm.selectKind(TxKind.EXPENSE)
        assertEquals("spesa", vm.ui.value.categoryId)
        assertEquals("Tè al limone", vm.ui.value.item)
    }

    @Test
    fun negozioNonSovrascriveCategoriaEsplicita() = runTest {
        semina()
        storicoUscite()
        storicoArticoli()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.setCategory("caffe")
        vm.setItem("Tè al limone")
        // Conad ha storico (Spesa) e anche l'articolo (Spesa): la scelta dell'utente resta
        vm.selectPlace("conad")
        assertEquals("conad", vm.ui.value.selectedPlaceId)
        assertEquals("caffe", vm.ui.value.categoryId)
        vm.selectPlace("bar")
        assertEquals("caffe", vm.ui.value.categoryId)
    }

    @Test
    fun ieriStessaOra() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("4")
        vm.setYesterday()
        assertTrue(vm.ui.value.yesterday)
        assertNull(vm.ui.value.time)
        vm.save()!!
        val riga = db.transactionDao().since(adesso - 86_400).first { it.syncStatus == SyncStatus.PENDING }
        assertEquals(ZonedDateTime.of(2026, 11, 30, 12, 0, 0, 0, roma).toEpochSecond(), riga.time)
        assertEquals(60, riga.utcOffset)
    }

    @Test
    fun testoQuando() {
        assertEquals("Adesso", whenText(null, adesso, roma))
        assertEquals("Oggi, 09:30", whenText(adesso - 9_000, adesso, roma))
        assertEquals("Ieri, 21:00", whenText(ZonedDateTime.of(2026, 11, 30, 21, 0, 0, 0, roma).toEpochSecond(), adesso, roma))
        assertEquals("15 lug, 21:00", whenText(ZonedDateTime.of(2026, 7, 15, 21, 0, 0, 0, roma).toEpochSecond(), adesso, roma))
        assertEquals("3 mar 2025, 08:05", whenText(ZonedDateTime.of(2025, 3, 3, 8, 5, 0, 0, roma).toEpochSecond(), adesso, roma))
    }

    @Test
    fun dataEOraDalSelettore() {
        // Il DatePicker dà la mezzanotte UTC del giorno scelto
        val giorno = LocalDate.of(2026, 7, 15).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(ZonedDateTime.of(2026, 7, 15, 21, 0, 0, 0, roma).toEpochSecond(), epochAt(giorno, 21, 0, roma))
    }
}
