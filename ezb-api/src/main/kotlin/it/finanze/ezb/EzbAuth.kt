package it.finanze.ezb

import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.EzbJson
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Login con nome e password (e seconda verifica) di ezBookkeeping. Non usa il token API.
 * Niente retry e niente redirect, come le scritture; nessun logger: la password non esce dalla richiesta.
 */
class EzbAuth(private val base: EzbBase) {

    private val client = baseClient(base.lanOverride).newBuilder()
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("X-Timezone-Name", base.timezone).build())
        }
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun login(loginName: String, password: String): AuthResponseDto =
        post("authorize.json", null, "loginName" to loginName, "password" to password)

    /** [tempToken] è il token temporaneo restituito da [login] quando `need2FA` è vero. */
    suspend fun twoFactor(tempToken: String, passcode: String): AuthResponseDto =
        post("2fa/authorize.json", tempToken, "passcode" to passcode)

    suspend fun recovery(tempToken: String, recoveryCode: String): AuthResponseDto =
        post("2fa/recovery.json", tempToken, "recoveryCode" to recoveryCode)

    private suspend fun post(path: String, bearer: String?, vararg campi: Pair<String, String>): AuthResponseDto {
        val body: JsonElement = JsonObject(campi.associate { (k, v) -> k to JsonPrimitive(v) })
        val request = Request.Builder()
            .url(base.baseUrl.newBuilder().addPathSegments("api/$path").build())
            .post(EzbJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType))
            .apply { bearer?.let { header("Authorization", "Bearer $it") } }
            .build()
        return executeEnvelope(client, request, AuthResponseDto.serializer())
    }
}
