package it.finanze.app.security

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Stato di blocco dell'app. Parte bloccata; si sblocca dopo impronta o PIN; si riblocca se resta
 * in background più di [timeoutMs] (5 minuti, come la validità della chiave Keystore).
 *
 * @param clock tempo monotono in millisecondi (SystemClock.elapsedRealtime in produzione).
 */
class AppLock(private val clock: () -> Long, private val timeoutMs: Long = 300_000) {

    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var backgroundSince: Long? = null

    fun unlocked() {
        _locked.value = false
    }

    fun lock() {
        _locked.value = true
    }

    fun onBackground() {
        backgroundSince = clock()
    }

    fun onForeground() {
        val since = backgroundSince ?: return
        backgroundSince = null
        if (clock() - since > timeoutMs) lock()
    }
}
