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
 * [timeoutMs] di inattività in primo piano o di permanenza in background.
 *
 * Il tempo massimo è 300 s: la chiave Keystore è valida 5 minuti dopo l'autenticazione
 * (AUTH_VALIDITY_SECONDS = 300, spec §8.9), oltre non si potrebbe più leggere il database.
 *
 * Con [scope] il blocco scatta allo scadere del tempo anche se l'utente non torna nell'app,
 * così il database si chiude e il token esce dalla memoria. Senza [scope] (test semplici) si
 * controlla solo al ritorno in primo piano.
 *
 * @param clock tempo monotono in millisecondi (SystemClock.elapsedRealtime in produzione).
 * @param timeoutMs tempo di blocco, letto a ogni uso così una modifica nelle preferenze vale subito.
 */
class AppLock(
    private val clock: () -> Long,
    private val timeoutMs: () -> Long = { 300_000 },
    private val scope: CoroutineScope? = null,
) {

    private val _locked = MutableStateFlow(true)
    val locked: StateFlow<Boolean> = _locked.asStateFlow()

    private val _lockEpoch = MutableStateFlow(1)

    /** Numero del blocco in corso: parte da 1 e cresce a ogni passaggio da sbloccata a bloccata. */
    val lockEpoch: StateFlow<Int> = _lockEpoch.asStateFlow()

    private val _lockedByInactivity = MutableStateFlow(false)

    /** Vero se l'ultimo blocco è scattato per il tempo senza uso (primo piano o background). */
    val lockedByInactivity: StateFlow<Boolean> = _lockedByInactivity.asStateFlow()

    private var backgroundSince: Long? = null
    private var inForeground = true
    private var timer: Job? = null

    fun unlocked() {
        _lockedByInactivity.value = false
        _locked.value = false
        startTimer()
    }

    fun lock() = lock(byInactivity = false)

    private fun lock(byInactivity: Boolean) {
        timer?.cancel()
        timer = null
        // Prima il motivo, così chi osserva il blocco lo trova già aggiornato
        _lockedByInactivity.value = byInactivity
        if (!_locked.value) _lockEpoch.value++
        _locked.value = true
    }

    /** Un tocco o un gesto dell'utente: con l'app sbloccata e in primo piano il conto riparte. */
    fun onUserActivity() {
        if (!_locked.value && inForeground) startTimer()
    }

    fun onBackground() {
        inForeground = false
        backgroundSince = clock()
        startTimer()
    }

    fun onForeground() {
        inForeground = true
        timer?.cancel()
        timer = null
        val since = backgroundSince
        backgroundSince = null
        if (since != null && clock() - since > timeoutMs()) lock(byInactivity = true)
        // Se è ancora sbloccata, riparte il conto dell'inattività in primo piano
        if (!_locked.value) startTimer()
    }

    private fun startTimer() {
        timer?.cancel()
        timer = scope?.launch {
            delay(timeoutMs())
            lock(byInactivity = true)
        }
    }
}
