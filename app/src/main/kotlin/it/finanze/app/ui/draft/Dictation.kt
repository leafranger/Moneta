package it.finanze.app.ui.draft

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale

/** Quello che il riconoscimento vocale dice durante un ascolto. */
sealed interface SpeechEvent {
    /** Il microfono è aperto. */
    data object Ready : SpeechEvent
    data class Partial(val text: String) : SpeechEvent
    /** Fine dell'ascolto con il testo riconosciuto (anche vuoto). */
    data class Final(val text: String) : SpeechEvent
    /** Fine dell'ascolto per un errore: [code] è uno dei `SpeechRecognizer.ERROR_*`. */
    data class Error(val code: Int) : SpeechEvent
}

/** Un riconoscimento vocale: un ascolto alla volta, chiuso da un [SpeechEvent.Final] o da un [SpeechEvent.Error]. */
interface SpeechEngine {
    fun start(onEvent: (SpeechEvent) -> Unit)
    /** Smette di ascoltare: arriva comunque il risultato di quello già detto. */
    fun stop()
    /** Smette di ascoltare senza risultato. */
    fun cancel()
    fun destroy()
}

data class DictationUi(
    val text: String = "",
    /** Quello che si sta riconoscendo, non ancora definitivo. */
    val partial: String = "",
    val listening: Boolean = false,
    val locked: Boolean = false,
    /** Serve il consenso per la dettatura online (dialogo "Dettatura online"). */
    val askOnline: Boolean = false,
    val message: String? = null,
)

/**
 * La dettatura tieni-premuto: finché il dito è giù (o l'ascolto è bloccato) il testo detto si accoda e,
 * se Android chiude l'ascolto a metà frase, l'ascolto riparte. Usa [onDevice] se c'è; se manca o non sa
 * l'italiano passa a [standard], che chiede il consenso perché la voce esce dal telefono.
 * Con [startWithStandard] (il ripiego è già avvenuto in passato) si parte da [standard] senza provare [onDevice].
 * [onFellBack] e [onOnlineAccepted] avvisano del ripiego e del consenso, per ricordarli alla volta dopo.
 * I comandi vanno chiamati dal thread principale, come arrivano gli eventi degli engine. [after] esegue un'azione dopo
 * i millisecondi dati, sullo stesso thread.
 */
