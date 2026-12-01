package it.finanze.app

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.work.WorkManager
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.remote.EzbRemoteSource
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.security.AppLock
import it.finanze.app.security.KeystoreCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.PullWorker
import it.finanze.app.sync.SyncJobs
import it.finanze.app.sync.SyncState
import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbConfigs
import kotlinx.coroutines.CoroutineScope
import it.finanze.app.security.tokenFingerprint as fingerprintOf

/**
 * Dipendenze dell'app, costruite a mano. Database e token esistono solo dopo lo sblocco:
 * al blocco si svuotano i ViewModel della sessione, si fermano le sync in corso, poi si chiude il
 * database e il token esce dalla memoria.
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

    /** Chi tiene il database aperto (la shell con i suoi ViewModel) si registra qui per il blocco. */
    val session = SessionHooks()

    private var db: FinanzeDatabase? = null
    val writer = LocalWriter(db = ::database, clock = { System.currentTimeMillis() / 1000 })
    private var token: String? = null
    private var pull: PullSync? = null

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
        syncJobs.resume()
        lock.unlocked()
    }

    /**
     * Svuota i ViewModel della sessione, ferma le sync e aspetta che finiscano, poi chiude il
     * database e dimentica il token. L'ordine conta: nessuno deve più interrogare il database chiuso.
     */
    suspend fun lockAndClose() {
        session.beforeClose()
        syncJobs.stopAndJoin()
        synchronized(this) {
            pull = null
            token = null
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
        pull = null
    }

    /** Prova un token candidato con un download vero, senza salvarlo. */
    suspend fun tryToken(candidate: String): SyncState {
        val database = database() ?: return SyncState.Error("App bloccata")
        return PullSync(database, EzbRemoteSource(EzbClient(EzbConfigs.lan(candidate)))).pull()
    }

    /** Sync verso il server di casa; null se l'app è bloccata o manca il token. */
    @Synchronized
    fun pullSync(): PullSync? {
        pull?.let { return it }
        val database = db ?: return null
        val t = token ?: return null
        return PullSync(database, EzbRemoteSource(EzbClient(EzbConfigs.lan(t)))).also { pull = it }
    }

    /** Avvia un download se l'app è sbloccata e i dati hanno più di 5 minuti (o se [force]). */
    fun requestPull(force: Boolean = false) {
        if (lock.locked.value) return
        syncJobs.launch { pullIfStale(force) }
    }

    private suspend fun pullIfStale(force: Boolean) {
        val sync = pullSync() ?: return
        val database = database() ?: return
        val last = database.metadataDao().get(PullSync.KEY_LAST_PULL)?.toLongOrNull()
        val now = System.currentTimeMillis() / 1000
        if (force || last == null || now - last > STALE_SECONDS) sync.pull()
    }

    /** Cancella tutto ciò che è sul telefono: database, token, chiave, lavori pianificati. */
    suspend fun resetAll() {
        lock.lock()
        lockAndClose()
        context.deleteDatabase(FinanzeDatabase.FILE_NAME)
        secrets.wipe()
        cipher.deleteKey()
        WorkManager.getInstance(context).cancelUniqueWork(PullWorker.NAME)
    }

    private companion object {
        const val STALE_SECONDS = 300L
    }
}
