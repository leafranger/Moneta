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
    private val move: (File, File) -> Boolean = { from, to -> from.renameTo(to) },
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

    /**
     * Copia il modello da [uri] (un file scelto dall'utente) e lo installa se l'hash torna; altrimenti non resta nulla.
     * Senza [expectedSha256] l'hash si calcola e si tiene quello del file.
     */
    suspend fun import(uri: InputStream, expectedSha256: String?): Result<ModelInfo> = withContext(io) {
        catching {
            dir.mkdirs()
            importPart.delete()
            val digest = MessageDigest.getInstance("SHA-256")
            uri.use { input -> FileOutputStream(importPart).use { out -> copy(input, out, digest) {} } }
            val hash = hex(digest.digest())
            if (expectedSha256 != null && !hash.equals(expectedSha256.trim(), ignoreCase = true)) throw IOException(MISMATCH)
            install(importPart, hash)
        }.onFailure { importPart.delete() }
    }

    /**
     * Scarica il modello da [url], riprendendo la parte già scaricata. [onProgress] riceve byte scaricati e totali
     * (-1 se il server non lo dice). Se l'hash non torna la parte si cancella e il prossimo tentativo riparte da zero.
     */
    suspend fun download(url: String, sha256: String, onProgress: (Long, Long) -> Unit): Result<ModelInfo> = withContext(io) {
        catching {
            dir.mkdirs()
            // Al massimo due giri: se la parte già scaricata risulta rovinata si riparte una volta da zero
            var info: ModelInfo? = null
            for (attempt in 0..1) {
                info = downloadOnce(url, sha256, onProgress)
                if (info != null) break
            }
            info ?: throw IOException("Download non riuscito")
        }
    }

    /** Un tentativo di download; null se la parte già scaricata era rovinata ed è stata cancellata. */
    private suspend fun downloadOnce(url: String, sha256: String, onProgress: (Long, Long) -> Unit): ModelInfo? {
        val digest = MessageDigest.getInstance("SHA-256")
        var from = downloadPart.takeIf { it.isFile }?.length() ?: 0L
        val request = Request.Builder().url(url).apply { if (from > 0) header("Range", "bytes=$from-") }.build()
        http.newCall(request).execute().use { response ->
            val body = response.body ?: throw IOException("Risposta vuota")
            when (response.code) {
                // La parte c'è già tutta: si installa se l'hash torna, altrimenti si riparte da zero
                416 -> if (from > 0) {
                    downloadPart.inputStream().use { copy(it, null, digest) {} }
                    return if (matches(digest, sha256)) install(downloadPart, sha256) else null.also { downloadPart.delete() }
                } else {
                    throw IOException("Download non riuscito: HTTP 416")
                }
                206 -> {
                    val start = response.header("Content-Range")?.removePrefix("bytes ")?.substringBefore('-')?.toLongOrNull()
                    if (start != from) {
                        downloadPart.delete()
                        throw IOException("Il server non ha ripreso dal punto giusto")
                    }
                    downloadPart.inputStream().use { copy(it, null, digest) {} }
                }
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
        if (!matches(digest, sha256)) {
            downloadPart.delete()
            throw IOException(MISMATCH)
        }
        return install(downloadPart, sha256)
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

    private fun matches(digest: MessageDigest, expected: String): Boolean =
        hex(digest.digest()).equals(expected.trim(), ignoreCase = true)

    /**
     * Mette [part], già controllato, al posto del modello. Il modello di prima si sposta da parte e torna al suo posto
     * se lo scambio non riesce: un errore non lascia mai il telefono senza il modello che funzionava.
     */
    private fun install(part: File, sha: String): ModelInfo {
        val hash = sha.trim().lowercase()
        val old = File(dir, "modello.old")
        old.delete()
        if (model.exists() && !move(model, old)) throw IOException("Impossibile installare il modello")
        if (!move(part, model)) {
            if (old.exists()) move(old, model)
            throw IOException("Impossibile installare il modello")
        }
        hashFile.writeText(hash)
        old.delete()
        return ModelInfo(model, model.length(), hash)
    }

    private inline fun <T> catching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    companion object {
        private const val MISMATCH = "Il file non corrisponde al modello atteso"

        /** La cartella del modello: privata dell'app ed esclusa dal backup. */
        fun appDir(context: Context): File = File(context.noBackupFilesDir, "modello")
    }
}
