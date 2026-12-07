package it.finanze.app.prefs

import android.content.SharedPreferences
import it.finanze.app.domain.PeopleOrder
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Preferenze dell'utente, solo dati non sensibili (file `moneta_prefs`).
 * Le scelte che citano conti (predefinito, fissati, senza salvataggio diretto) stanno invece
 * nei metadati cifrati del database.
 */
class UserPrefs(private val prefs: SharedPreferences) {

    private val _changes = MutableStateFlow(0)

    /** Cambia a ogni modifica: serve a chi deve rileggere le preferenze (il valore è un contatore). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    /** Secondi di inattività o di background prima del blocco; uno dei [LOCK_OPTIONS]. */
    var lockTimeoutSeconds: Int
        get() = prefs.getInt(KEY_LOCK, DEFAULT_LOCK).takeIf { it in LOCK_OPTIONS } ?: DEFAULT_LOCK
        set(value) {
            require(value in LOCK_OPTIONS) { "Tempo di blocco non valido: $value" }
            prefs.edit().putInt(KEY_LOCK, value).apply()
            _changes.value++
        }

    /** Secondi in cui si può annullare un salvataggio. */
    var undoSeconds: Int
        get() = prefs.getInt(KEY_UNDO, DEFAULT_UNDO)
        set(value) {
            prefs.edit().putInt(KEY_UNDO, value).apply()
            _changes.value++
        }

