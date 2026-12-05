package it.finanze.app.ui.login

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.finanze.app.session.LoginFailure
import it.finanze.app.session.LoginStep
import it.finanze.app.session.SessionManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class LoginUiStep { CREDENTIALS, CODE }

/** Stato della schermata. Nessun campo contiene la password o il token temporaneo. */
data class LoginUi(
    val step: LoginUiStep = LoginUiStep.CREDENTIALS,
    val busy: Boolean = false,
    val error: String? = null,
    val recovery: Boolean = false,
    /** Il server non è raggiungibile: la schermata mette in evidenza "Accedi senza login". */
    val offline: Boolean = false,
)

/** Login con nome, password ed eventuale codice 2FA. Il token temporaneo resta qui, privato. */
class LoginViewModel(
    private val sessions: SessionManager,
    private val onLoggedIn: () -> Unit,
) : ViewModel() {

    private val _state = MutableStateFlow(LoginUi())
    val state: StateFlow<LoginUi> = _state.asStateFlow()

    private var tempToken: String? = null

    /** [password] viene azzerata da [SessionManager.login] a fine richiesta. */
    fun submitCredentials(name: String, password: CharArray) {
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, error = null, offline = false)
        viewModelScope.launch { apply(sessions.login(name.trim(), password)) }
    }

    fun submitCode(code: String) {
        val token = tempToken ?: return
        if (_state.value.busy) return
        _state.value = _state.value.copy(busy = true, error = null)
        viewModelScope.launch { apply(sessions.submitCode(token, code.trim(), _state.value.recovery)) }
    }

    fun toggleRecovery() {
        _state.value = _state.value.copy(recovery = !_state.value.recovery, error = null)
    }

    fun backToCredentials() {
        tempToken = null
        _state.value = LoginUi()
    }

    private fun apply(step: LoginStep) {
        when (step) {
            is LoginStep.NeedsCode -> {
                tempToken = step.tempToken
                _state.value = LoginUi(step = LoginUiStep.CODE)
            }
            LoginStep.Done -> {
                tempToken = null
                _state.value = LoginUi()
                onLoggedIn()
            }
            is LoginStep.Failed -> {
                val expired = step.reason == LoginFailure.CODE_EXPIRED
                if (expired) tempToken = null
                _state.value = _state.value.copy(
                    step = if (expired) LoginUiStep.CREDENTIALS else _state.value.step,
                    busy = false,
                    error = message(step.reason),
                    offline = step.reason == LoginFailure.OFFLINE,
                )
            }
        }
    }

    private fun message(reason: LoginFailure) = when (reason) {
        LoginFailure.WRONG_CREDENTIALS -> "Nome utente o password sbagliati"
        LoginFailure.WRONG_CODE -> "Codice sbagliato"
        LoginFailure.CODE_EXPIRED -> "Il codice è scaduto, accedi di nuovo"
        LoginFailure.TOO_MANY_ATTEMPTS -> "Troppi tentativi, riprova tra un minuto"
        LoginFailure.OFFLINE -> "Il login funziona solo da casa"
        LoginFailure.OTHER_ACCOUNT -> "Questo non è l'account del token API"
        LoginFailure.NEEDS_UNLOCK -> "Sblocca di nuovo l'app e riprova"
        LoginFailure.UNKNOWN -> "Login non riuscito"
    }
}