class Dictation(
    private val onDevice: (() -> SpeechEngine)?,
    private val standard: (() -> SpeechEngine)?,
    private var onlineAccepted: Boolean = false,
    startWithStandard: Boolean = false,
    private val onFellBack: () -> Unit = {},
    private val onOnlineAccepted: () -> Unit = {},
    private val after: (Long, () -> Unit) -> Unit = { ms, action -> Handler(Looper.getMainLooper()).postDelayed(action, ms) },
) {
    private val state = MutableStateFlow(DictationUi())
    val ui: StateFlow<DictationUi> = state.asStateFlow()

    /** Vero dopo il ripiego (o se sul telefono non c'è): da qui in poi si usa [standard]. */
    private var useStandard = onDevice == null || (startWithStandard && standard != null)
    private var engine: SpeechEngine? = null
    private var engineIsStandard = false

    /** Cresce a ogni ascolto aperto o abbandonato: gli eventi di un ascolto vecchio si ignorano. */
    private var session = 0
    private var active = false
    private var ready = false
    /** Fermato da noi al rilascio: l'errore che segue chiude e basta. */
    private var stopping = false
    /** Ascolti aperti in questa pressione: il ripiego per un errore del client vale solo al primo. */
    private var startsThisPress = 0
    private var firstOfPress = false
    /** Riavvii di fila per un errore del client senza che il microfono si apra. */
    private var clientRetries = 0

    private var pressed = false
    private var textAtPress = ""
    /** Errore arrivato col dito giù: si mostra al rilascio. */
    private var pendingMessage: String? = null
    /** Il dito si è alzato col dialogo del consenso aperto: se l'utente accetta, l'ascolto parte bloccato. */
    private var resumeAfterConsent = false
    /** Nuova pressione mentre arriva il risultato della precedente: il testo di partenza si prende quando arriva. */
    private var textAtPressPending = false

    private val holding get() = pressed || state.value.locked

    fun press() {
        if (pressed) return
        if (onDevice == null && standard == null) return
        pressed = true
        pendingMessage = null
        resumeAfterConsent = false
        startsThisPress = 0
        clientRetries = 0
        state.update { it.copy(message = null, locked = false) }
        if (active && stopping) {
            // L'ascolto di prima si sta chiudendo: il suo Final/Error riapre l'ascolto, visto che il dito è giù
            textAtPressPending = true
            state.update { it.copy(listening = true) }
            return
        }
        textAtPress = state.value.text
        if (useStandard && !onlineAccepted) {
            state.update { it.copy(askOnline = true) }
        } else {
            listen()
        }
    }

    /** Scorrendo in su il microfono resta aperto anche dopo il rilascio, fino a [stop]. */
    fun lock() {
        if (!pressed || !(active || state.value.askOnline)) return
        state.update { it.copy(locked = true) }
    }

    fun release() {
        if (!pressed) return
        pressed = false
        if (state.value.locked) return
        finish()
    }

    /** "Stop" con l'ascolto bloccato. */
    fun stop() {
        if (!holding) return
        pressed = false
        state.update { it.copy(locked = false) }
        finish()
    }

    /** Scorrendo a sinistra: si scarta quello detto in questa pressione. */
    fun cancel() {
        if (!holding) return
        pressed = false
        if (active) engine?.cancel()
        endSession()
        pendingMessage = null
        resumeAfterConsent = false
        textAtPressPending = false
        state.update { it.copy(text = textAtPress, partial = "", listening = false, locked = false, askOnline = false, message = null) }
    }

    fun answerOnline(accepted: Boolean) {
        val resume = resumeAfterConsent
        resumeAfterConsent = false
        state.update { it.copy(askOnline = false) }
        if (!accepted) {
            pressed = false
            state.update { it.copy(locked = false) }
            return
        }
        onlineAccepted = true
        onOnlineAccepted()
        // Il dito si è alzato per rispondere: si riprende senza rifare il gesto, con "Stop" per finire
        if (resume) state.update { it.copy(locked = true) }
        if (holding) listen()
    }

    fun setText(text: String) {
        state.update { it.copy(text = text) }
    }

    fun close() {
        endSession()
        engine?.destroy()
        engine = null
    }

    private fun finish() {
        if (state.value.askOnline) {
            resumeAfterConsent = true
            return
        }
        pendingMessage?.let { msg -> state.update { it.copy(message = msg) } }
        pendingMessage = null
        if (!active) {
            state.update { it.copy(listening = false, askOnline = false) }
            return
        }
        if (stopping) {
            // Già fermato: si aspetta il risultato
            state.update { it.copy(listening = false) }
        } else if (!ready) {
            // Tocco brevissimo: il microfono non è ancora aperto, non c'è nulla da aspettare
            engine?.cancel()
            endSession()
            state.update { it.copy(partial = "", listening = false) }
        } else {
            stopping = true
            engine?.stop()
            state.update { it.copy(listening = false) }
            // Se il risultato non arriva, il campo non resta bloccato
            val mine = session
            after(STOP_TIMEOUT_MS) { if (mine == session && stopping) giveUpAfterStop() }
        }
    }

    private fun giveUpAfterStop() {
        engine?.cancel()
        endSession()
        takePendingTextAtPress()
        state.update { it.copy(partial = "") }
        if (holding) listen() else state.update { it.copy(listening = false) }
    }

    private fun currentEngine(): SpeechEngine? {
        if (engine != null && engineIsStandard == useStandard) return engine
        engine?.destroy()
        val factory = if (useStandard) standard else onDevice
        engine = factory?.invoke()
        engineIsStandard = useStandard
        return engine
    }

    private fun listen() {
        val e = currentEngine() ?: return
        val mine = ++session
        firstOfPress = startsThisPress++ == 0
        active = true
        ready = false
        stopping = false
        state.update { it.copy(listening = true, message = null) }
        e.start { event -> if (mine == session) onEvent(event) }
    }

    private fun takePendingTextAtPress() {
        if (!textAtPressPending) return
        textAtPressPending = false
        textAtPress = state.value.text
    }

    private fun endSession() {
        session++
        active = false
        ready = false
        stopping = false
    }

    private fun onEvent(event: SpeechEvent) {
        when (event) {
            SpeechEvent.Ready -> {
                ready = true
                clientRetries = 0
            }
            is SpeechEvent.Partial -> {
                ready = true
                clientRetries = 0
                state.update { it.copy(partial = event.text) }
            }
            is SpeechEvent.Final -> {
                endSession()
                val said = event.text.trim()
                state.update {
                    val text = if (said.isEmpty()) it.text else if (it.text.isBlank()) said else "${it.text} $said"
                    it.copy(text = text, partial = "")
                }
                takePendingTextAtPress()
                if (holding) listen() else state.update { it.copy(listening = false) }
            }
            is SpeechEvent.Error -> onError(event.code)
        }
    }

    private fun onError(code: Int) {
        val afterStop = stopping
        val first = firstOfPress
        endSession()
        takePendingTextAtPress()
        state.update { it.copy(partial = "") }
        when {
            code in NOTHING_HEARD && holding -> listen()
            // Chiuso dal nostro stop mentre il dito è tornato giù: si riapre, non è un guasto
            code == SpeechRecognizer.ERROR_CLIENT && afterStop && holding -> listen()
            canFallBack(code, afterStop, first) -> {
                useStandard = true
                onFellBack()
                if (!onlineAccepted) {
                    state.update { it.copy(listening = false, askOnline = holding) }
                } else if (holding) {
                    listen()
                } else {
                    state.update { it.copy(listening = false) }
                }
            }
            // Il client si è chiuso a metà dettatura (non al primo avvio): si riapre, senza cambiare riconoscimento
            code == SpeechRecognizer.ERROR_CLIENT && !afterStop && holding && clientRetries < MAX_CLIENT_RETRIES -> {
                clientRetries++
                listen()
            }
            else -> {
                val msg = errorMessage(code, afterStop)
                if (pressed) {
                    pendingMessage = msg
                    state.update { it.copy(listening = false) }
                } else {
                    state.update { it.copy(listening = false, locked = false, message = msg) }
                }
            }
        }
    }

    /**
     * Sul riconoscimento del telefono, con quello di serie disponibile, ogni guasto porta al ripiego: tranne nessuna
     * parola, rete e permesso del microfono. L'errore del client solo al primo avvio della pressione e non dopo il nostro stop.
     */
    private fun canFallBack(code: Int, afterStop: Boolean, first: Boolean): Boolean = when {
        useStandard || standard == null -> false
        code in NO_FALLBACK -> false
        code == SpeechRecognizer.ERROR_CLIENT -> first && !afterStop
        else -> true
    }

    private fun errorMessage(code: Int, afterStop: Boolean): String? = when (code) {
        in NOTHING_HEARD -> if (state.value.text == textAtPress) "Non ho sentito nulla. Riprova." else null
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Senza rete la dettatura non funziona."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Serve il permesso del microfono."
        // Dopo il nostro stop alcuni riconoscimenti chiudono con un errore del client: non è un guasto
        SpeechRecognizer.ERROR_CLIENT -> if (afterStop) null else "La dettatura non è riuscita."
        else -> "La dettatura non è riuscita."
    }

    private companion object {
        val NOTHING_HEARD = setOf(SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT)
        /** Errori che il servizio di serie non risolverebbe: niente ripiego. */
        val NO_FALLBACK = NOTHING_HEARD + setOf(
            SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS,
            SpeechRecognizer.ERROR_NETWORK,
            SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
        )
        /** Dopo lo stop, quanto si aspetta il risultato prima di lasciar perdere. */
        const val STOP_TIMEOUT_MS = 4_000L
        const val MAX_CLIENT_RETRIES = 2
    }
}

