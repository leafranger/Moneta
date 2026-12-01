package it.finanze.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.security.KeystoreCipher
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

// Keystore vero dell'emulatore. Senza autenticazione: l'emulatore non ha un'impronta registrata.
@RunWith(AndroidJUnit4::class)
class KeystoreCipherTest {

    private val cipher = KeystoreCipher(alias = "finanze_test", requireAuth = false)

    @After
    fun pulisci() = cipher.deleteKey()

    @Test
    fun andataERitorno() {
        val testo = "ebk-segreto".toByteArray()
        assertArrayEquals(testo, cipher.decrypt(cipher.encrypt(testo)))
    }

    @Test
    fun ivCasuale() {
        val testo = "stesso testo".toByteArray()
        assertFalse(cipher.encrypt(testo).contentEquals(cipher.encrypt(testo)))
    }
}
