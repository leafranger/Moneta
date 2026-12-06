package it.finanze.app

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.work.WorkManager
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.remote.EzbRemoteSource
import it.finanze.app.images.EzbImageRemote
import it.finanze.app.images.ImageCrypto
import it.finanze.app.images.ImageStore
import it.finanze.app.images.ImageSync
import it.finanze.app.ui.images.ImageMemory
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.security.AppLock
import it.finanze.app.security.KeystoreCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.session.EzbSessionApi
import it.finanze.app.session.LoginSkip
import it.finanze.app.session.SessionManager
import it.finanze.app.session.SessionStatus
import it.finanze.app.sync.PictureUploads
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.PushSync
import it.finanze.app.sync.SyncJobs
import it.finanze.app.sync.SyncRunner
import it.finanze.app.sync.SyncState
import it.finanze.app.sync.SyncWorker
import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbConfigs
import android.net.ConnectivityManager
import android.net.Network
import it.finanze.app.security.SecretError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.draft.DraftQueue
import it.finanze.app.draft.DraftRepository
import it.finanze.app.draft.OpenDrafts
import it.finanze.app.draft.engine.DraftEngine
import it.finanze.app.draft.engine.GeminiEngine
import it.finanze.app.draft.engine.LiteRtRuntime
import it.finanze.app.draft.engine.ModelStore
import it.finanze.app.draft.engine.OllamaEngine
import it.finanze.app.draft.engine.ollamaUrl
import it.finanze.app.draft.engine.OnDeviceEngine
import it.finanze.app.draft.engine.RuleParser
import it.finanze.app.draft.engine.recognizeText
import it.finanze.app.draft.loadCatalog
import it.finanze.app.ui.draft.DraftViewModel
import it.finanze.app.ui.settings.OllamaAccess
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.io.File
import it.finanze.app.security.tokenFingerprint as fingerprintOf

/**
 * Dipendenze dell'app, costruite a mano. Database, token e chiave delle immagini esistono solo dopo lo
 * sblocco: al blocco si svuotano i ViewModel della sessione, si fermano sync e giri di immagini in corso,
 * poi si chiudono archivio delle immagini e database e il token esce dalla memoria.
 */
class AppContainer(private val context: Context, scope: CoroutineScope) {

    val prefs = UserPrefs(context.getSharedPreferences("moneta_prefs", Context.MODE_PRIVATE))
    val lock = AppLock(
        clock = { SystemClock.elapsedRealtime() },
        timeoutMs = { prefs.lockTimeoutSeconds * 1000L },
        scope = scope,
    )
    private val cipher = KeystoreCipher()
    val secrets = SecretStore(context.noBackupFilesDir, cipher)
    private val syncJobs = SyncJobs(scope)

    /**
     * Sessione (nome e password) per foto e icone personalizzate. L'account atteso è quello del profilo
     * letto dal pull; senza, quello della sessione già salvata; senza nemmeno quella, nessun controllo.
     */
    val sessions: SessionManager = SessionManager(secrets, EzbSessionApi(), { System.currentTimeMillis() / 1000 }) {
        database()?.metadataDao()?.get(MetaKeys.PROFILE_USERNAME)
            ?: (sessions.status.value as? SessionStatus.Valid)?.username
    }

    /** "Accedi senza login" o "Esci" scelti per il blocco in corso: sopravvive alla ricreazione dell'Activity. */
    val loginSkip = LoginSkip()

    /** Chi tiene il database aperto (la shell con i suoi ViewModel) si registra qui per il blocco. */
    val session = SessionHooks()

    private var db: FinanzeDatabase? = null
    /** Modello sul telefono per la bozza (scaricato o importato dall'utente). */
    val models = ModelStore(File(context.filesDir, "modello"))
    private var runtime: LiteRtRuntime? = null
    private var runtimePath: String? = null

    private val runtimeLock = Any()

    /** Il modello caricato per il file installato; ne tiene uno solo e lo sostituisce se il file cambia. */
    fun currentRuntime(): LiteRtRuntime? = synchronized(runtimeLock) {
        val m = models.installed() ?: return null
        runtime?.takeIf { runtimePath == m.file.path } ?: LiteRtRuntime(m.file.path, context.cacheDir.path).also {
            runtime?.close()
            runtime = it
            runtimePath = m.file.path
        }
    }

