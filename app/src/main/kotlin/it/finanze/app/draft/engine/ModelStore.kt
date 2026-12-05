package it.finanze.app.draft.engine

import android.content.Context
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlin.coroutines.cancellation.CancellationException

/** Il modello installato: il file, la sua dimensione e l'hash SHA-256 controllato all'installazione. */
data class ModelInfo(val file: File, val sizeBytes: Long, val sha256: String)

/**
 * La cartella del modello sul telefono, esclusa dal backup ([appDir]). Un file si installa solo se il suo
 * SHA-256 è quello atteso; un download interrotto lascia la parte scaricata e riprende con `Range`.
 * Wi-Fi e permessi sono compito di chi chiama.
 */
class ModelStore(
    private val dir: File,
    private val http: OkHttpClient = OkHttpClient(),
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val model = File(dir, "modello.litertlm")
    private val hashFile = File(dir, "modello.sha256")
    private val importPart = File(dir, "import.part")
    private val downloadPart = File(dir, "download.part")

    fun installed(): ModelInfo? {
        if (!model.isFile) return null
        val sha = hashFile.takeIf { it.isFile }?.readText()?.trim()?.takeIf { it.length == 64 } ?: return null
        return ModelInfo(model, model.length(), sha)
    }

    /** Copia il modello da [uri] (un file scelto dall'utente) e lo installa se l'hash torna; altrimenti non resta nulla. */
    suspend fun import(uri: InputStream, expectedSha256: String): Result<ModelInfo> = withContext(io) {
        catching {
            dir.mkdirs()
            importPart.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            uri.use { input -> FileOutputStream(importPart).use { out -> copy(input, out, digest) {} } }
            install(importPart, digest, expectedSha256)
        }.onFailure { importPart.delete() }
    }

    /**
     * Scarica il modello da [url], riprendendo la parte già scaricata. [onProgress] riceve byte scaricati e totali
     * (-1 se il server non lo dice). Se l'hash non torna la parte si cancella e il prossimo tentativo riparte da zero.
     */
    suspend fun download(url: String, sha256: String, onProgress: (Long, Long) -> Unit): Result<ModelInfo> = withContext(io) {
        catching {
            dir.mkdirs()
            val digest = MessageDigest.getInstance("SHA-256")
            var from = downloadPart.takeIf { it.isFile }?.length() ?: 0L
            val request = Request.Builder().url(url).apply { if (from > 0) header("Range", "bytes=$from-") }.build()
            http.newCall(request).execute().use { response ->
                val body = response.body ?: throw IOException("Risposta vuota")
                when (response.code) {
                    206 -> downloadPart.inputStream().use { copy(it, null, digest) {} }
                    200 -> from = 0L
                    else -> throw IOException("Download non riuscito: HTTP ${response.code}")
                }
                val total = if (response.code == 206) {
                    response.header("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1L
                } else {
                    body.contentLength()
                }
                FileOutputStream(downloadPart, from > 0).use { out ->
                    var done = from
                    copy(body.byteStream(), out, digest) { n ->
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            install(downloadPart, digest, sha256)
        }
    }

    fun delete() {
        dir.listFiles()?.forEach { it.delete() }
    }

    private suspend fun copy(input: InputStream, out: FileOutputStream?, digest: MessageDigest, onChunk: (Int) -> Unit) {
        val buffer = ByteArray(256 * 1024)
        while (true) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer)
            if (n < 0) break
            digest.update(buffer, 0, n)
            out?.write(buffer, 0, n)
            onChunk(n)
        }
    }

    private fun install(part: File, digest: MessageDigest, expected: String): ModelInfo {
        val sha = digest.digest().joinToString("") { "%02x".format(it) }
        if (!sha.equals(expected.trim(), ignoreCase = true)) {
            part.delete()
            throw IOException("Il file non corrisponde al modello atteso")
        }
        model.delete()
        hashFile.delete()
        if (!part.renameTo(model)) throw IOException("Impossibile installare il modello")
        hashFile.writeText(sha)
        return ModelInfo(model, model.length(), sha)
    }

    private inline fun <T> catching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    companion object {
        /** La cartella del modello: privata dell'app ed esclusa dal backup. */
        fun appDir(context: Context): File = File(context.noBackupFilesDir, "modello")
    }
}
