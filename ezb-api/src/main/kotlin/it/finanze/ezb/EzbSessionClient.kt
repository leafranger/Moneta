package it.finanze.ezb

import it.finanze.ezb.dto.CustomIconDto
import it.finanze.ezb.dto.CustomIconListDto
import it.finanze.ezb.dto.EzbJson
import it.finanze.ezb.dto.PictureDto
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

    /**
     * Carica la foto di uno scontrino con la sessione; il `pictureId` restituito va in `pictureIds` di add/modify.
     *
     * Verificato sul sorgente v2.2.0 (`pkg/api/transaction_pictures.go`, `cmd/webserver.go`):
     * - `POST /api/v1/transaction/pictures/upload.json`, registrata solo con `enable_transaction_picture = true`
     *   (predefinito false); altrimenti il server risponde 404 `ErrApiNotFound`.
     * - Token nell'intestazione `Authorization`: il gruppo `/api/v1` accetta il token di sessione e il token API
     *   (`bindApi` senza restrizioni). Si usa la sessione per scelta dell'utente (spec 3b.1 §7.3); con la sessione la
     *   risposta ha anche `?token=` in `originalUrl`, che non va loggato né salvato.
     * - Campo multipart `picture` (si usa il primo file); campo facoltativo `clientSessionId`: con l'anti-duplicato
     *   attivo un nuovo invio con lo stesso valore restituisce la foto già caricata.
     * - Dimensione: vuota rifiutata (`ErrTransactionPictureIsEmpty`), massimo `max_transaction_picture_size`,
     *   predefinito 10 MB (`ErrExceedMaxTransactionPictureFileSize`).
     * - Formato dall'estensione del nome del file: jpg, jpeg, png, gif, webp (`ErrImageTypeNotSupported`).
     * - La foto resta "nuova" (non collegata) finché add.json o modify.json non la elencano in `pictureIds`;
     *   modify.json aggiunge le foto nuove e stacca quelle non elencate.
     */
    suspend fun uploadPicture(bytes: ByteArray, fileName: String, mime: String, clientSessionId: String? = null): PictureDto =
        http.postMultipart(
            "transaction/pictures/upload.json", "picture", bytes, fileName, mime, PictureDto.serializer(),
            fields = clientSessionId?.let { mapOf("clientSessionId" to it) }.orEmpty(),
        )

    /**
     * Carica un'icona personalizzata con la sessione; l'`id` restituito va in `icon` con `iconType` = 1.
     *
     * Verificato sul sorgente v2.2.0 (`pkg/api/user_custom_icons.go`):
     * - `POST /api/v1/custom_icons/upload.json`, campo multipart `icon` (si usa il primo file).
     * - Solo PNG (estensione del nome e contenuto), al massimo 256x256 px; vuota o troppo grande
     *   (`max_user_custom_icon_size`) rifiutata.
     * - Campo facoltativo `clientSessionId`: con l'anti-duplicato attivo un nuovo invio con lo stesso valore
     *   restituisce l'icona già caricata.
     * - La risposta ha la forma di [CustomIconDto]; il suo `originalUrl` porta `?token=`: non va loggato.
     */
    suspend fun uploadCustomIcon(png: ByteArray, clientSessionId: String? = null): CustomIconDto =
        http.postMultipart(
            "custom_icons/upload.json", "icon", png, "icon.png", "image/png", CustomIconDto.serializer(),
            fields = clientSessionId?.let { mapOf("clientSessionId" to it) }.orEmpty(),
        )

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