    /** Elimina il modello installato, dopo averlo tolto dalla memoria. */
    fun deleteModel() = synchronized(runtimeLock) {
        closeRuntime()
        models.delete()
    }

    /** Bozze in sospeso del database [db] della sessione. */
    fun draftRepository(db: FinanzeDatabase) = DraftRepository(db = { db }, images = images)

    /** Al blocco il modello esce dalla memoria. */
    private fun closeRuntime() = synchronized(runtimeLock) {
        runtime?.close()
        runtime = null
        runtimePath = null
    }

    private val onDeviceEngine: DraftEngine = OnDeviceEngine(
        ocr = ::recognizeText,
        runtime = ::currentRuntime,
        rules = RuleParser(),
    )

    /** Gemini solo se scelto e dopo l'avviso accettato; altrimenti nessuna richiesta esce verso Google. */
    private val geminiEngine = GeminiEngine(GeminiEngine.BASE_URL.toHttpUrl(), key = { secrets.loadGeminiKey() })

    private val ollamaClient = OllamaEngine.defaultClient()

    /**
     * Valore dell'header di accesso al PC di casa, letto allo sblocco: dopo pochi minuti il Keystore chiede di nuovo
     * l'impronta, e la coda delle bozze deve poterlo usare finché l'app è sbloccata. Esce dalla memoria al blocco.
     */
    @Volatile private var ollamaHeaderValue: String? = null

    /** Il PC di casa con le preferenze salvate; null se mancano indirizzo (o non è ammesso) o modello. */
    fun ollamaEngine(): OllamaEngine? {
        val url = ollamaUrl(prefs.ollamaUrl) ?: return null
        val model = prefs.ollamaModel.trim().takeIf { it.isNotEmpty() } ?: return null
        return OllamaEngine(url, model, header = ::ollamaHeader, vision = prefs.ollamaVision, ocr = ::recognizeText, client = ollamaClient)
    }

    private fun ollamaHeader(): Pair<String, String>? {
        val name = prefs.ollamaHeaderName.trim().takeIf { it.isNotEmpty() } ?: return null
        return ollamaHeaderValue?.let { name to it }
    }

    /** Salva (o, vuoto, cancella) il valore dell'header di accesso. Può lanciare SecretError. */
    fun saveOllamaHeader(value: String) {
        val v = value.trim()
        if (v.isEmpty()) secrets.clearOllamaHeader() else secrets.saveOllamaHeader(v)
        ollamaHeaderValue = v.ifEmpty { null }
    }

    /** Per le impostazioni del PC di casa. */
    val ollamaAccess = object : OllamaAccess {
        override fun engine() = ollamaEngine()
        override fun hasHeader() = secrets.hasOllamaHeader()
        override fun saveHeader(value: String) = saveOllamaHeader(value)
    }

    /** Il motore della bozza scelto nelle impostazioni; il PC di casa senza indirizzo o modello fallisce e passa al telefono. */
    private fun draftEngine(): DraftEngine = when (prefs.engine) {
        UserPrefs.ENGINE_GEMINI -> if (prefs.geminiWarningAccepted) geminiEngine else onDeviceEngine
        UserPrefs.ENGINE_OLLAMA -> ollamaEngine() ?: OllamaEngine.unconfigured
        else -> onDeviceEngine
    }

    /** Bozze aperte in una pagina: la coda delle bozze in attesa non le tocca. */
    private val openDrafts = OpenDrafts()

    /** ViewModel della bozza per il database [db] della sessione; il motore si sceglie a ogni analisi. */
    fun draftFactory(db: FinanzeDatabase): ViewModelProvider.Factory = viewModelFactory {
        initializer {
            // Registrato dopo quello della shell: il ViewModel è già svuotato quando il modello si chiude
            val chiudi = object : () -> Unit {
                override fun invoke() {
                    closeRuntime()
                    session.remove(this)
                }
            }
            session.add(chiudi)
            DraftViewModel(
                engineFor = ::draftEngine,
                fallback = onDeviceEngine,
                catalog = { loadCatalog(db) },
                repo = draftRepository(db),
                writer = writer,
                clock = { System.currentTimeMillis() },
                open = openDrafts,
            )
        }
    }

