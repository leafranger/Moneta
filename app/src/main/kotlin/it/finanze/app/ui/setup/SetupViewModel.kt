package it.finanze.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.finanze.app.security.SecretError
import it.finanze.app.sync.SyncState
import it.finanze.ezb.EzbConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl

sealed interface SetupState {
    data object Idle : SetupState
    data object Saving : SetupState
    data object Done : SetupState
    data object Invalid : SetupState

    /** La chiave Keystore è scaduta (più di 5 minuti dallo sblocco): serve impronta o PIN, poi si riprova. */
    data object NeedsAuth : SetupState

    /** Chiave non più valida o segreti illeggibili: serve reimpostare l'app. */
    data object KeyInvalidated : SetupState
    data class Failed(val reason: SyncState) : SetupState
}

/**
 * Inserimento del token: lo valida, lo prova sul server e lo salva cifrato **solo se il server
 * lo accetta**, così un token sbagliato non sostituisce quello buono.
 * @param saveToken salva il token (SecretStore tramite AppContainer); può lanciare SecretError.
 * @param tryPull primo download dal server usando il token candidato.
 */
class SetupViewModel(
    private val saveToken: (String) -> Unit,
    private val tryPull: suspend (String) -> SyncState,
) : ViewModel() {

    private val _state = MutableStateFlow<SetupState>(SetupState.Idle)
    val state: StateFlow<SetupState> = _state.asStateFlow()

    /** Token già accettato dal server, in attesa di essere salvato dopo lo sblocco. */
    private var pending: String? = null

    fun submit(raw: String) {
        // Stessa validazione del client HTTP: spazi tolti, solo ASCII stampabile
        val token = try {
            EzbConfig(VALIDATION_URL, raw).token
        } catch (e: IllegalArgumentException) {
            _state.value = SetupState.Invalid
            return
        }
        _state.value = SetupState.Saving
        viewModelScope.launch {
            when (val result = tryPull(token)) {
                is SyncState.Done -> save(token)
                else -> _state.value = SetupState.Failed(result)
            }
        }
    }

    /** Da chiamare dopo uno sblocco riuscito, se lo stato era [SetupState.NeedsAuth]. */
    fun retryAfterAuth() {
        pending?.let { save(it) }
    }

    /** La schermata ha gestito [SetupState.Done]: torna a Idle per il prossimo uso. */
    fun consumeDone() {
        if (_state.value == SetupState.Done) _state.value = SetupState.Idle
    }

    private fun save(token: String) {
        _state.value = try {
            saveToken(token)
            pending = null
            SetupState.Done
        } catch (e: SecretError.NeedsUnlock) {
            pending = token
            SetupState.NeedsAuth
        } catch (e: SecretError) {
            pending = null
            SetupState.KeyInvalidated
        }
    }

    private companion object {
        val VALIDATION_URL = "https://localhost/".toHttpUrl()
    }
}
