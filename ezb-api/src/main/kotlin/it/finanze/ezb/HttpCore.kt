package it.finanze.ezb

import it.finanze.ezb.dto.Envelope
import it.finanze.ezb.dto.EzbJson
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.logging.HttpLoggingInterceptor
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Trasporto HTTP verso `/api/v1/`: aggiunge autenticazione e fuso orario, interpreta la busta
 * JSON e trasforma ogni problema in una [EzbException]. Nessun retry automatico sulle scritture:
 * decide il Sync Engine, con lo stesso `clientSessionId`.
 *
 * @param logger se presente riceve il log HTTP di base, con l'header Authorization oscurato.
 */
internal class HttpCore(
    private val config: EzbConfig,
    logger: ((String) -> Unit)? = null,
) {
    private val reads: OkHttpClient = OkHttpClient.Builder().apply {
        connectTimeout(5, TimeUnit.SECONDS)
        readTimeout(20, TimeUnit.SECONDS)
        config.lanOverride?.let { (host, address) -> dns(LanDns(host, address)) }
        addInterceptor { chain ->
            chain.proceed(
                chain.request().newBuilder()
                    .header("Authorization", "Bearer ${config.token}")
                    .header("X-Timezone-Name", config.timezone)
                    .build(),
            )
        }
        if (logger != null) {
            addNetworkInterceptor(
                HttpLoggingInterceptor { logger(it) }.apply {
                    level = HttpLoggingInterceptor.Level.HEADERS
                    redactHeader("Authorization")
                },
            )
        }
    }.build()

    // Le scritture non vengono mai ripetute da OkHttp: né dopo un errore di connessione né seguendo
    // un redirect (307/308 rimanderebbe il corpo). Un redirect diventa UnexpectedResponse.
    private val writes: OkHttpClient = reads.newBuilder()
        .retryOnConnectionFailure(false)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val uploads: OkHttpClient = writes.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun <T> get(path: String, query: Map<String, String>, resultSer: KSerializer<T>): T {
        val url = config.baseUrl.newBuilder().addPathSegments("api/v1/$path").apply {
            query.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()
        return execute(reads, Request.Builder().url(url).get().build(), resultSer)
    }

    /**
     * Scarica un file binario (es. una foto) da [url], con le stesse credenziali delle altre chiamate.
     * Una risposta JSON è l'errore del server nella sua busta.
     */
    suspend fun getBytes(url: HttpUrl): ByteArray {
        val response = try {
            reads.newCall(Request.Builder().url(url).get().build()).await()
        } catch (e: IOException) {
            throw EzbException.Network(e)
        }
        return response.use {
            val contentType = it.header("Content-Type")
            if (it.code == 401 || contentType?.contains("json", ignoreCase = true) == true) {
                // Stessa interpretazione degli errori delle API: 401, success:false
                decode(it, JsonElement.serializer())
                throw EzbException.UnexpectedResponse(it.code, contentType)
            }
            if (!it.isSuccessful) throw EzbException.UnexpectedResponse(it.code, contentType)
            try {
                it.body?.bytes() ?: throw EzbException.UnexpectedResponse(it.code, contentType)
            } catch (e: IOException) {
                throw EzbException.Network(e)
            }
        }
    }

    suspend fun <T> postJson(
        path: String,
        body: JsonElement,
        resultSer: KSerializer<T>,
        retryOnConnectionFailure: Boolean = false,
    ): T {
        val request = Request.Builder()
            .url(apiUrl(path))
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
    ): T {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart(field, fileName, file.toRequestBody(mime.toMediaType()))
            .build()
        return execute(uploads, Request.Builder().url(apiUrl(path)).post(body).build(), resultSer)
    }

    private fun apiUrl(path: String) = config.baseUrl.newBuilder().addPathSegments("api/v1/$path").build()

    private suspend fun <T> execute(client: OkHttpClient, request: Request, resultSer: KSerializer<T>): T {
        val response = try {
            client.newCall(request).await()
        } catch (e: IOException) {
            throw EzbException.Network(e)
        }
        return response.use { decode(it, resultSer) }
    }

    private fun <T> decode(response: Response, resultSer: KSerializer<T>): T {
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
