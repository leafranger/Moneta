package it.finanze.app

import it.finanze.app.security.tokenFingerprint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

// L'impronta permette di confrontare due token senza mostrarli
class TokenFingerprintTest {

    @Test
    fun formatoLunghezzaEHash() {
        // sha256("abc") = ba7816bf...
        assertEquals("3 caratteri · ba7816bf", tokenFingerprint("abc"))
    }

    @Test
    fun tokenDiversiImprontaDiversa() {
        assertNotEquals(tokenFingerprint("ebk-ak-123"), tokenFingerprint("ebk-ak-12"))
    }

    @Test
    fun nonContieneIlToken() {
        assertFalse(tokenFingerprint("ebk-ak-segretissimo").contains("ebk"))
    }
}
