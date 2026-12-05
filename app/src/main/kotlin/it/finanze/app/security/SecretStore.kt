package it.finanze.app.security

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import java.io.File
import java.security.SecureRandom

/** Errori dei segreti, tradotti dalle eccezioni del Keystore. Nessun messaggio contiene segreti. */
sealed class SecretError(message: String, cause: Throwable?) : Exception(message, cause) {
    /** Serve uno sblocco con impronta o PIN (validità della chiave scaduta). */
    class NeedsUnlock(cause: Throwable?) : SecretError("Serve lo sblocco con impronta o PIN", cause)

    /** Impronte o blocco schermo cambiati: la chiave non è più usabile, i dati locali vanno rifatti. */
    class KeyInvalidated(cause: Throwable?) :
        SecretError("La chiave di sicurezza non è più valida: impronte o blocco schermo cambiati", cause)

    /** File dei segreti illeggibile (rovinato o troncato): l'unica via è reimpostare. */
    class Corrupt(cause: Throwable?) : SecretError("I dati di sicurezza dell'app sono illeggibili", cause)
}

/**
 * Token API e passphrase del database, salvati cifrati in [dir] (la cartella `noBackupFilesDir`).
 * In chiaro esistono solo in memoria, per il tempo necessario.
 */
class SecretStore(private val dir: File, private val cipher: SecretCipher) {

    private val tokenFile = File(dir, "token.bin")
    private val dbKeyFile = File(dir, "dbkey.bin")
    private val sessionFile = File(dir, "session.bin")
    private val geminiFile = File(dir, "gemini.bin")
    private val ollamaFile = File(dir, "ollama.bin")

    fun hasToken(): Boolean = tokenFile.exists()

    fun saveToken(token: String) = write(tokenFile, token.toByteArray(Charsets.UTF_8))

    fun loadToken(): String? = if (tokenFile.exists()) String(read(tokenFile), Charsets.UTF_8) else null

    /** Sessione (JSON con il token di sessione), cifrata come il token API. Può lanciare SecretError.NeedsUnlock. */
    fun saveSession(json: String) = write(sessionFile, json.toByteArray(Charsets.UTF_8))

    fun loadSession(): String? = if (sessionFile.exists()) String(read(sessionFile), Charsets.UTF_8) else null

    /** Cancella la sessione. Non usa il Keystore: funziona anche a chiave scaduta. */
    fun clearSession() {
        sessionFile.delete()
    }

    /** Chiave dell'API di Gemini (opzione di prova), cifrata come il token API. */
    fun saveGeminiKey(key: String) = write(geminiFile, key.toByteArray(Charsets.UTF_8))

    fun loadGeminiKey(): String? = if (geminiFile.exists()) String(read(geminiFile), Charsets.UTF_8) else null

    /** Cancella la chiave di Gemini. Non usa il Keystore. */
    fun clearGeminiKey() {
        geminiFile.delete()
    }

    /** Valore dell'header di accesso al PC di casa (Ollama), cifrato come il token API. */
    fun saveOllamaHeader(value: String) = write(ollamaFile, value.toByteArray(Charsets.UTF_8))

    fun loadOllamaHeader(): String? = if (ollamaFile.exists()) String(read(ollamaFile), Charsets.UTF_8) else null

    /** Il valore dell'header è salvato. Non usa il Keystore. */
    fun hasOllamaHeader(): Boolean = ollamaFile.exists()

    /** Cancella il valore dell'header. Non usa il Keystore. */
    fun clearOllamaHeader() {
        ollamaFile.delete()
    }

    /** Passphrase del database: 32 byte casuali generati al primo uso e poi sempre gli stessi. */
    fun dbPassphrase(): ByteArray {
        if (dbKeyFile.exists()) return read(dbKeyFile)
        val fresh = ByteArray(32).also { SecureRandom().nextBytes(it) }
        write(dbKeyFile, fresh)
        return fresh
    }

    /** Cancella token, sessione e passphrase. Il database cifrato con la vecchia passphrase diventa inutilizzabile. */
    fun wipe() {
        tokenFile.delete()
        dbKeyFile.delete()
        sessionFile.delete()
        geminiFile.delete()
        ollamaFile.delete()
    }

    private fun write(file: File, plain: ByteArray) {
        val blob = keystore { cipher.encrypt(plain) }
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeBytes(blob)
        check(tmp.renameTo(file) || (file.delete() && tmp.renameTo(file))) { "Impossibile salvare ${file.name}" }
    }

    private fun read(file: File): ByteArray = keystore { cipher.decrypt(file.readBytes()) }

    private fun <T> keystore(block: () -> T): T = try {
        block()
    } catch (e: KeyPermanentlyInvalidatedException) {
        throw SecretError.KeyInvalidated(e)
    } catch (e: UserNotAuthenticatedException) {
        throw SecretError.NeedsUnlock(e)
    } catch (e: java.security.GeneralSecurityException) {
        throw SecretError.Corrupt(e)
    } catch (e: IllegalArgumentException) {
        throw SecretError.Corrupt(e)
    } catch (e: java.io.IOException) {
        throw SecretError.Corrupt(e)
    }
}
