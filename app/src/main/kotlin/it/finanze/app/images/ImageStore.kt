package it.finanze.app.images

import it.finanze.app.data.local.ImageKind
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException

/**
 * Immagini salvate sul telefono, un file cifrato per immagine in [dir] (`noBackupFilesDir/immagini`).
 * Il nome del file è il percorso senza token (`pictures/5.jpg`, `icons/3.png`). Si legge e si scrive
 * solo da aperto, cioè dopo lo sblocco: [close] dimentica la chiave.
 */
class ImageStore(private val dir: File) {

    @Volatile
    private var crypto: ImageCrypto? = null

    private val versionFlow = MutableStateFlow(0)

    /** Cresce a ogni apertura, scrittura, cancellazione o chiusura: chi mostra le immagini rilegge. */
    val version: StateFlow<Int> = versionFlow.asStateFlow()

    fun open(crypto: ImageCrypto) {
        this.crypto = crypto
        bump()
    }

    fun close() {
        crypto = null
        bump()
    }

    /** I byte in chiaro; null se l'archivio è chiuso, il percorso non è valido, il file manca o non si decifra. */
    fun read(path: String): ByteArray? {
        val c = crypto ?: return null
        return try {
            c.decrypt(fileOf(path).readBytes())
        } catch (_: IOException) {
            null
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /**
     * Scrive su un `.tmp` accanto e poi lo rinomina: il file finale c'è intero o non c'è.
     * Lancia IllegalStateException se l'archivio è chiuso.
     */
    fun write(path: String, bytes: ByteArray) {
        val c = checkNotNull(crypto) { "Archivio delle immagini chiuso" }
        val target = fileOf(path)
        val parent = requireNotNull(target.parentFile)
        parent.mkdirs()
        val tmp = File.createTempFile(target.name + ".", ".tmp", parent)
        try {
            tmp.writeBytes(c.encrypt(bytes))
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
        bump()
    }

    fun delete(path: String) {
        fileOf(path).delete()
        bump()
    }

    /** Cancella tutte le immagini di un tipo ([ImageKind]); gli altri tipi restano. */
    fun deleteAll(kind: String) {
        File(dir, folderOf(kind)).deleteRecursively()
        bump()
    }

    /** Percorsi dei file presenti di un tipo, compresi eventuali `.tmp` rimasti da un'interruzione. */
    fun paths(kind: String): Set<String> =
        File(dir, folderOf(kind)).walkTopDown().filter { it.isFile }
            .map { it.relativeTo(dir).invariantSeparatorsPath }
            .toSet()

    private fun folderOf(kind: String) = when (kind) {
        ImageKind.PICTURE -> "pictures"
        ImageKind.ICON -> "icons"
        else -> throw IllegalArgumentException("Tipo di immagine sconosciuto: $kind")
    }

    /** Il file di [path], sempre dentro [dir]. */
    private fun fileOf(path: String): File {
        val file = File(dir, path)
        require(file.canonicalPath.startsWith(dir.canonicalPath + File.separator)) { "Percorso fuori dall'archivio" }
        return file
    }

    private fun bump() = versionFlow.update { it + 1 }
}
