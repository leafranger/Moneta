package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/** Utente del server. Solo ciò che serve all'app: l'email non viene letta. */
@Serializable
data class UserInfoDto(val username: String, val nickname: String = "")

/** Risposta di login e 2FA: [token] è di sessione, oppure temporaneo se [need2FA]. Mai in [toString]. */
@Serializable
data class AuthResponseDto(val token: String, val need2FA: Boolean = false, val user: UserInfoDto? = null) {
    override fun toString() = "AuthResponseDto(token=***, need2FA=$need2FA, user=$user)"
}

/** Risposta del rinnovo: [newToken] manca se il token attuale è ancora recente. Mai in [toString]. */
@Serializable
data class TokenRefreshDto(val newToken: String? = null, val oldTokenId: String? = null, val user: UserInfoDto? = null) {
    override fun toString() = "TokenRefreshDto(newToken=${if (newToken == null) "null" else "***"}, oldTokenId=$oldTokenId, user=$user)"
}

/** Icona personalizzata: [originalUrl] è firmato (contiene un token), quindi non compare in [toString]. */
@Serializable
data class CustomIconDto(val id: String, val displayOrder: Int = 0, val originalUrl: String) {
    override fun toString() = "CustomIconDto(id=$id, displayOrder=$displayOrder)"
}

@Serializable
data class CustomIconListDto(val items: List<CustomIconDto>, val expiresAt: Long)
