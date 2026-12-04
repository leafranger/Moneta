package it.finanze.app.session

import it.finanze.ezb.EzbAuth
import it.finanze.ezb.EzbConfigs
import it.finanze.ezb.EzbSessionClient
import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.TokenRefreshDto

/** Chiamate di sessione verso il server di casa; nei test è finta. Gli errori sono EzbException. */
interface SessionApi {
    suspend fun login(loginName: String, password: String): AuthResponseDto
    suspend fun twoFactor(tempToken: String, passcode: String): AuthResponseDto
    suspend fun recovery(tempToken: String, recoveryCode: String): AuthResponseDto
    suspend fun refresh(token: String): TokenRefreshDto
    suspend fun revoke(token: String, tokenId: String)
    suspend fun logout(token: String)
}

/** [SessionApi] vera, su [EzbConfigs.lanBase] e [EzbConfigs.lan]. */
class EzbSessionApi : SessionApi {
    private val auth by lazy { EzbAuth(EzbConfigs.lanBase()) }

    override suspend fun login(loginName: String, password: String) = auth.login(loginName, password)
    override suspend fun twoFactor(tempToken: String, passcode: String) = auth.twoFactor(tempToken, passcode)
    override suspend fun recovery(tempToken: String, recoveryCode: String) = auth.recovery(tempToken, recoveryCode)
    override suspend fun refresh(token: String) = client(token).refresh()
    override suspend fun revoke(token: String, tokenId: String) = client(token).revoke(tokenId)
    override suspend fun logout(token: String) = client(token).logout()

    private fun client(token: String) = EzbSessionClient(EzbConfigs.lan(token))
}
