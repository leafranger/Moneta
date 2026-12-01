package it.finanze.app.security

import java.security.MessageDigest

/**
 * Impronta di un token: lunghezza e primi 8 caratteri esadecimali del suo SHA-256.
 * Serve a confrontare il token salvato su due dispositivi senza mostrarlo.
 */
fun tokenFingerprint(token: String): String {
    val hash = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
    return "${token.length} caratteri · " + hash.take(4).joinToString("") { "%02x".format(it) }
}
