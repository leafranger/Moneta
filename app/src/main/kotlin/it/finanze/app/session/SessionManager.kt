package it.finanze.app.session

import it.finanze.app.security.SecretError
import it.finanze.app.security.SecretStore
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AuthResponseDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Giorni di vita di un token di sessione, dall'emissione. */
const val SESSION_DAYS = 30L

/** Ciò che resta su disco (cifrato). [issuedAt] in secondi Unix. Il token non compare in [toString]. */
@Serializable
data class SessionData(val token: String, val issuedAt: Long, val username: String, val nickname: String) {
    val expiresAt: Long get() = issuedAt + SESSION_DAYS * 86_400

    override fun toString() = "SessionData(username=$username, issuedAt=$issuedAt)"
}

sealed interface SessionStatus {
    data object None : SessionStatus
    data class Valid(val username: String, val nickname: String, val expiresAt: Long) : SessionStatus
    data object Expired : SessionStatus
}

sealed interface LoginStep {
    /** Serve il codice della seconda verifica; [tempToken] è temporaneo e non compare in [toString]. */
    data class NeedsCode(val tempToken: String) : LoginStep {
        override fun toString() = "NeedsCode(tempToken=***)"
    }

    data object Done : LoginStep
    data class Failed(val reason: LoginFailure) : LoginStep
}

enum class LoginFailure {
    WRONG_CREDENTIALS, WRONG_CODE, CODE_EXPIRED, TOO_MANY_ATTEMPTS, OFFLINE, OTHER_ACCOUNT, NEEDS_UNLOCK, UNKNOWN,
}

/**
 * Sessione di ezBookkeeping (nome e password, anche con 2FA) accanto al token API: serve a foto e
 * icone personalizzate. Nessun errore qui tocca la sincronizzazione. Il token sta su disco solo
 * cifrato; in memoria dopo lo sblocco, fino a [onLocked].
 *
 * Il rinnovo crea un token nuovo e revoca il vecchio solo dopo aver salvato il nuovo. Se il salvataggio
 * fallisce (chiave Keystore scaduta) il nuovo token si chiude subito sul server (logout), il vecchio
 * resta in uso e su disco, e non rimane nulla in sospeso: si riprova al prossimo rinnovo.
 */
