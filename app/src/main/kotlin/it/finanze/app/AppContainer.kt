package it.finanze.app

import android.app.KeyguardManager
import android.content.Context
import android.os.SystemClock
import androidx.work.WorkManager
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.remote.EzbRemoteSource
import it.finanze.app.security.AppLock
import it.finanze.app.security.KeystoreCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.security.tokenFingerprint as fingerprintOf
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.PullWorker
import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbConfigs

/**
 * Dipendenze dell'app, costruite a mano. Database e token esistono solo dopo lo sblocco:
 * al blocco il database viene chiuso e il token tolto dalla memoria.
 */
class AppContainer(private val context: Context) {

    val lock = AppLock(clock = { SystemClock.elapsedRealtime() })
    private val cipher = KeystoreCipher()
    val secrets = SecretStore(context.noBackupFilesDir, cipher)

    private var db: FinanzeDatabase? = null
    private var token: String? = null
    private var pull: PullSync? = null

    /** Il telefono ha PIN, sequenza, password o impronta: senza, la chiave Keystore non si può creare. */
    fun deviceIsSecure(): Boolean = context.getSystemService(KeyguardManager::class.java).isDeviceSecure

    /**
     * Da chiamare subito dopo uno sblocco riuscito (impronta o PIN): apre il database cifrato e
     * legge il token. Può lanciare SecretError.KeyInvalidated se le impronte sono cambiate.
     */
    @Synchronized
    fun onUnlocked() {
        if (db == null) db = FinanzeDatabase.create(context, secrets.dbPassphrase())
        if (token == null) token = secrets.loadToken()
        lock.unlocked()
    }

    @Synchronized
    fun onLocked() {
        pull = null
        token = null
        db?.close()
        db = null
    }

    @Synchronized
    fun database(): FinanzeDatabase? = db

    fun hasToken(): Boolean = secrets.hasToken()

    /** Impronta del token in uso (lunghezza e hash parziale), per la diagnostica. Mai il token. */
    @Synchronized
    fun tokenFingerprint(): String? = token?.let { t -> fingerprintOf(t) }

    /** Salva un nuovo token (app sbloccata). La sync successiva userà il nuovo token. */
    @Synchronized
    fun saveToken(newToken: String) {
        secrets.saveToken(newToken)
        token = newToken
        pull = null
    }

    /** Sync verso il server di casa; null se l'app è bloccata o manca il token. */
    @Synchronized
    fun pullSync(): PullSync? {
        pull?.let { return it }
        val database = db ?: return null
        val t = token ?: return null
        return PullSync(database, EzbRemoteSource(EzbClient(EzbConfigs.lan(t)))).also { pull = it }
    }

    /**
     * Scarica dal server se l'ultimo download ha più di 5 minuti (o se [force]).
     * Non fa nulla se l'app è bloccata o manca il token.
     */
    suspend fun pullIfStale(force: Boolean = false) {
        val sync = pullSync() ?: return
        val database = database() ?: return
        val last = database.metadataDao().get(PullSync.KEY_LAST_PULL)?.toLongOrNull()
        val now = System.currentTimeMillis() / 1000
        if (force || last == null || now - last > STALE_SECONDS) sync.pull()
    }

    /** Cancella tutto ciò che è sul telefono: database, token, chiave, lavori pianificati. */
    @Synchronized
    fun resetAll() {
        onLocked()
        context.deleteDatabase(FinanzeDatabase.FILE_NAME)
        secrets.wipe()
        cipher.deleteKey()
        WorkManager.getInstance(context).cancelUniqueWork(PullWorker.NAME)
        lock.lock()
    }

    private companion object {
        const val STALE_SECONDS = 300L
    }
}
