package it.finanze.ezb

import it.finanze.ezb.dto.Envelope
import it.finanze.ezb.dto.EzbJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Trasporto HTTP verso `/api/v1/` (o `/api/` con `root`): aggiunge autenticazione e fuso orario, interpreta la busta
 * JSON e trasforma ogni problema in una [EzbException]. Nessun retry automatico sulle scritture:
 * decide il Sync Engine, con lo stesso `clientSessionId`.
 *
 * @param logger se presente riceve il log HTTP di base, con l'header Authorization oscurato.
 */
internal class HttpCore(
    private val config: EzbConfig,
    logger: ((String) -> Unit)? = null,
) {
    private val reads: OkHttpClient = baseClient(config.lanOverride, logger).newBuilder()
        .addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("Authorization", "Bearer ${config.token}")
                    .header("X-Timezone-Name", config.timezone)
                    .build(),
            )
        }
        .build()

    // Le scritture non vengono mai ripetute da OkHttp: né dopo un errore di connessione né seguendo
    // un redirect (307/308 rimanderebbe il corpo). Un redirect diventa UnexpectedResponse.
    private val writes: OkHttpClient = reads.newBuilder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val uploads: OkHttpClient = writes.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /** Con [root] il percorso è `api/<path>` invece di `api/v1/<path>` (es. `logout.json`). */
    suspend fun <T> get(path: String, query: Map<String, String>, resultSer: KSerializer<T>, root: Boolean = false): T {
        val url = config.baseUrl.newBuilder().addPathSegments(apiPath(path, root)).apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        return execute(reads, Request.Builder().url(url).get().build(), resultSer)
    }

    suspend fun <T> postJson(
        path: String,
        body: JsonElement,
        resultSer: KSerializer<T>,
        retryOnConnectionFailure: Boolean = false,
        root: Boolean = false,
    ): T {
        val request = Request.Builder()
            .url(apiUrl(path, root))
            .post(EzbJson.encodeToString(JsonElement.serializer(), body).toRequestBody(jsonType))
            .build()
        return execute(if (retryOnConnectionFailure) reads else writes, request, resultSer)
    }

    suspend fun <T> postMultipart(
        path: String,
        field: String,
        file: ByteArray,
        fileName: String,
        mime: String,
        resultSer: KSerializer<T>,
        fields: Map<String, String> = emptyMap(),
    ): T {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart(field, fileName, file.toRequestBody(mime.toMediaType()))
            .apply { fields.forEach { (k, v) -> addFormDataPart(k, v) } }
            .build()
        return execute(uploads, Request.Builder().url(apiUrl(path)).post(body).build(), resultSer)
    }

    private fun apiPath(path: String, root: Boolean) = if (root) "api/$path" else "api/v1/$path"

    private fun apiUrl(path: String, root: Boolean = false) =
        config.baseUrl.newBuilder().addPathSegments(apiPath(path, root)).build()

    private suspend fun <T> execute(client: OkHttpClient, request: Request, resultSer: KSerializer<T>): T =
        executeEnvelope(client, request, resultSer)
}

/**
 * Client di base: timeout, DNS di casa e log (se richiesto) con Authorization oscurato.
 * Senza interceptor di autenticazione: lo aggiunge chi lo usa.
 */
internal fun baseClient(lanOverride: Pair<String, InetAddress>?, logger: ((String) -> Unit)? = null): OkHttpClient =
    OkHttpClient.Builder().apply {
        connectTimeout(5, TimeUnit.SECONDS)
        readTimeout(20, TimeUnit.SECONDS)
        lanOverride?.let { (host, address) -> dns(LanDns(host, address)) }
        if (logger != null) {
            addNetworkInterceptor(
                HttpLoggingInterceptor { logger(it) }.apply {
                    level = HttpLoggingInterceptor.Level.HEADERS
                    redactHeader("Authorization")
                },
            )
        }
    }.build()

/** Esegue la richiesta e interpreta la busta; ogni problema di rete diventa [EzbException.Network]. */
internal suspend fun <T> executeEnvelope(client: OkHttpClient, request: Request, resultSer: KSerializer<T>): T {
    val response = try {
        client.newCall(request).await()
    } catch (e: IOException) {
        throw EzbException.Network(e)
    }
    return response.use { decodeEnvelope(it, resultSer) }
}

/** Interpreta la busta JSON di una risposta già ricevuta. */
internal fun <T> decodeEnvelope(response: Response, resultSer: KSerializer<T>): T {
    if (response.code == 401) {
        // Il corpo, se è JSON, dice perché il token è stato rifiutato
        val body = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
        val envelope = runCatching { EzbJson.decodeFromString(Envelope.serializer(JsonElement.serializer()), body) }.getOrNull()
        throw EzbException.Unauthorized(envelope?.errorCode, envelope?.errorMessage)
    }
    val contentType = response.header("Content-Type")
    if (contentType == null || !contentType.contains("json", ignoreCase = true)) {
        throw EzbException.UnexpectedResponse(response.code, contentType)
    }
    val text = try {
        response.body?.string().orEmpty()
    } catch (e: IOException) {
        throw EzbException.Network(e)
    }
    val envelope = try {
        EzbJson.decodeFromString(Envelope.serializer(resultSer), text)
    } catch (e: SerializationException) {
        throw EzbException.UnexpectedResponse(response.code, contentType)
    } catch (e: IllegalArgumentException) {
        throw EzbException.UnexpectedResponse(response.code, contentType)
    }
    if (!envelope.success) {
        throw EzbException.Api(envelope.errorCode ?: 0, envelope.errorMessage.orEmpty(), response.code)
    }
    return envelope.result ?: throw EzbException.UnexpectedResponse(response.code, contentType)
}

/** Esegue la chiamata OkHttp in modo sospendibile; annullare la coroutine annulla la richiesta. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        // Se la coroutine è già stata annullata la risposta viene scartata: va chiusa,
        // altrimenti la connessione non torna nel pool.
        override fun onResponse(call: Call, response: Response) =
            cont.resume(response) { _, _, _ -> response.close() }
        override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
    })
}