/** Fasi del gesto sul microfono. */
enum class HoldPhase { IDLE, HOLDING, LOCKED, CANCELLED }

/** Dal dito giù: oltre [lockPx] verso l'alto si blocca, oltre [cancelPx] verso sinistra si annulla. */
fun nextHoldPhase(phase: HoldPhase, dragUpPx: Float, dragLeftPx: Float, lockPx: Float, cancelPx: Float): HoldPhase = when {
    phase != HoldPhase.HOLDING -> phase
    dragUpPx >= lockPx -> HoldPhase.LOCKED
    dragLeftPx >= cancelPx -> HoldPhase.CANCELLED
    else -> phase
}

/** Vero se il telefono sa dettare senza rete (API 33+). */
fun onDeviceDictationAvailable(context: Context): Boolean =
    Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

/**
 * La richiesta di un ascolto in italiano, con i risultati parziali; con [onDevice] preferisce il riconoscimento senza
 * rete. Chiede pause lunghe prima di chiudere l'ascolto, perché a ogni chiusura e riapertura il sistema suona: alcuni
 * servizi le ignorano.
 */
fun dictationIntent(onDevice: Boolean): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.ITALIAN.toLanguageTag())
    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, SILENCE_MS)
    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, MINIMUM_LISTEN_MS)
    if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
}

private const val SILENCE_MS = 5_000L
private const val MINIMUM_LISTEN_MS = 10_000L

/** [SpeechEngine] sopra `SpeechRecognizer`, in italiano; con [onDevice] quello sul telefono. */
class AndroidSpeechEngine(context: Context, private val onDevice: Boolean) : SpeechEngine {
    private val recognizer: SpeechRecognizer =
        if (onDevice && Build.VERSION.SDK_INT >= 33) {
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        } else {
            SpeechRecognizer.createSpeechRecognizer(context)
        }

    override fun start(onEvent: (SpeechEvent) -> Unit) {
        recognizer.setRecognitionListener(object : RecognitionListener {
            private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            override fun onReadyForSpeech(params: Bundle?) = onEvent(SpeechEvent.Ready)
            override fun onPartialResults(partialResults: Bundle?) = onEvent(SpeechEvent.Partial(best(partialResults).orEmpty()))
            override fun onResults(results: Bundle?) = onEvent(SpeechEvent.Final(best(results).orEmpty()))
            override fun onError(error: Int) = onEvent(SpeechEvent.Error(error))
            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        recognizer.startListening(dictationIntent(onDevice))
    }

    override fun stop() = recognizer.stopListening()
    override fun cancel() = recognizer.cancel()
    override fun destroy() = recognizer.destroy()
}
