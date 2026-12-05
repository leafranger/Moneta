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
import it.finanze.app.ui.settings.accountLine
import it.finanze.app.ui.settings.formatBytes
import it.finanze.app.session.SessionStatus
import it.finanze.app.images.ImageStore
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.ImageKind
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.cancel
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
        immagini = ImageStore(File(context.cacheDir, "test_immagini_impostazioni").also { it.deleteRecursively() })
        vm = nuovoVm()
    }

    private lateinit var immagini: ImageStore
    private var richiesteImmagini = 0
    private var uscite = 0

    private fun nuovoVm() = SettingsViewModel(
        db, prefs, immagini,
        sessionStatus = MutableStateFlow(SessionStatus.None),
        uscita = { uscite++ },
        requestImages = { richiesteImmagini++ },
        clock = { adesso * 1000 },
    )

    @After
    fun chiudi() = chiudiViewModelEDatabase(listOf(vm), db)

    private suspend fun attendi(cond: (SettingsUi) -> Boolean): SettingsUi =
        withContext(Dispatchers.Default) { withTimeout(5_000) { vm.ui.first(cond) } }

    @Test
    fun avvisoGeminiPrimaVolta() {
        assertEquals(UserPrefs.ENGINE_PHONE, vm.gemini.value.engine)
        // La prima volta Gemini chiede l'avviso e, finché non si accetta, il motore resta il telefono
        vm.setEngine(UserPrefs.ENGINE_GEMINI)
        assertTrue(vm.gemini.value.askWarning)
        assertEquals(UserPrefs.ENGINE_PHONE, prefs.engine)
        vm.dismissGeminiWarning()
        assertFalse(vm.gemini.value.askWarning)
        assertEquals(UserPrefs.ENGINE_PHONE, prefs.engine)
        assertFalse(prefs.geminiWarningAccepted)

        vm.setEngine(UserPrefs.ENGINE_GEMINI)
        vm.acceptGeminiWarning()
        assertFalse(vm.gemini.value.askWarning)
        assertTrue(prefs.geminiWarningAccepted)
        assertEquals(UserPrefs.ENGINE_GEMINI, prefs.engine)
        assertEquals(UserPrefs.ENGINE_GEMINI, vm.gemini.value.engine)

        // Accettato una volta, non si chiede più
        vm.setEngine(UserPrefs.ENGINE_PHONE)
        assertEquals(UserPrefs.ENGINE_PHONE, vm.gemini.value.engine)
        vm.setEngine(UserPrefs.ENGINE_GEMINI)
        assertFalse(vm.gemini.value.askWarning)
        assertEquals(UserPrefs.ENGINE_GEMINI, prefs.engine)
    }

    @Test
    fun chiaveNonSalvataMessaggio() {
        val rotto = object : it.finanze.app.security.SecretCipher {
            override fun encrypt(plain: ByteArray): ByteArray = throw java.security.GeneralSecurityException("chiave")
            override fun decrypt(blob: ByteArray): ByteArray = throw java.security.GeneralSecurityException("chiave")
        }
        val dir = File(ApplicationProvider.getApplicationContext<Context>().cacheDir, "test_segreti_rotti").also { it.deleteRecursively(); it.mkdirs() }
        val conSegreti = SettingsViewModel(
            db, prefs, immagini, sessionStatus = MutableStateFlow(SessionStatus.None), uscita = {}, requestImages = {},
            clock = { adesso * 1000 }, secrets = it.finanze.app.security.SecretStore(dir, rotto),
        )
        conSegreti.saveGeminiKey("abc")
        assertFalse(conSegreti.gemini.value.hasKey)
        assertEquals("Chiave non salvata: riprova", conSegreti.gemini.value.message)
        conSegreti.viewModelScope.cancel()
    }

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
    fun rigaAccount() {
        val zona = ZoneId.of("Europe/Rome")
        val scade = ZonedDateTime.of(2027, 1, 3, 12, 0, 0, 0, zona).toEpochSecond()
        assertEquals("Accesso come Mirko · scade il 3 gen", accountLine(SessionStatus.Valid("mirko", "Mirko", scade), zona))
        assertEquals("Non hai fatto l'accesso", accountLine(SessionStatus.None, zona))
        assertEquals("Accesso scaduto", accountLine(SessionStatus.Expired, zona))
    }

    @Test
    fun liberaSpazio() = runTest {
        val dao = db.cachedImageDao()
        dao.upsert(CachedImageEntity("pictures/1.jpg", ImageKind.PICTURE, "1", 10L, 4_404_019L, 1L))
        dao.upsert(CachedImageEntity("icons/1.png", ImageKind.ICON, null, null, 100L, 1L))
        assertEquals("4,2 MB", attendi { it.photoBytes > 0 }.let { formatBytes(it.photoBytes) })
        vm.clearPictures()
        assertEquals("0 MB", formatBytes(attendi { it.photoBytes == 0L }.photoBytes))
        assertEquals(0L, dao.totalBytes(ImageKind.PICTURE))
        assertEquals(listOf("icons/1.png"), dao.all(ImageKind.ICON).map { it.path })
        assertTrue(dao.all(ImageKind.PICTURE).isEmpty())
    }

    @Test
    fun giorniFoto() = runTest {
        vm.setRetention(30)
        assertEquals(30, prefs.photoRetentionDays)
        assertEquals(1, richiesteImmagini)
        assertEquals(30, attendi { it.photoDays == 30 }.photoDays)
    }

    @Test
    fun esci() = runTest {
        var callback = 0
        vm.logout { callback++ }
        attendi { true }
        assertEquals(1, uscite)
        assertEquals(1, callback)
    }

    @Test
    fun cancellaAvvisaDelleSpeseInCoda() {
        val base = "Token e copia dei dati su questo telefono verranno cancellati. I dati sul server restano."
        assertEquals(base, wipeWarning(0))
        assertEquals("$base 1 spesa non ancora inviata al server andrà persa.", wipeWarning(1))
        assertEquals("$base 3 spese non ancora inviate al server andranno perse.", wipeWarning(3))
    }
}
