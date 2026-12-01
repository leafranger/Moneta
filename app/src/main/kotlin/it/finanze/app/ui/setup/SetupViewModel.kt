package it.finanze.app.ui.setup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
    data class Failed(val reason: SyncState) : SetupState
}

/**
 * Inserimento del token: lo valida, lo salva cifrato e fa il primo download.
 * @param saveToken salva il token già ripulito (SecretStore tramite AppContainer).
 * @param firstPull primo download dal server.
 */
class SetupViewModel(
    private val saveToken: (String) -> Unit,
    private val firstPull: suspend () -> SyncState,
) : ViewModel() {

    private val _state = MutableStateFlow<SetupState>(SetupState.Idle)
    val state: StateFlow<SetupState> = _state.asStateFlow()

    fun submit(raw: String) {
        // Stessa validazione del client HTTP: spazi tolti, solo ASCII stampabile
        val token = try {
            EzbConfig(VALIDATION_URL, raw).token
        } catch (e: IllegalArgumentException) {
            _state.value = SetupState.Invalid
            return
        }
        _state.value = SetupState.Saving
        saveToken(token)
        viewModelScope.launch {
            _state.value = when (val result = firstPull()) {
                is SyncState.Done -> SetupState.Done
                else -> SetupState.Failed(result)
            }
        }
    }

    private companion object {
        val VALIDATION_URL = "https://localhost/".toHttpUrl()
    }
}
