package it.finanze.app.images

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cifratura dei file delle immagini: AES/GCM con IV casuale di 12 byte in testa al file e tag di 128 bit.
 * Un file alterato non si decifra (AEADBadTagException). La chiave non compare in [toString].
 */
class ImageCrypto(key: ByteArray) {

    private val key = SecretKeySpec(key, "AES")
    private val random = SecureRandom()

    /** IV seguito dal testo cifrato. */
    fun encrypt(plain: ByteArray): ByteArray {
        val iv = ByteArray(IV_BYTES).also(random::nextBytes)
        val cipher = Cipher.getInstance(TRANSFORMATION).apply { init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv)) }
        return iv + cipher.doFinal(plain)
    }

    fun decrypt(blob: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORMATION)
            .apply { init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, blob, 0, IV_BYTES)) }
        return cipher.doFinal(blob, IV_BYTES, blob.size - IV_BYTES)
    }

    override fun toString() = "ImageCrypto"

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val IV_BYTES = 12
        private const val TAG_BITS = 128

        /**
         * Chiave delle immagini derivata dalla passphrase del database (HMAC-SHA256 di un testo fisso):
         * si legge solo dopo lo sblocco, come il database, e cambia con lui a ogni reset.
         */
        fun keyFrom(dbPassphrase: ByteArray): ByteArray =
            Mac.getInstance("HmacSHA256").run {
                init(SecretKeySpec(dbPassphrase, "HmacSHA256"))
                doFinal("moneta-immagini-v1".toByteArray(Charsets.UTF_8))
            }
    }
}
