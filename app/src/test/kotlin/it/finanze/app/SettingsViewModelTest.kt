package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.ui.settings.SettingsUi
import it.finanze.app.ui.settings.SyncProblem
import it.finanze.app.ui.settings.SettingsViewModel
import it.finanze.app.ui.settings.wipeWarning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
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

// Impostazioni: le scelte finiscono nelle preferenze o nei metadati cifrati
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SettingsViewModelTest {

    private val adesso = 1_796_047_500L
    private lateinit var db: FinanzeDatabase
    private lateinit var prefs: UserPrefs
    private lateinit var vm: SettingsViewModel

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = FinanzeDatabase.create(context, passphrase = null)
        // Aperto subito: la prima query non apre il database in concorrenza con il ViewModel
        db.openHelper.writableDatabase
        val sp = context.getSharedPreferences("test_impostazioni", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = UserPrefs(sp)
        vm = SettingsViewModel(db, prefs, clock = { adesso * 1000 })
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(listOf(vm), db)

    private suspend fun attendi(cond: (SettingsUi) -> Boolean): SettingsUi =
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.ui.first(cond) } }

    private suspend fun semina() {
        db.accountDao().replaceAll(
            listOf(
                AccountEntity("c1", "0", "Cash", 1, "EUR", 0, true, false, false, 0),
                AccountEntity("c2", "0", "PostePay", 1, "EUR", 0, true, false, false, 1),
            ),
        )
        db.categoryDao().replaceAll(listOf(CategoryEntity("caffe", "1", "Caffè", 3, false, 0)))
        db.templateDao().replaceAll(
            listOf(TemplateEntity("1", 1, "Caffè", 3, "caffe", "c1", null, 120, "", "", null, null, null, false, 0)),
        )
    }

    @Test
    fun preferenzeDelTelefono() = runTest {
        vm.setLockTimeout(60)
        vm.setUndoSeconds(8)
        vm.setReducedMotion(true)
        assertEquals(60, prefs.lockTimeoutSeconds)
        assertEquals(8, prefs.undoSeconds)
        assertTrue(prefs.reducedMotion)
        val ui = attendi { it.reducedMotion }
        assertEquals(60, ui.lockSeconds)
        assertEquals(8, ui.undoSeconds)
    }

    @Test
    fun interruttoreFuso() = runTest {
        assertFalse(attendi { true }.showTimeZone)
        vm.setShowTimeZone(true)
        assertTrue(prefs.showTimeZone)
        assertTrue(attendi { it.showTimeZone }.showTimeZone)
        vm.setShowTimeZone(false)
        assertFalse(prefs.showTimeZone)
        attendi { !it.showTimeZone }
    }

    @Test
    fun fissaESbloccaUnAbituale() = runTest {
        semina()
        val voce = attendi { it.entries.isNotEmpty() }.entries.single()
        assertFalse(voce.pinned)
        vm.togglePinned(voce.key)
        assertTrue(attendi { it.entries.singleOrNull()?.pinned == true }.entries.single().pinned)
        assertEquals("t:1", db.metadataDao().get(MetaKeys.PINNED_QUICK))
        vm.togglePinned(voce.key)
        attendi { it.entries.singleOrNull()?.pinned == false }
        assertEquals("", db.metadataDao().get(MetaKeys.PINNED_QUICK))
    }

    @Test
    fun salvataggioConUnTocco() = runTest {
        semina()
        val voce = attendi { it.entries.isNotEmpty() }.entries.single()
        assertTrue(voce.directSave)
        vm.setDirectSave(voce.key, false)
        attendi { it.entries.singleOrNull()?.directSave == false }
        assertEquals("t:1", db.metadataDao().get(MetaKeys.NO_DIRECT_SAVE))
        vm.setDirectSave(voce.key, true)
        attendi { it.entries.singleOrNull()?.directSave == true }
    }

    @Test
    fun articoloConVirgolaFissatoESenzaTocco() = runTest {
        semina()
        (1..3).forEach { db.transactionDao().insertLocal(tx("p$it", it, 9, comment = "Pane, latte")) }
        val voce = attendi { u -> u.entries.any { it.item == "Pane, latte" } }.entries.first { it.item == "Pane, latte" }
        vm.togglePinned(voce.key)
        vm.setDirectSave(voce.key, false)
        val ui = attendi { u -> u.entries.any { it.key == voce.key && it.pinned && !it.directSave } }
        val dopo = ui.entries.first { it.key == voce.key }
        assertTrue(dopo.pinned)
        assertFalse(dopo.directSave)
        assertEquals(voce.key, db.metadataDao().get(MetaKeys.PINNED_QUICK))
        assertEquals(voce.key, db.metadataDao().get(MetaKeys.NO_DIRECT_SAVE))
    }

    @Test
    fun contoPredefinito() = runTest {
        semina()
        attendi { it.accounts.size == 2 }
        vm.setDefaultAccount("c2")
        assertEquals("c2", attendi { it.defaultAccountId != null }.defaultAccountId)
        assertEquals("c2", db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT))
    }

    @Test
    fun codaEMovimentiDaControllare() = runTest {
        semina()
        fun tx(id: String, stato: String) = TransactionEntity(
            id, null, 3, "caffe", adesso - 60, 60, "c1", null, 120, null, false, "", "", stato, null, adesso,
        )
        db.transactionDao().insertLocal(tx("a", SyncStatus.PENDING))
        db.transactionDao().insertLocal(tx("b", SyncStatus.FAILED))
        db.transactionDao().insertLocal(tx("c", SyncStatus.CONFLICT))
        val ui = attendi { it.pending == 1 && it.problems == 2 }
        assertEquals(1, ui.pending)
    }

    @Test
    fun elencoProblemi() = runTest {
        semina()
        fun tx(id: String, stato: String, commento: String) = TransactionEntity(
            id, null, 3, "caffe", adesso - 60, 60, "c1", null, 120, null, false, "", commento, stato, null, adesso,
        )
        suspend fun coda(id: String, stato: String, errore: String? = null) = db.outboxDao().insert(
            OutboxEntity(
                op = OutboxOp.CREATE_TRANSACTION, entityId = id, status = stato, lastError = errore, createdAt = 1, updatedAt = 1,
            ),
        )
        db.transactionDao().insertLocal(tx("a", SyncStatus.PENDING, "in coda"))
        coda("a", OutboxStatus.PENDING)
        db.transactionDao().insertLocal(tx("b", SyncStatus.FAILED, "Pranzo"))
        coda("b", OutboxStatus.FAILED, "categoria non valida")
        db.transactionDao().insertLocal(tx("c", SyncStatus.CONFLICT, "Cena"))
        coda("c", OutboxStatus.CONFLICT)
        val elenco = attendi { it.problemList.size == 2 }.problemList
        assertEquals(listOf("b", "c"), elenco.map { it.localId })
        assertEquals(SyncProblem("b", "Pranzo", "categoria non valida", conflict = false), elenco[0])
        assertEquals(SyncProblem("c", "Cena", "Conflitto", conflict = true), elenco[1])
    }

    @Test
    fun ultimoErroreENegoziInCoda() = runTest {
        val iniziale = attendi { true }
        assertEquals(0, iniziale.pendingPlaces)
        assertNull(iniziale.lastPushError)
        db.outboxDao().insert(OutboxEntity(op = OutboxOp.CREATE_TAG, entityId = "local:1", status = OutboxStatus.PENDING, createdAt = 1, updatedAt = 1))
        db.metadataDao().put(MetaKeys.LAST_PUSH_ERROR, "Spesa: server non raggiungibile")
        val ui = attendi { it.pendingPlaces == 1 && it.lastPushError != null }
        assertEquals("Spesa: server non raggiungibile", ui.lastPushError)
    }

    @Test
    fun cancellaAvvisaDelleSpeseInCoda() {
        val base = "Token e copia dei dati su questo telefono verranno cancellati. I dati sul server restano."
        assertEquals(base, wipeWarning(0))
        assertEquals("$base 1 spesa non ancora inviata al server andrà persa.", wipeWarning(1))
        assertEquals("$base 3 spese non ancora inviate al server andranno perse.", wipeWarning(3))
    }
}
