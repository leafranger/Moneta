package it.finanze.app

import it.finanze.app.data.local.ImageKind
import it.finanze.app.images.ImageCrypto
import it.finanze.app.images.ImageStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

// Archivio delle immagini: file cifrati, scritti per intero o per niente, leggibili solo da aperto
class ImageStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    private val dir by lazy { File(tmp.root, "immagini") }
    private val store by lazy { ImageStore(dir).apply { open(ImageCrypto(ByteArray(32) { 7 })) } }
    private val foto = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)

    private fun tuttiIFile() = dir.walkTopDown().filter { it.isFile }.toList()

    @Test
    fun scriveLeggeEChiude() {
        val prima = store.version.value
        store.write("pictures/1.jpg", foto)
        assertArrayEquals(foto, store.read("pictures/1.jpg"))
        assertFalse(File(dir, "pictures/1.jpg").readBytes().contentEquals(foto))
        assertNull(store.read("pictures/2.jpg"))
        store.close()
        assertNull(store.read("pictures/1.jpg"))
        assertTrue(store.version.value >= prima + 2)
    }

    @Test
    fun percorsoNonValidoSiLeggeComeAssente() {
        store.write("pictures/1.jpg", foto)
        assertNull(store.read(""))
        assertNull(store.read("../fuori.jpg"))
        assertNull(store.read("pictures/../../fuori.jpg"))
    }

    @Test
    fun nessunTmpDopoLaScrittura() {
        store.write("pictures/1.jpg", foto)
        store.write("pictures/1.jpg", foto + foto)
        assertEquals(listOf("1.jpg"), tuttiIFile().map { it.name })
        assertArrayEquals(foto + foto, store.read("pictures/1.jpg"))
    }

    @Test
    fun erroreAMetaNonLasciaIlFile() {
        // Chiave di lunghezza non valida: la cifratura fallisce dopo la creazione del .tmp
        val rotto = ImageStore(dir).apply { open(ImageCrypto(ByteArray(5))) }
        assertThrows(Exception::class.java) { rotto.write("pictures/1.jpg", foto) }
        assertEquals(emptyList<File>(), tuttiIFile())
    }

    @Test
    fun cancellaSoloIlTipo() {
        store.write("pictures/1.jpg", foto)
        store.write("icons/2.png", foto)
        store.deleteAll(ImageKind.PICTURE)
        assertNull(store.read("pictures/1.jpg"))
        assertArrayEquals(foto, store.read("icons/2.png"))
        store.delete("icons/2.png")
        assertNull(store.read("icons/2.png"))
    }

    @Test
    fun percorsoFuoriDallaCartella() {
        assertThrows(IllegalArgumentException::class.java) { store.write("pictures/../../fuori.jpg", foto) }
    }
}