    val writer = LocalWriter(
        db = ::database,
        clock = { System.currentTimeMillis() / 1000 },
        deletePhoto = { images.delete(it) },
        saveImage = { path, bytes -> images.write(path, bytes) },
    )
    private var token: String? = null
    private var runner: SyncRunner? = null

    private val imagesDir = File(context.noBackupFilesDir, "immagini")

    /** Foto e icone personalizzate salvate, cifrate: leggibili solo da sbloccato. */
    val images = ImageStore(imagesDir)

    /** Giro delle immagini con la sessione; `fetchOne` scarica una foto aperta a mano. */
    val imageSync = ImageSync(
        db = ::database,
        store = images,
        remote = EzbImageRemote(),
        sessions = sessions,
        clock = { System.currentTimeMillis() / 1000 },
        retentionDays = { prefs.photoRetentionDays },
    )

    /** Bozze in attesa del PC di casa: si riprovano solo con il PC scelto come motore e ad app sbloccata. */
    private val draftQueue = DraftQueue(
        db = ::database,
        images = images,
        engine = { if (prefs.engine == UserPrefs.ENGINE_OLLAMA) ollamaEngine() else null },
        catalog = ::loadCatalog,
        open = openDrafts,
    )

    /** Il giro ogni 2 minuti delle bozze in attesa; il blocco lo ferma con le sync. */
    private var draftRetries: Job? = null

    /** "Riprova ora", o la rete tornata: un giro sulle bozze in attesa se l'app è sbloccata. Il blocco lo ferma. */
    fun retryWaitingDrafts() {
        if (lock.locked.value) return
        syncJobs.launch { draftQueue.retryAll() }
    }