class SessionManager(
    private val store: SecretStore,
    private val api: SessionApi,
    private val clock: () -> Long,
    private val expectedUsername: suspend () -> String?,
) {
    private val statusFlow = MutableStateFlow<SessionStatus>(SessionStatus.None)
    val status: StateFlow<SessionStatus> = statusFlow.asStateFlow()

    private val refreshLock = Mutex()
    private val guard = Any()

    /** Sessione in uso (in memoria); null se bloccata, scaduta o assente. */
    private var current: SessionData? = null


    fun onUnlocked() = synchronized(guard) {
        val data = try {
            store.loadSession()?.let { Json.decodeFromString(SessionData.serializer(), it) }
        } catch (_: SecretError) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (data == null) {
            current = null
            statusFlow.value = SessionStatus.None
        } else {
            current = data
            publish(data)
        }
    }

    fun onLocked() = synchronized(guard) {
        current = null
    }

    fun token(): String? = synchronized(guard) { if (statusFlow.value is SessionStatus.Valid) current?.token else null }

    // La risposta del server si elabora con il lucchetto del rinnovo: un rinnovo in corso non riscrive la sessione dopo "Esci"
    suspend fun login(name: String, password: CharArray): LoginStep = try {
        val risposta = api.login(name, String(password))
        refreshLock.withLock { handle(risposta) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LoginStep.Failed(failure(e, afterCode = false))
    } finally {
        password.fill(0.toChar())
    }

    suspend fun submitCode(tempToken: String, code: String, recovery: Boolean): LoginStep = try {
        val risposta = if (recovery) api.recovery(tempToken, code) else api.twoFactor(tempToken, code)
        refreshLock.withLock { handle(risposta) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        LoginStep.Failed(failure(e, afterCode = true))
    }

    private suspend fun handle(response: AuthResponseDto): LoginStep {
        if (response.need2FA) return LoginStep.NeedsCode(response.token)
        val username = response.user?.username.orEmpty()
        val expected = expectedUsername()
        if (expected != null && expected != username) {
            discard(response.token)
            return LoginStep.Failed(LoginFailure.OTHER_ACCOUNT)
        }
        val data = SessionData(response.token, clock(), username, response.user?.nickname.orEmpty())
        try {
            store.saveSession(Json.encodeToString(SessionData.serializer(), data))
        } catch (e: SecretError) {
            discard(response.token)
            return LoginStep.Failed(if (e is SecretError.NeedsUnlock) LoginFailure.NEEDS_UNLOCK else LoginFailure.UNKNOWN)
        }
        synchronized(guard) {
            current = data
            publish(data)
        }
        return LoginStep.Done
    }

    /** Chiude sul server una sessione appena creata e non usata. */
    private suspend fun discard(token: String) {
        try {
            api.logout(token)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    private fun failure(e: Exception, afterCode: Boolean): LoginFailure = when (e) {
        is EzbException.Unauthorized -> when (e.errorCode) {
            201000, 201001, 201002 -> LoginFailure.WRONG_CREDENTIALS
            203000, 203001, 203002 -> LoginFailure.WRONG_CODE
            202002, 202003 -> if (afterCode) LoginFailure.CODE_EXPIRED else LoginFailure.UNKNOWN
            200018 -> LoginFailure.TOO_MANY_ATTEMPTS
            else -> LoginFailure.UNKNOWN
        }
        is EzbException.Api -> if (e.errorCode == 200018) LoginFailure.TOO_MANY_ATTEMPTS else LoginFailure.UNKNOWN
        is EzbException.Network -> LoginFailure.OFFLINE
        else -> LoginFailure.UNKNOWN
    }

    /** Rinnova la sessione se il server lo ritiene utile. Mai un errore verso l'esterno. */
    suspend fun refresh() = refreshLock.withLock {
        var rejectedToken = ""
        try {
            val now = synchronized(guard) { current?.takeIf { statusFlow.value is SessionStatus.Valid } } ?: return@withLock
            rejectedToken = now.token
            val result = api.refresh(now.token)
            val newToken = result.newToken ?: return@withLock
            val data = SessionData(
                newToken, clock(),
                result.user?.username ?: now.username,
                result.user?.nickname ?: now.nickname,
            )
            try {
                store.saveSession(Json.encodeToString(SessionData.serializer(), data))
            } catch (_: SecretError) {
                // Chiave scaduta: il token nuovo non si può tenere, lo si chiude e si resta sul vecchio
                discard(newToken)
                return@withLock
            }
            synchronized(guard) {
                current = data
                publish(data)
            }
            result.oldTokenId?.let { revokeQuietly(newToken, it) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: EzbException.Unauthorized) {
            markExpired(rejectedToken)
        } catch (_: Exception) {
            // rete o server: la sessione resta com'è
        }
    }

    /** Revoca del token vecchio dopo un salvataggio riuscito; un errore si ignora (scade da solo). */
    private suspend fun revokeQuietly(token: String, id: String) {
        try {
            api.revoke(token, id)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    /** Con il lucchetto del rinnovo: un rinnovo in corso finisce prima, e non può far rivivere la sessione. */
    suspend fun logout() = refreshLock.withLock {
        val token = token()
        if (token != null) {
            try {
                api.logout(token)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        clearLocal()
    }

    /** Dimentica la sessione sul telefono, senza chiamare il server. */
    fun clearLocal() = synchronized(guard) {
        store.clearSession()
        current = null
        statusFlow.value = SessionStatus.None
    }

    /**
     * Il server ha rifiutato [rejectedToken]: se è ancora il token in uso la sessione è finita e serve un
     * nuovo accesso. Se nel frattempo è stato sostituito (rinnovo, nuovo accesso) o la sessione non c'è più,
     * non si fa nulla.
     */
    fun markExpired(rejectedToken: String) = synchronized(guard) {
        if (current?.token != rejectedToken) return@synchronized
        store.clearSession()
        current = null
        statusFlow.value = SessionStatus.Expired
    }

    private fun publish(data: SessionData) {
        statusFlow.value =
            if (data.expiresAt <= clock()) SessionStatus.Expired
            else SessionStatus.Valid(data.username, data.nickname, data.expiresAt)
        if (statusFlow.value == SessionStatus.Expired) current = null
    }
}