    /** Animazioni ridotte: solo dissolvenze brevi. */
    var reducedMotion: Boolean
        get() = prefs.getBoolean(KEY_MOTION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_MOTION, value).apply()
            _changes.value++
        }

    /** Riga del fuso orario nei moduli (spec §6.5): spenta di serie. */
    var showTimeZone: Boolean
        get() = prefs.getBoolean(KEY_TIME_ZONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_TIME_ZONE, value).apply()
            _changes.value++
        }

    /** Giorni di foto tenuti sul telefono; uno dei [PHOTO_DAYS_OPTIONS], 0 = sempre. */
    var photoRetentionDays: Int
        get() = prefs.getInt(KEY_PHOTO_DAYS, DEFAULT_PHOTO_DAYS).takeIf { it in PHOTO_DAYS_OPTIONS } ?: DEFAULT_PHOTO_DAYS
        set(value) {
            require(value in PHOTO_DAYS_OPTIONS) { "Giorni di foto non validi: $value" }
            prefs.edit().putInt(KEY_PHOTO_DAYS, value).apply()
            _changes.value++
        }

    /** Ultima risposta di GitHub con le release (JSON), per il changelog anche offline. */
    var releasesCache: String?
        get() = prefs.getString(KEY_RELEASES, null)
        set(value) {
            prefs.edit().putString(KEY_RELEASES, value).apply()
            _changes.value++
        }

    /** Ultimo controllo degli aggiornamenti riuscito, in secondi epoch; 0 = mai. */
    var lastUpdateCheck: Long
        get() = prefs.getLong(KEY_LAST_CHECK, 0)
        set(value) {
            prefs.edit().putLong(KEY_LAST_CHECK, value).apply()
            _changes.value++
        }

    /** Scadenza del token di GitHub dentro l'app (yyyy-MM-dd), letta dalle risposte di GitHub. */
    var githubTokenExpiry: String?
        get() = prefs.getString(KEY_TOKEN_EXPIRY, null)
        set(value) {
            prefs.edit().putString(KEY_TOKEN_EXPIRY, value).apply()
            _changes.value++
        }

    /** Motore della bozza: "phone" (sul telefono, di serie), "gemini" (prova, manda la foto a Google) o "ollama" (PC di casa). */
    var engine: String
        get() = prefs.getString(KEY_ENGINE, ENGINE_PHONE).takeIf { it in ENGINES } ?: ENGINE_PHONE
        set(value) {
            require(value in ENGINES) { "Motore non valido: $value" }
            prefs.edit().putString(KEY_ENGINE, value).apply()
            _changes.value++
        }

    /** L'utente ha letto e accettato l'avviso: con Gemini la foto dello scontrino esce dal telefono. */
    var geminiWarningAccepted: Boolean
        get() = prefs.getBoolean(KEY_GEMINI_WARNING, false)
        set(value) {
            prefs.edit().putBoolean(KEY_GEMINI_WARNING, value).apply()
            _changes.value++
        }

    /** Indirizzo di Ollama sul PC di casa, anche con un percorso; vuoto = non configurato. */
    var ollamaUrl: String
        get() = prefs.getString(KEY_OLLAMA_URL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_OLLAMA_URL, value).apply()
            _changes.value++
        }

    /** Nome del modello di Ollama. */
    var ollamaModel: String
        get() = prefs.getString(KEY_OLLAMA_MODEL, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_OLLAMA_MODEL, value).apply()
            _changes.value++
        }

    /** Nome dell'header di accesso al PC; il valore è un segreto e sta nel `SecretStore`. Vuoto = nessun header. */
    var ollamaHeaderName: String
        get() = prefs.getString(KEY_OLLAMA_HEADER, "").orEmpty()
        set(value) {
            prefs.edit().putString(KEY_OLLAMA_HEADER, value).apply()
            _changes.value++
        }

    /** Il modello del PC legge le immagini, secondo l'ultima "Prova collegamento". */
    var ollamaVision: Boolean
        get() = prefs.getBoolean(KEY_OLLAMA_VISION, false)
        set(value) {
            prefs.edit().putBoolean(KEY_OLLAMA_VISION, value).apply()
            _changes.value++
        }

    /** L'utente ha accettato la dettatura online (la voce passa dal servizio di Google): non si chiede più. */
    var dictationOnlineAccepted: Boolean
        get() = prefs.getBoolean(KEY_DICTATION_ONLINE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DICTATION_ONLINE, value).apply()
            _changes.value++
        }

    /** Il riconoscimento vocale sul telefono non va (manca l'italiano): la dettatura parte da quello di serie. */
    var onDeviceDictationFails: Boolean
        get() = prefs.getBoolean(KEY_ON_DEVICE_DICTATION_FAILS, false)
        set(value) {
            prefs.edit().putBoolean(KEY_ON_DEVICE_DICTATION_FAILS, value).apply()
            _changes.value++
        }

    /** Ordine dell'elenco della scheda Debiti; di serie per saldo. */
    var peopleOrder: PeopleOrder
        get() = prefs.getString(KEY_PEOPLE_ORDER, null)?.let { n -> PeopleOrder.entries.firstOrNull { it.name == n } } ?: PeopleOrder.BALANCE
        set(value) {
            prefs.edit().putString(KEY_PEOPLE_ORDER, value.name).apply()
            _changes.value++
        }

    /** Nasconde dalla scheda Debiti le persone a 0 €; di serie sì. */
    var hideSettledPeople: Boolean
        get() = prefs.getBoolean(KEY_HIDE_SETTLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_HIDE_SETTLED, value).apply()
            _changes.value++
        }

    companion object {
        private const val KEY_HIDE_SETTLED = "hide_settled_people"
        private const val KEY_PEOPLE_ORDER = "people_order"
        const val ENGINE_PHONE = "phone"
        const val ENGINE_GEMINI = "gemini"
        const val ENGINE_OLLAMA = "ollama"
        private val ENGINES = listOf(ENGINE_PHONE, ENGINE_GEMINI, ENGINE_OLLAMA)
        private const val KEY_OLLAMA_URL = "ollama_url"
        private const val KEY_OLLAMA_MODEL = "ollama_model"
        private const val KEY_OLLAMA_HEADER = "ollama_header_name"
        private const val KEY_OLLAMA_VISION = "ollama_vision"
        private const val KEY_ENGINE = "draft_engine"
        private const val KEY_DICTATION_ONLINE = "dictation_online_accepted"
        private const val KEY_ON_DEVICE_DICTATION_FAILS = "on_device_dictation_fails"
        private const val KEY_GEMINI_WARNING = "gemini_warning_accepted"
        private const val KEY_RELEASES = "update_releases_json"
        private const val KEY_LAST_CHECK = "update_last_check"
        private const val KEY_TOKEN_EXPIRY = "update_token_expiry"
        /** Giorni di conservazione delle foto; 0 = sempre. */
        val PHOTO_DAYS_OPTIONS = listOf(30, 60, 90, 180, 0)
        private const val DEFAULT_PHOTO_DAYS = 60
        private const val KEY_PHOTO_DAYS = "photo_retention_days"
        /** Massimo 300 s: vincolo della chiave Keystore (AUTH_VALIDITY_SECONDS = 300, spec §8.9). */
        val LOCK_OPTIONS = listOf(30, 60, 120, 300)

        /** Durate proposte per "Annulla", in secondi. */
        val UNDO_OPTIONS = listOf(3, 5, 8)
        private const val DEFAULT_LOCK = 300
        private const val DEFAULT_UNDO = 5
        private const val KEY_LOCK = "lock_timeout_seconds"
        private const val KEY_UNDO = "undo_seconds"
        private const val KEY_MOTION = "reduced_motion"
        private const val KEY_TIME_ZONE = "show_time_zone"
    }
}