    init {
        context.getSystemService(ConnectivityManager::class.java)?.registerDefaultNetworkCallback(
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = retryWaitingDrafts()
            },
        )
    }

    /**
     * Foto degli scontrini (spec 3b.1 §7.3) e icone personalizzate delle persone (spec 3b.2 §5.4) dall'archivio delle
     * immagini, caricate con la sessione.
     */
    private val receiptPictures = object : PictureUploads {
        override fun read(path: String) = images.read(path)
        override fun delete(path: String) = images.delete(path)
        override fun write(path: String, bytes: ByteArray) = images.write(path, bytes)
        override fun sessionToken() = sessions.token()
        override fun sessionRejected(token: String) {
            sessions.markExpired(token)
        }
    }

    /**
     * Lucchetto e stato di tutti i runner, per tutta la vita del processo: un runner nuovo (dopo un
     * cambio di token) non parte finché il giro di quello vecchio non è finito.
     */
    private val syncGate = Mutex()
    private val syncStateFlow = MutableStateFlow<SyncState>(SyncState.Idle)

    /** Esito dell'ultimo giro di sync, qualunque runner l'abbia fatto. */
    val syncState: StateFlow<SyncState> = syncStateFlow.asStateFlow()

    /** Il telefono ha PIN, sequenza, password o impronta: senza, la chiave Keystore non si può creare. */
    fun deviceIsSecure(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /**
     * Da chiamare subito dopo uno sblocco riuscito (impronta o PIN): apre il database cifrato e
     * legge il token. Può lanciare SecretError (chiave invalidata o segreti illeggibili).
     */
    @Synchronized
    fun onUnlocked() {
        if (db == null) db = FinanzeDatabase.create(context, secrets.dbPassphrase())
        if (token == null) token = secrets.loadToken()
        images.open(ImageCrypto(ImageCrypto.keyFrom(secrets.dbPassphrase())))
        sessions.onUnlocked()
        ollamaHeaderValue = try {
            secrets.loadOllamaHeader()
        } catch (_: SecretError) {
            null
        }
        syncJobs.resume()
        // Bozze in attesa del PC: subito e poi ogni 2 minuti, finché l'app resta sbloccata
        if (draftRetries?.isActive != true) {
            draftRetries = syncJobs.launch {
                while (true) {
                    draftQueue.retryAll()
                    delay(DRAFT_RETRY_MS)
                }
            }
        }
        // Fuori dal syncGate: il rinnovo della sessione non fa aspettare né è fatto aspettare dalla sync
        syncJobs.launch { sessions.refresh() }
        lock.unlocked()
    }

    /**
     * Svuota i ViewModel della sessione, ferma le sync e aspetta che finiscano, poi chiude il
     * database e dimentica il token. L'ordine conta: nessuno deve più interrogare il database chiuso.
     */
    suspend fun lockAndClose() {
        session.beforeClose()
        syncJobs.stopAndJoin()
        images.close()
        ImageMemory.clear()
        synchronized(this) {
            runner = null
            token = null
            sessions.onLocked()
            ollamaHeaderValue = null
            db?.close()
            db = null
        }
    }

    @Synchronized
    fun database(): FinanzeDatabase? = db

    fun hasToken(): Boolean = secrets.hasToken()

    /** Impronta del token in uso (lunghezza e hash parziale), per la diagnostica. Mai il token. */
    @Synchronized
    fun tokenFingerprint(): String? = token?.let { t -> fingerprintOf(t) }

    /** Salva un token già accettato dal server. Può lanciare SecretError.NeedsUnlock. */
    @Synchronized
    fun saveToken(newToken: String) {
        secrets.saveToken(newToken)
        token = newToken
        runner = null
    }

    /**
     * Prova un token candidato con un download vero, senza salvarlo.
     * In fila con i giri di sync (stesso Mutex): un pull non deve mai vedere un invio in corso.
     */
    suspend fun tryToken(candidate: String): SyncState = syncGate.withLock {
        val database = database() ?: return@withLock SyncState.Error("App bloccata")
        PullSync(database, EzbRemoteSource(EzbClient(EzbConfigs.lan(candidate)))).pull()
    }

    /**
     * Sync (invio e download) verso il server di casa; null se l'app è bloccata o manca il token.
     * Uno solo per sessione: il suo Mutex tiene in fila ogni giro, da qualunque parte arrivi.
     */
    @Synchronized
    fun syncRunner(): SyncRunner? {
        runner?.let { return it }
        val database = db ?: return null
        val t = token ?: return null
        val remote = EzbRemoteSource(EzbClient(EzbConfigs.lan(t)))
        val clock = { System.currentTimeMillis() / 1000 }
        val push = PushSync(database, remote, remote, clock, holdSeconds = { prefs.undoSeconds.toLong() }, pictures = receiptPictures)
        return SyncRunner(push, PullSync(database, remote, clock), database, clock, syncGate, syncStateFlow).also { runner = it }
    }

    /** Avvia un giro di sync se l'app è sbloccata: invio della coda, download se i dati sono vecchi (o se [force]). */
    fun requestSync(force: Boolean = false) {
        if (lock.locked.value) return
        syncJobs.launch {
            val esito = syncRunner()?.run(force)
            if (esito is SyncState.Done) {
                sessions.refresh()
                requestImages()
            }
        }
    }

    /**
     * Avvia un giro di immagini (dopo una sync riuscita o un login) se l'app è sbloccata. Fuori dal
     * syncGate: non aspetta la sync e non ne cambia l'esito. Il blocco lo ferma come le sync.
     */
    fun requestImages() {
        if (lock.locked.value) return
        syncJobs.launch { imageSync.run() }
    }

    /** Cancella tutto ciò che è sul telefono: database, immagini, token, chiave, lavori pianificati. */
    suspend fun resetAll() {
        lock.lock()
        lockAndClose()
        context.deleteDatabase(FinanzeDatabase.FILE_NAME)
        imagesDir.deleteRecursively()
        sessions.clearLocal()
        loginSkip.clear()
        secrets.wipe()
        cipher.deleteKey()
        WorkManager.getInstance(context).cancelUniqueWork(SyncWorker.NAME)
    }

    private companion object {
        const val DRAFT_RETRY_MS = 2 * 60_000L
    }
}
