package it.finanze.app

import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.security.SecretCipher
import it.finanze.app.security.SecretError
import it.finanze.app.security.SecretStore
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

// Token e chiave del database stanno su disco solo cifrati; gli errori del Keystore diventano chiari
@RunWith(AndroidJUnit4::class)
class SecretStoreTest {

    @get:Rule val tmp = TemporaryFolder()

    /** Cifrario finto: XOR, sufficiente a verificare che su disco non finisca il testo in chiaro. */
    private class XorCipher : SecretCipher {
        override fun encrypt(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun decrypt(blob: ByteArray) = encrypt(blob)
    }

    private class FailingCipher(private val error: Exception) : SecretCipher {
        override fun encrypt(plain: ByteArray): ByteArray = throw error
        override fun decrypt(blob: ByteArray): ByteArray = throw error
    }

    private fun store(cipher: SecretCipher = XorCipher()) = SecretStore(tmp.root, cipher)

    @Test
    fun tokenAndataERitorno() {
        val s = store()
        s.saveToken("ebk-x")
        assertEquals("ebk-x", s.loadToken())
        assertTrue(s.hasToken())
        val suDisco = tmp.root.resolve("token.bin").readBytes()
        assertFalse(String(suDisco, Charsets.ISO_8859_1).contains("ebk-x"))
    }

    @Test
    fun chiaveGeminiCifrata() {
        val s = store()
        assertTrue(s.loadGeminiKey() == null)
        s.saveGeminiKey("AIza-x")
        assertEquals("AIza-x", s.loadGeminiKey())
        assertFalse(String(tmp.root.resolve("gemini.bin").readBytes(), Charsets.ISO_8859_1).contains("AIza-x"))
        s.clearGeminiKey()
        assertTrue(s.loadGeminiKey() == null)
        s.saveGeminiKey("AIza-y")
        s.wipe()
        assertTrue(s.loadGeminiKey() == null)
    }

    @Test
    fun headerOllamaCifrato() {
        val s = store()
        assertTrue(s.loadOllamaHeader() == null)
        assertFalse(s.hasOllamaHeader())
        s.saveOllamaHeader("valore-x")
        assertEquals("valore-x", s.loadOllamaHeader())
        assertTrue(s.hasOllamaHeader())
        assertFalse(String(tmp.root.resolve("ollama.bin").readBytes(), Charsets.ISO_8859_1).contains("valore-x"))
        s.clearOllamaHeader()
        assertTrue(s.loadOllamaHeader() == null)
        s.saveOllamaHeader("valore-y")
        s.wipe()
        assertTrue(s.loadOllamaHeader() == null)
    }

    @Test
    fun passphraseStabile() {
        val s = store()
        val a = s.dbPassphrase()
        assertEquals(32, a.size)
        assertArrayEquals(a, s.dbPassphrase())
        assertArrayEquals(a, store().dbPassphrase())
    }

    @Test
    fun wipeCancellaTutto() {
        val s = store()
        s.saveToken("ebk-x")
        val prima = s.dbPassphrase()
        s.wipe()
        assertFalse(s.hasToken())
        assertTrue(s.loadToken() == null)
        assertFalse(prima.contentEquals(s.dbPassphrase()))
    }

    @Test
    fun sessioneCifrataEWipe() {
        val s = store()
        s.saveSession("{\"token\":\"sess-x\"}")
        assertEquals("{\"token\":\"sess-x\"}", s.loadSession())
        assertFalse(String(tmp.root.resolve("session.bin").readBytes(), Charsets.ISO_8859_1).contains("sess-x"))
        s.wipe()
        assertTrue(s.loadSession() == null)
    }

    @Test
    fun clearSessionNonUsaIlKeystore() {
        store().saveSession("x")
        store(FailingCipher(UserNotAuthenticatedException())).clearSession()
        assertFalse(tmp.root.resolve("session.bin").exists())
    }

    @Test
    fun chiaveInvalidataTradotta() {
        val s = store(FailingCipher(KeyPermanentlyInvalidatedException("x")))
        assertThrows(SecretError.KeyInvalidated::class.java) { s.saveToken("t") }
    }

    @Test
    fun fileRovinatoTradotto() {
        val s = store(FailingCipher(javax.crypto.AEADBadTagException("tag")))
        tmp.root.resolve("token.bin").writeBytes(byteArrayOf(1, 2, 3))
        assertThrows(SecretError.Corrupt::class.java) { s.loadToken() }
    }

    @Test
    fun serveSbloccoTradotto() {
        val s = store(FailingCipher(UserNotAuthenticatedException()))
        assertThrows(SecretError.NeedsUnlock::class.java) { s.dbPassphrase() }
    }
}
