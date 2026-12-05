package it.finanze.ezb

import it.finanze.ezb.dto.CustomIconListDto
import it.finanze.ezb.dto.EzbJson
import it.finanze.ezb.dto.TokenRefreshDto
import it.finanze.ezb.dto.TransactionDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import java.io.IOException

/**
 * Chiamate che richiedono il token di sessione (`config.token`): rinnovo, revoca, logout, icone
 * personalizzate, foto delle transazioni e download delle immagini. Senza logger: nessun URL con
 * `?token=` finisce in un log.
 */
class EzbSessionClient(private val config: EzbConfig) {

    private val http = HttpCore(config)
    // Niente redirect: il token è nella query e non deve seguire il server altrove
    private val downloads = baseClient(config.lanOverride).newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    suspend fun refresh(): TokenRefreshDto =
        http.postJson("tokens/refresh.json", JsonObject(emptyMap()), TokenRefreshDto.serializer())

    suspend fun revoke(tokenId: String) {
        http.postJson("tokens/revoke.json", JsonObject(mapOf("tokenId" to JsonPrimitive(tokenId))), Boolean.serializer())
    }

    suspend fun logout() {
        http.get("logout.json", emptyMap(), Boolean.serializer(), root = true)
    }

    suspend fun customIcons(): CustomIconListDto =
        http.get("custom_icons/list.json", emptyMap(), CustomIconListDto.serializer())

    /** Una transazione, con le sue foto (`with_pictures=true`). */
    suspend fun transaction(id: String): TransactionDto =
        http.get("transactions/get.json", mapOf("id" to id, "with_pictures" to "true"), TransactionDto.serializer())

    /**
     * Scarica [path] (es. `pictures/5.jpg`, vedi [SignedUrls.path]) con [token] come parametro di query:
     * qui [token] è quello derivato per l'immagine, non quello di sessione. Il corpo non è JSON.
     */
    suspend fun download(path: String, token: String): ByteArray {
        val url = config.baseUrl.newBuilder().addPathSegments(path).addQueryParameter("token", token).build()
        val response = try {
            downloads.newCall(Request.Builder().url(url).get().build()).await()
        } catch (e: IOException) {
            throw EzbException.Network(e)
        }
        return response.use {
            when {
                it.code == 401 -> decodeEnvelope(it, Boolean.serializer())
                !it.isSuccessful -> throw EzbException.UnexpectedResponse(it.code, it.header("Content-Type"))
            }
            // Una pagina o un JSON al posto dell'immagine non si salva. Si rifiutano solo i tipi testuali:
            // un server o un proxy può servire le foto come application/octet-stream.
            val tipo = it.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
            if (tipo != null && (tipo.startsWith("text/") || tipo == "application/json" || tipo.endsWith("+json"))) {
                throw EzbException.UnexpectedResponse(it.code, tipo)
            }
            try {
                withContext(Dispatchers.IO) { it.body?.bytes() }
            } catch (e: IOException) {
                throw EzbException.Network(e)
            } ?: throw EzbException.UnexpectedResponse(it.code, it.header("Content-Type"))
        }
    }
}
