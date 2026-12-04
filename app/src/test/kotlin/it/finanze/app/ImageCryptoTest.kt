package it.finanze.app

import it.finanze.app.images.ImageCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import javax.crypto.AEADBadTagException
import org.junit.Test

// Le immagini sul disco sono cifrate: non si aprono come JPEG o PNG e un file alterato non si decifra
class ImageCryptoTest {

    private val crypto = ImageCrypto(ImageCrypto.keyFrom(ByteArray(32) { it.toByte() }))
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3, 4)
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    @Test
    fun andataERitorno() {
        assertArrayEquals(jpeg, crypto.decrypt(crypto.encrypt(jpeg)))
    }

    @Test
    fun dueCifratureDiverse() {
        assertFalse(crypto.encrypt(jpeg).contentEquals(crypto.encrypt(jpeg)))
    }

    @Test
    fun nonSembraUnaImmagine() {
        val daJpeg = crypto.encrypt(jpeg)
        val daPng = crypto.encrypt(png)
        assertFalse(daJpeg[0] == 0xFF.toByte() && daJpeg[1] == 0xD8.toByte())
        assertFalse(daPng.copyOfRange(0, 4).contentEquals(png.copyOfRange(0, 4)))
    }

    @Test
    fun bloccoAlterato() {
        val blob = crypto.encrypt(jpeg)
        blob[blob.size - 1] = (blob[blob.size - 1].toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { crypto.decrypt(blob) }
    }
}
