package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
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
import it.finanze.app.ui.amount.NEW_PLACE_ID
import it.finanze.app.ui.amount.epochAt
import it.finanze.app.ui.amount.saveMessage
import it.finanze.app.ui.amount.whenText
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.form.contoChoices
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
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
        // Aperto subito: la prima query non apre il database in concorrenza con i ViewModel
        db.openHelper.writableDatabase
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(vms, db)

    private fun vm(
        prefill: QuickEntry? = null,
        kind: TxKind = TxKind.EXPENSE,
        editLocalId: String? = null,
        personId: String? = null,
    ): AmountViewModel {
        val writer = LocalWriter(db = { db }, clock = { adesso })
        return AmountViewModel(
            db, writer, clock = { adesso }, zone = roma, prefill = prefill, initialKind = kind, editLocalId = editLocalId,
            personId = personId,
        ).also { vms += it }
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

    /** Una persona (conto Credito) e le sue spese pagate da lei, per i test del chip Debito. */
    private suspend fun seminaPersone() {
        semina()
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        db.accountDao().replaceAll(
            db.accountDao().observeAll().first() + listOf(
                AccountEntity("p1", "0", "Alberto", 6, "EUR", 0, true, false, false, 5, icon = "900", color = "FFFFFF"),
                AccountEntity("p2", "0", "Zeno", 6, "EUR", 0, true, false, false, 5, icon = "900", color = "FFFFFF"),
                AccountEntity("p3", "0", "Carla", 6, "EUR", 0, true, false, false, 5, icon = "900", color = "FFFFFF"),
            ),
        )
    }

    @Test
    fun personeNonSonoConti() = runTest {
        seminaPersone()
        val vm = vm()
        val ui = vm.attendi { it.debtPeople.isNotEmpty() }
        // Le scelte arrivano su un altro flusso: si aspettano loro, non solo lo stato
        val scelte = withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) { vm.choices.first { it.accounts.isNotEmpty() } }
        }!!
        assertEquals(listOf("c1", "c2"), scelte.accounts.map { it.id })
        assertEquals(listOf("Alberto", "Carla", "Zeno"), ui.debtPeople.map { it.name })
        assertNull(ui.debtPersonName)
    }

    @Test
    fun debitoUsaIlContoDellaPersona() = runTest {
        seminaPersone()
        val vm = vm()
        vm.attendi { it.debtPeople.isNotEmpty() }
        vm.digita("3")
        vm.setCategory("spesa")
        vm.selectDebtPerson("p1")
        val ui = vm.attendi { it.debtPersonName == "Alberto" }
        assertEquals("p1", ui.accountId)
        assertEquals("Alberto", ui.accountName)
        assertTrue(ui.canSave)
        val localId = vm.save()!!
        val riga = db.transactionDao().byLocalId(localId)!!
        assertEquals("p1", riga.sourceAccountId)
        assertEquals(300L, riga.sourceAmount)
        // Il tag della persona nel gruppo "Con chi"
        val tag = db.tagDao().inGroup("g2").first { it.name == "Alberto" }
        assertTrue(tag.id in riga.tagIds.split(","))
    }

    @Test
    fun cambioTipoTogliePersona() = runTest {
        seminaPersone()
        val vm = vm()
        vm.attendi { it.debtPeople.isNotEmpty() }
        vm.selectDebtPerson("p1")
        vm.attendi { it.debtPersonName == "Alberto" }
        vm.selectKind(TxKind.INCOME)
        val ui = vm.attendi { it.kind == TxKind.INCOME }
        assertNull(ui.debtPersonName)
        assertEquals("c1", ui.accountId)
        // Anche tornando alle uscite la persona non c'è più
        vm.selectKind(TxKind.EXPENSE)
        assertNull(vm.attendi { it.kind == TxKind.EXPENSE }.debtPersonName)
    }

    @Test
    fun contoTogliePersona() = runTest {
        seminaPersone()
        val vm = vm()
        vm.attendi { it.debtPeople.isNotEmpty() }
        vm.selectDebtPerson("p1")
        vm.attendi { it.debtPersonName == "Alberto" }
        vm.setAccount("c2")
        val ui = vm.attendi { it.debtPersonName == null }
        assertNull(ui.debtPersonId)
        assertEquals("c2", ui.accountId)
    }

    @Test
    fun modificaDaUscitaAEntrataTogliePersonaEConto() = runTest {
        seminaPersone()
        storico(tx("m1", 3, 18, "conad", importo = 250, cat = "spesa", conto = "p1"))
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.debtPersonName == "Alberto" }

        vm.selectKind(TxKind.INCOME)

        val ui = vm.attendi { it.kind == TxKind.INCOME }
        assertNull(ui.debtPersonName)
        // Un'entrata non va sul conto della persona: torna il conto predefinito
        assertEquals("c1", ui.accountId)
    }

    @Test
    fun modificaSpesaDellaPersonaImpostaIlChip() = runTest {
        seminaPersone()
        storico(tx("m1", 3, 18, "conad", importo = 250, cat = "spesa", conto = "p1"))
        val vm = vm(editLocalId = "m1")
        val ui = vm.attendi { it.input.cents == 250L }
        assertEquals("Alberto", ui.debtPersonName)
        assertEquals("Alberto", ui.accountName)
        assertEquals(EditResult.OK, vm.saveEdit().also { })
        assertEquals("p1", db.transactionDao().byLocalId("m1")!!.sourceAccountId)
        // Toglierla rimette il conto predefinito
        vm.selectDebtPerson(null)
        val dopo = vm.attendi { it.debtPersonName == null }
        assertEquals("c1", dopo.accountId)
    }

    @Test
    fun personaInModificaSoloNelChipDebito() = runTest {
        seminaPersone()
        storico(tx("m1", 3, 18, "conad", importo = 250, cat = "spesa", conto = "p1"))
        val vm = vm(editLocalId = "m1")
        val scelte = withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) { vm.choices.first { s -> s.accounts.any { it.id == "p1" } } }
        }!!
        // Alberto resta fra le scelte (Da / A dei trasferimenti), ma la riga Conto lo mostra solo come "Debito · Alberto"
        assertEquals(listOf("p1"), scelte.accounts.filter { it.person }.map { it.id })
        assertEquals(listOf("c1", "c2"), contoChoices(scelte.accounts).map { it.id })
    }

    @Test
    fun segnaDebitoApreConLaPersona() = runTest {
        seminaPersone()
        val vm = vm(personId = "p3")
        assertEquals("Carla", vm.attendi { it.debtPersonName != null }.debtPersonName)
    }

    @Test
    fun personaNuovaDalChip() = runTest {
        seminaPersone()
        val vm = vm()
        vm.attendi { it.debtPeople.isNotEmpty() }
        vm.addDebtPerson("  Nico ")
        val ui = vm.attendi { it.debtPersonName == "Nico" }
        assertEquals(listOf("Alberto", "Carla", "Nico", "Zeno"), ui.debtPeople.map { it.name })
        val creata = db.accountDao().observeAll().first().first { it.name == "Nico" }
        assertEquals("900", creata.icon)
        assertEquals("FFFFFF", creata.color)
        assertEquals(creata.id, ui.accountId)
    }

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
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        assertEquals("conad", vm.attendi { it.selectedPlaceId == "conad" }.selectedPlaceId)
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
        assertEquals("forno", vm.attendi { it.selectedPlaceId == "forno" }.selectedPlaceId)
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        assertFalse(vm.attendi { !it.canSave }.canSave)
        // Una categoria scelta dall'utente resta, anche passando a un negozio con storico
        vm.setCategory("spesa")
        vm.selectPlace("bar")
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        vm.selectPlace("forno")
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        assertTrue(vm.attendi { it.canSave }.canSave)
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
        assertNull(vm.attendi { it.selectedPlaceId == null }.selectedPlaceId)
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        assertFalse(vm.attendi { !it.canSave }.canSave)
        // Scelta a mano nei Dettagli, invece, resta
        vm.selectPlace("bar")
        vm.setCategory("spesa")
        vm.selectPlace("bar")
        assertNull(vm.attendi { it.selectedPlaceId == null }.selectedPlaceId)
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
    }

    @Test
    fun salvaUscita() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("2,50")
        vm.setNote("x".repeat(300))
        val ui = vm.attendi { it.note.length == 255 }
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
        assertFalse(vm.attendi { !it.canSave }.canSave)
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
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        vm.setCategory("giro")
        assertEquals("giro", vm.attendi { it.categoryId == "giro" }.categoryId)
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
        assertFalse(vm.attendi { !it.canSave }.canSave)
        assertNull(vm.save())
        // Solo categorie figlie del tipo giusto
        vm.setCategory("cibo")
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        vm.setCategory("stip")
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        vm.setCategory("caffe")
        assertTrue(vm.attendi { it.canSave }.canSave)
    }

    @Test
    fun figliaDiPrincipaleNascostaNonSiSceglie() = runTest {
        semina()
        db.categoryDao().replaceAll(
            listOf(
                CategoryEntity("cibo", "0", "Cibo", 2, true, 0),
                CategoryEntity("caffe", "cibo", "Caffè", 2, false, 1),
                CategoryEntity("casa", "0", "Casa", 2, false, 2),
                CategoryEntity("luce", "casa", "Luce", 2, false, 3),
            ),
        )
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        val vm = vm()
        vm.attendi { it.accountId != null }
        // Le scelte arrivano su un altro flusso: si aspettano loro, non solo il conto
        val albero = withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) { vm.choices.first { s -> s.tree.any { g -> g.children.any { it.name == "Luce" } } } }
        }!!.tree
        assertEquals(listOf("Luce"), albero.flatMap { g -> g.children.map { it.name } })
        vm.setCategory("caffe")
        assertNull(vm.attendi { it.categoryId == null }.categoryId)
        vm.setCategory("luce")
        assertEquals("luce", vm.attendi { it.categoryId == "luce" }.categoryId)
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
        assertEquals(luglio, vm.attendi { it.time == luglio }.time)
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
        assertEquals("rimb", vm.attendi { it.categoryId == "rimb" }.categoryId)
        assertEquals("rimb", vm.attendi { it.selectedPlaceId == "rimb" }.selectedPlaceId)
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
        assertFalse(vm.attendi { !it.canSave }.canSave)
        vm.setDestination("c1") // stesso conto: non vale
        assertFalse(vm.attendi { !it.canSave }.canSave)
        vm.setDestination("c2")
        assertTrue(vm.attendi { it.canSave }.canSave)
        assertEquals("c2", vm.attendi { it.destinationAccountId == "c2" }.destinationAccountId)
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
        assertFalse(vm.attendi { !it.canSave }.canSave)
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
        assertEquals("Tè al limone · 3,50 €", saveMessage(vm.attendi { it.note == "senza zucchero" }))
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
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        assertEquals("Cibo", vm.attendi { it.categoryParentName == "Cibo" }.categoryParentName)
        // Articolo mai visto: torna la categoria del negozio
        vm.setItem("Cornetto")
        assertEquals("caffe", vm.attendi { it.categoryId == "caffe" }.categoryId)
        // Cambiando negozio conta ancora l'articolo
        vm.setItem("Tè al limone")
        vm.selectPlace("conad")
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        assertTrue(vm.attendi { it.itemSuggestions.isEmpty() }.itemSuggestions.isEmpty())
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
        assertEquals("caffe", vm.attendi { it.categoryId == "caffe" }.categoryId)
        // Anche cambiando tipo e tornando indietro la scelta riparte dai suggerimenti
        vm.selectKind(TxKind.INCOME)
        vm.selectKind(TxKind.EXPENSE)
        assertEquals("spesa", vm.attendi { it.categoryId == "spesa" }.categoryId)
        assertEquals("Tè al limone", vm.attendi { it.item == "Tè al limone" }.item)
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
        assertEquals("conad", vm.attendi { it.selectedPlaceId == "conad" }.selectedPlaceId)
        assertEquals("caffe", vm.attendi { it.categoryId == "caffe" }.categoryId)
        vm.selectPlace("bar")
        assertEquals("caffe", vm.attendi { it.categoryId == "caffe" }.categoryId)
    }

    @Test
    fun ieriStessaOra() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("4")
        vm.setYesterday()
        assertTrue(vm.attendi { it.yesterday }.yesterday)
        assertNull(vm.attendi { it.time == null }.time)
        vm.save()!!
        val riga = db.transactionDao().since(adesso - 86_400).first { it.syncStatus == SyncStatus.PENDING }
        assertEquals(ZonedDateTime.of(2026, 11, 30, 12, 0, 0, 0, roma).toEpochSecond(), riga.time)
        assertEquals(60, riga.utcOffset)
    }

    @Test
    fun negozioNuovoSalvatoConLaSpesa() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("3")
        vm.setCategory("caffe")
        vm.addPlace("  Bar Nuovo ")
        val ui = vm.attendi { it.selectedPlaceId == NEW_PLACE_ID }
        assertEquals("Bar Nuovo", ui.placeName)
        assertTrue(ui.places.any { it.id == NEW_PLACE_ID && it.name == "Bar Nuovo" })
        val localId = vm.save()!!
        val tag = db.tagDao().observeAll().first().single { it.id.startsWith("local:") }
        assertEquals("Bar Nuovo", tag.name)
        assertEquals("g1", tag.groupId)
        val riga = db.transactionDao().since(adesso - 86_400).first { it.localId == localId }
        assertTrue(tag.id in riga.tagIds)
        assertFalse(NEW_PLACE_ID in riga.tagIds)
    }

    @Test
    fun negozioNuovoTagliatoA32() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("3")
        vm.setCategory("caffe")
        vm.addPlace("A".repeat(40))
        assertEquals("A".repeat(32), vm.attendi { it.selectedPlaceId == NEW_PLACE_ID }.placeName)
        vm.save()!!
        assertEquals("A".repeat(32), db.tagDao().observeAll().first().single { it.id.startsWith("local:") }.name)
    }

    @Test
    fun altroNegozioTogliIlNuovo() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.addPlace("Bar Nuovo")
        vm.attendi { it.selectedPlaceId == NEW_PLACE_ID }
        vm.selectPlace("conad")
        val ui = vm.attendi { it.selectedPlaceId == "conad" }
        assertFalse(ui.places.any { it.id == NEW_PLACE_ID })
        // Anche cambiando tipo il negozio nuovo sparisce
        vm.addPlace("Bar Nuovo")
        vm.attendi { it.selectedPlaceId == NEW_PLACE_ID }
        vm.selectKind(TxKind.INCOME)
        vm.selectKind(TxKind.EXPENSE)
        assertFalse(vm.attendi { it.kind == TxKind.EXPENSE }.places.any { it.id == NEW_PLACE_ID })
    }

    @Test
    fun personeNonProposte() = runTest {
        semina()
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                // Il server dà isAsset = true anche alle persone
                AccountEntity("p1", "0", "Nicola", 6, "EUR", 500, true, false, false, 1),
            ),
        )
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "p1")
        val vm = vm()
        val scelte = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { vm.choices.first { it.accounts.isNotEmpty() } } }!!
        assertEquals(listOf("c1"), scelte.accounts.map { it.id })
        assertNull(vm.ui.value.accountId)
    }

    @Test
    fun modificaVersoPersonaTieneIlConto() = runTest {
        semina()
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("p1", "0", "Nicola", 6, "EUR", 500, true, false, false, 1),
            ),
        )
        storico(tx("x", 0, 10, type = 4, cat = "giro", conto = "c1", dest = "p1", importo = 500))
        val vm = vm(kind = TxKind.TRANSFER, editLocalId = "x")
        val ui = vm.attendi { it.destinationAccountId == "p1" }
        assertEquals("c1", ui.accountId)
        val scelte = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { vm.choices.first { it.accounts.isNotEmpty() } } }!!
        assertEquals(listOf("c1", "p1"), scelte.accounts.map { it.id })
    }

    @Test
    fun senzaGruppoLuogoNienteAggiungi() = runTest {
        semina()
        db.tagDao().replaceAll(
            tags = listOf(TagEntity("amici", "Con amici", "g2", false, 0)),
            groups = listOf(TagGroupEntity("g2", "Con chi", 0)),
        )
        val vm = vm()
        val scelte = withContext(Dispatchers.Default) { withTimeoutOrNull(5_000) { vm.choices.first { it.accounts.isNotEmpty() } } }!!
        assertNull(scelte.placeGroupId)
        vm.addPlace("Bar Nuovo")
        assertNull(vm.ui.value.selectedPlaceId)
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

    // --- Modifica di una transazione esistente ---

    /** Riga già sul server: "Monster — per Nicola" alla Conad con amici, 2,50 € da Cash, 3 giorni fa alle 18. */
    private suspend fun rigaDaModificare(tagIds: String = "amici,conad", utcOffset: Int = 60, pictures: String = "[]"): TransactionEntity =
        tx("m1", 3, 18, tagIds, importo = 250, cat = "spesa", conto = "c2", comment = "Monster — per Nicola")
            .copy(remoteId = "r1", utcOffset = utcOffset, pictures = pictures)
            .also { storico(it) }

    @Test
    fun modificaCaricaLaTransazione() = runTest {
        semina()
        storicoUscite()
        val riga = rigaDaModificare()
        val vm = vm(editLocalId = "m1")
        val ui = vm.attendi { it.input.cents == 250L }
        assertTrue(ui.editing)
        assertEquals(TxKind.EXPENSE, ui.kind)
        assertEquals("2,50", ui.input.text)
        assertEquals("Monster", ui.item)
        assertEquals("per Nicola", ui.note)
        assertEquals("conad", ui.selectedPlaceId)
        assertEquals("Conad", ui.placeName)
        // Nessuna deduzione dallo storico: la Conad darebbe la stessa, il bar suggerito non viene scelto
        assertEquals("spesa", ui.categoryId)
        assertEquals("c2", ui.accountId)
        assertEquals(riga.time, ui.time)
        assertEquals(setOf("amici"), ui.selectedTags)
        assertEquals(60, ui.utcOffset)
        assertFalse(ui.hideAmount)
        assertNull(ui.destinationInput)
        assertTrue(ui.canSave)
        assertFalse(ui.dirty)
        // Una modifica rende il modulo "sporco"; tornando indietro non lo è più
        vm.toggleTag("amici")
        assertTrue(vm.attendi { it.dirty }.dirty)
        vm.toggleTag("amici")
        assertFalse(vm.attendi { !it.dirty }.dirty)
    }

    @Test
    fun modificaContaLeFoto() = runTest {
        semina()
        storicoUscite()
        rigaDaModificare(pictures = "[{\"pictureId\":\"p1\"},{\"pictureId\":\"p2\"}]")
        val vm = vm(editLocalId = "m1")
        assertEquals(2, vm.attendi { it.editing && it.input.cents == 250L }.pictureCount)
    }

    @Test
    fun percorsiDelleFotoSenzaIndirizziNonRiconosciuti() = runTest {
        semina()
        storicoUscite()
        rigaDaModificare(
            pictures = "[{\"pictureId\":\"p1\",\"originalUrl\":\"http://s/pictures/p1.jpg?token=x\"},{\"pictureId\":\"p2\"}]",
        )
        val ui = vm(editLocalId = "m1").attendi { it.editing && it.input.cents == 250L }
        // Il conteggio resta quello del server; i percorsi saltano l'indirizzo che non si riconosce
        assertEquals(2, ui.pictureCount)
        assertEquals(listOf("pictures/p1.jpg"), ui.picturePaths)
    }

    @Test
    fun creazioneSenzaFoto() = runTest {
        semina()
        assertEquals(0, vm().attendi { true }.pictureCount)
    }

    @Test
    fun modificaConservaTagNonMostrati() = runTest {
        semina()
        db.tagDao().replaceAll(
            tags = listOf(
                TagEntity("bar", "Bar Centrale", "g1", false, 0),
                TagEntity("conad", "Conad", "g1", false, 1),
                TagEntity("amici", "Con amici", "g2", false, 2),
                TagEntity("segreto", "Segreto", "g2", true, 3),
                TagEntity("ignoto", "Di un gruppo sconosciuto", "g9", false, 4),
            ),
            groups = listOf(TagGroupEntity("g1", "Luogo", 0), TagGroupEntity("g2", "Con chi", 1)),
        )
        rigaDaModificare(tagIds = "amici,bar,conad,ignoto,segreto")
        val vm = vm(editLocalId = "m1")
        val ui = vm.attendi { it.input.cents == 250L }
        // Il primo negozio è la riga Negozio; gli altri tag non mostrati restano
        assertEquals("bar", ui.selectedPlaceId)
        assertEquals(setOf("amici"), ui.selectedTags)
        vm.setNote("con lo zaino")
        vm.attendi { it.dirty }
        assertEquals(EditResult.OK, vm.saveEdit())
        val riga = db.transactionDao().byLocalId("m1")!!
        assertEquals("amici,bar,conad,ignoto,segreto", riga.tagIds)
        assertEquals("Monster — con lo zaino", riga.comment)
    }

    @Test
    fun cambioTipoInModificaChiedeArrivo() = runTest {
        semina()
        rigaDaModificare()
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        vm.selectKind(TxKind.TRANSFER)
        // Importo e conto restano; la categoria di uscita no; manca il conto di arrivo
        val ui = vm.attendi { it.kind == TxKind.TRANSFER }
        assertEquals(250L, ui.input.cents)
        assertEquals("c2", ui.accountId)
        assertNull(ui.categoryId)
        assertNull(ui.destinationAccountId)
        assertFalse(ui.canSave)
        vm.setCategory("giro")
        assertFalse(vm.attendi { it.categoryId == "giro" }.canSave)
        assertNull(vm.saveEdit())
        vm.setDestination("c1")
        assertTrue(vm.attendi { it.canSave }.canSave)
        assertEquals(EditResult.OK, vm.saveEdit())
        val riga = db.transactionDao().byLocalId("m1")!!
        assertEquals(4, riga.type)
        assertEquals("giro", riga.categoryId)
        assertEquals("c2", riga.sourceAccountId)
        assertEquals("c1", riga.destinationAccountId)
        assertEquals(250L, riga.destinationAmount)
    }

    @Test
    fun importoDiArrivoTraValuteDiverse() = runTest {
        semina()
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("c2", "0", "Cash", 1, "EUR", 0, true, false, false, 1),
                AccountEntity("usd", "0", "Dollari", 1, "USD", 0, true, false, false, 2),
            ),
        )
        rigaDaModificare()
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        vm.selectKind(TxKind.TRANSFER)
        vm.setCategory("giro")
        vm.setDestination("c1")
        // Stessa valuta: niente importo di arrivo
        assertNull(vm.attendi { it.canSave }.destinationInput)
        assertFalse(vm.choices.value.destinationCurrencyDiffers)
        vm.setDestination("usd")
        val ui = vm.attendi { it.destinationAccountId == "usd" }
        assertEquals("", ui.destinationInput?.text)
        assertFalse(ui.canSave)
        assertTrue(vm.choices.value.destinationCurrencyDiffers)
        "2,7".forEach { vm.destinationKey(it) }
        vm.destinationBackspace()
        vm.destinationKey('9')
        assertTrue(vm.attendi { it.canSave }.canSave)
        assertEquals(EditResult.OK, vm.saveEdit())
        val riga = db.transactionDao().byLocalId("m1")!!
        assertEquals(250L, riga.sourceAmount)
        assertEquals(290L, riga.destinationAmount)
    }

    @Test
    fun limiteDieciTag() = runTest {
        semina()
        db.tagDao().replaceAll(
            tags = listOf(TagEntity("conad", "Conad", "g1", false, 0)) +
                (1..12).map { TagEntity("t$it", "Tag $it", "g2", false, it) },
            groups = listOf(TagGroupEntity("g1", "Luogo", 0), TagGroupEntity("g2", "Con chi", 1)),
        )
        rigaDaModificare(tagIds = "conad")
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        // Il negozio conta: con 9 tag si arriva a 10
        (1..9).forEach { vm.toggleTag("t$it") }
        assertEquals(9, vm.attendi { it.selectedTags.size == 9 }.selectedTags.size)
        vm.toggleTag("t10")
        val ui = vm.attendi { it.tagLimitReached }
        assertEquals(9, ui.selectedTags.size)
        assertFalse("t10" in ui.selectedTags)
        vm.toggleTag("t1")
        val dopo = vm.attendi { !it.tagLimitReached }
        assertEquals(8, dopo.selectedTags.size)
    }

    @Test
    fun fusoConservatoSeLOraNonCambia() = runTest {
        semina()
        rigaDaModificare(utcOffset = 330)
        val vm = vm(editLocalId = "m1")
        assertEquals(330, vm.attendi { it.canSave }.utcOffset)
        vm.backspace()
        vm.key('9')
        vm.attendi { it.input.cents == 259L }
        assertEquals(EditResult.OK, vm.saveEdit())
        assertEquals(330, db.transactionDao().byLocalId("m1")!!.utcOffset)
    }

    @Test
    fun fusoDiRomaSegueLOra() = runTest {
        semina()
        rigaDaModificare(utcOffset = 60)
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        // In luglio Roma è a +2: il fuso della riga era quello di Roma, quindi segue l'ora
        val luglio = ZonedDateTime.of(2026, 7, 15, 21, 0, 0, 0, roma).toEpochSecond()
        vm.setTime(luglio)
        assertEquals(120, vm.attendi { it.time == luglio }.utcOffset)
        // Scelto a mano, resta
        vm.setUtcOffset(-300)
        assertEquals(-300, vm.attendi { it.utcOffset == -300 }.utcOffset)
        assertEquals(EditResult.OK, vm.saveEdit())
        assertEquals(-300, db.transactionDao().byLocalId("m1")!!.utcOffset)
    }

    @Test
    fun fusoDiversoNonSegueLOra() = runTest {
        semina()
        rigaDaModificare(utcOffset = 330)
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        val luglio = ZonedDateTime.of(2026, 7, 15, 21, 0, 0, 0, roma).toEpochSecond()
        vm.setTime(luglio)
        assertEquals(330, vm.attendi { it.time == luglio }.utcOffset)
    }

    @Test
    fun saveEditChiamaModify() = runTest {
        semina()
        rigaDaModificare()
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        vm.setHideAmount(true)
        vm.setItem("Red Bull")
        vm.attendi { it.item == "Red Bull" && it.hideAmount }
        assertEquals(EditResult.OK, vm.saveEdit())
        val riga = db.transactionDao().byLocalId("m1")!!
        assertEquals(LocalChange.MODIFY, riga.localChange)
        assertEquals(SyncStatus.PENDING, riga.syncStatus)
        assertEquals("Red Bull — per Nicola", riga.comment)
        assertTrue(riga.hideAmount)
        assertEquals("spesa", riga.categoryId)
        assertEquals("amici,conad", riga.tagIds)
        // Un secondo Salva (doppio tocco) non parte
        assertNull(vm.saveEdit())
        // In creazione saveEdit non fa nulla
        assertNull(vm().also { it.attendi { u -> u.accountId != null } }.saveEdit())
    }

    @Test
    fun sezioniDeiTagPerGruppo() = runTest {
        semina()
        db.tagDao().replaceAll(
            tags = listOf(
                TagEntity("bar", "Bar Centrale", "g1", false, 0),
                TagEntity("lavoro", "Lavoro", "tipo", false, 1),
                TagEntity("casa", "Casa", "tipo", false, 2),
                TagEntity("vecchio", "Vecchio", "tipo", true, 3),
                TagEntity("natale", "Natale", "occ", false, 4),
                TagEntity("nascosto", "Nascosto", "vuoto", true, 5),
                TagEntity("libero", "Libero", "0", false, 6),
            ),
            groups = listOf(
                TagGroupEntity("g1", "Luogo", 0),
                TagGroupEntity("tipo", "Tipo", 1),
                TagGroupEntity("occ", "Occasione", 2),
                TagGroupEntity("vuoto", "Vuoto", 3),
            ),
        )
        val vm = vm()
        val scelte = withContext(Dispatchers.Default) {
            withTimeoutOrNull(5_000) { vm.choices.first { it.tagSections.isNotEmpty() } }
        }!!
        assertEquals(listOf("tipo", "occ", "0"), scelte.tagSections.map { it.groupId })
        assertEquals(listOf("Tipo", "Occasione", "Altri tag"), scelte.tagSections.map { it.name })
        assertEquals(listOf("Lavoro", "Casa"), scelte.tagSections[0].tags.map { it.name })
        assertEquals(listOf("natale"), scelte.tagSections[1].tags.map { it.id })
        assertEquals(listOf("libero"), scelte.tagSections[2].tags.map { it.id })
    }

    @Test
    fun tagSceltiSalvatiInCreazione() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("3")
        vm.toggleTag("amici")
        vm.attendi { "amici" in it.selectedTags }
        vm.save()!!
        assertEquals("amici,bar", db.transactionDao().since(adesso).single().tagIds)
    }

    @Test
    fun creazioneConImportoNascosto() = runTest {
        semina()
        storicoUscite()
        val vm = vm()
        vm.attendi { it.places.isNotEmpty() }
        vm.digita("3")
        vm.setHideAmount(true)
        vm.attendi { it.hideAmount && it.canSave }
        vm.save()!!
        assertTrue(db.transactionDao().since(adesso).single().hideAmount)
    }

    @Test
    fun creazioneTrasferimentoTraValute() = runTest {
        semina()
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "PostePay", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("usd", "0", "Dollari", 1, "USD", 0, true, false, false, 1),
            ),
        )
        db.metadataDao().put(MetaKeys.DEFAULT_ACCOUNT, "c1")
        val vm = vm(kind = TxKind.TRANSFER)
        vm.attendi { it.accountId != null }
        vm.digita("50")
        vm.setCategory("giro")
        vm.setDestination("usd")
        assertFalse(vm.attendi { it.destinationInput != null }.canSave)
        "54".forEach { vm.destinationKey(it) }
        assertTrue(vm.attendi { it.canSave }.canSave)
        vm.save()!!
        val riga = db.transactionDao().since(adesso).single()
        assertEquals(5000L, riga.sourceAmount)
        assertEquals(5400L, riga.destinationAmount)
        assertEquals("usd", riga.destinationAccountId)
    }

    @Test
    fun modificaDiUnaRigaCheNonCe() = runTest {
        semina()
        storicoUscite()
        val vm = vm(editLocalId = "manca")
        val ui = vm.attendi { it.notFound }
        assertTrue(ui.editing)
        // Nessun valore della creazione: niente negozio suggerito, niente conto predefinito
        assertNull(ui.selectedPlaceId)
        assertNull(ui.accountId)
        assertFalse(ui.canSave)
        vm.digita("3")
        assertNull(vm.saveEdit())
        // In creazione e in una modifica trovata notFound è falso
        assertFalse(vm().attendi { it.places.isNotEmpty() }.notFound)
        rigaDaModificare()
        assertFalse(vm(editLocalId = "m1").attendi { it.canSave }.notFound)
    }

    @Test
    fun negozioVisibileEToglibileCambiandoTipo() = runTest {
        semina()
        rigaDaModificare()
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        vm.selectKind(TxKind.INCOME)
        // Il negozio resta nei tag: la riga Negozio si vede anche per un'entrata
        val ui = vm.attendi { it.kind == TxKind.INCOME }
        assertTrue(ui.showShop)
        assertEquals("conad", ui.shopId)
        assertEquals("Conad", ui.shopName)
        // Toccarlo di nuovo lo toglie
        vm.selectShop("conad")
        val senza = vm.attendi { it.shopId == null }
        assertTrue(senza.showShop)
        assertNull(senza.shopName)
        vm.setCategory("stip")
        assertTrue(vm.attendi { it.canSave }.canSave)
        assertEquals(EditResult.OK, vm.saveEdit())
        assertEquals("amici", db.transactionDao().byLocalId("m1")!!.tagIds)
    }

    @Test
    fun senzaNegozioLaRigaNonCompareNelleEntrate() = runTest {
        semina()
        rigaDaModificare(tagIds = "amici")
        val vm = vm(editLocalId = "m1")
        vm.attendi { it.canSave }
        vm.selectKind(TxKind.INCOME)
        assertFalse(vm.attendi { it.kind == TxKind.INCOME }.showShop)
    }
}
