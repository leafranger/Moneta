package it.finanze.app.security

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Stato di blocco dell'app. Parte bloccata; si sblocca dopo impronta o PIN; si riblocca dopo
 * [timeoutMs] in background (5 minuti, come la validità della chiave Keystore).
 *
 * Con [scope] il blocco scatta allo scadere del tempo anche se l'utente non torna nell'app,
 * così il database si chiude e il token esce dalla memoria. Senza [scope] (test semplici) si
 * controlla solo al ritorno in primo piano.
 *
 * @param clock tempo monotono in millisecondi (SystemClock.elapsedRealtime in produzione).
 */
class AppLock(
    private val clock: () -> Long,
    private val timeoutMs: Long = 300_000,
    private val scope: CoroutineScope? = null,
) {

    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private var backgroundSince: Long? = null
    private var timer: Job? = null

    fun unlocked() {
        _locked.value = false
    }

    fun lock() {
        _locked.value = true
    }

    fun onBackground() {
        backgroundSince = clock()
        timer?.cancel()
        timer = scope?.launch {
            delay(timeoutMs)
            lock()
        }
    }

    fun onForeground() {
        timer?.cancel()
        timer = null
        val since = backgroundSince ?: return
        backgroundSince = null
        if (clock() - since > timeoutMs) lock()
    }
}
