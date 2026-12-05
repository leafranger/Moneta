package it.finanze.app.draft.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Nessuna rete verso Gemini: chi chiama passa al motore del telefono. */
class EngineOffline(cause: Throwable? = null) : IOException("Gemini non raggiungibile", cause)

/** Gemini ha risposto, ma con un errore o senza un risultato leggibile. Il messaggio non contiene mai la chiave. */
class GeminiException(message: String) : Exception(message)

/**
 * Motore di prova che manda foto e frase a Gemini (`generateContent`, risposta JSON con `responseSchema`). La foto parte
 * solo se l'utente ha acceso Gemini: con Gemini spento questa classe non viene creata. La chiave arriva da [key] (il
 * `SecretStore`), va solo nell'header `x-goog-api-key` e non compare né in URL né in `toString`.
 */
class GeminiEngine(
    private val baseUrl: HttpUrl,
    private val key: () -> String?,
    private val model: String = DEFAULT_MODEL,
    private val client: OkHttpClient = defaultClient(),
) : DraftEngine {
    override val name = "Gemini"

    override fun toString() = "GeminiEngine(model=$model)"

    override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
        val apiKey = key()?.takeIf { it.isNotBlank() }
        checkNotNull(apiKey) { "Manca la chiave di Gemini" }
        emit(EngineEvent.Diary("Analisi con Gemini"))
        emit(EngineEvent.Progress(10))

        val request = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments("v1beta/models").addPathSegment("$model:generateContent").build())
            .header("x-goog-api-key", apiKey)
            .post(requestBody(photo, buildPrompt(emptyList(), phrase, now, catalog)).toString().toRequestBody(JSON_TYPE))
            .build()
        val text = try {
            client.newCall(request).await().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw GeminiException("Gemini ha risposto ${response.code}")
                body
            }
        } catch (e: IOException) {
            throw EngineOffline(e)
        }.let(::answerText)
        emit(EngineEvent.Progress(80))

        val output = lenientDecode(text)?.takeIf { it.lines.isNotEmpty() }
            ?: throw GeminiException("Gemini non ha restituito righe leggibili")
        for (line in output.lines) {
            val draftLine = EngineOutput(lines = listOf(line)).toDraft(catalog, "", null, now).lines.single()
            emit(EngineEvent.LineParsed(draftLine))
        }
        emit(EngineEvent.Progress(100))
        emit(EngineEvent.Done(output))
    }.flowOn(Dispatchers.IO)

    private fun answerText(body: String): String {
        val root = try {
            Json.parseToJsonElement(body).jsonObject
        } catch (_: Exception) {
            throw GeminiException("Risposta di Gemini illeggibile")
        }
        return root["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
            ?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?.mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }
            ?.joinToString("")
            ?.takeIf { it.isNotBlank() }
            ?: throw GeminiException("Gemini non ha dato nessuna risposta")
    }

    companion object {
        /**
         * Ultimo Gemini Flash stabile con output strutturato e immagini in ingresso, dall'elenco dei modelli di
         * Google AI Studio (aistudio.google.com/docs/models, consultato il 2026-12-05): `gemini-3.8-flash`.
         * L'utente può cambiarlo.
         */
        const val DEFAULT_MODEL = "gemini-3.8-flash"

        /** Indirizzo di produzione dell'API. */
        const val BASE_URL = "https://generativelanguage.googleapis.com/"

        private val JSON_TYPE = "application/json".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .callTimeout(120, TimeUnit.SECONDS)
            .build()

        private fun requestBody(photo: ByteArray?, prompt: String): JsonObject = buildJsonObject {
            putJsonArray("contents") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        if (photo != null) add(buildJsonObject {
                            putJsonObject("inline_data") {
                                put("mime_type", "image/jpeg")
                                put("data", photo.toByteString().base64())
                            }
                        })
                        add(buildJsonObject { put("text", prompt) })
                    }
                })
            }
            putJsonObject("generationConfig") {
                put("responseMimeType", "application/json")
                put("responseSchema", outputSchema)
                put("temperature", 0)
            }
        }

        private fun type(t: String, description: String? = null) = buildJsonObject {
            put("type", t)
            put("nullable", true)
            if (description != null) put("description", description)
        }

        private fun strings() = buildJsonObject {
            put("type", "ARRAY")
            putJsonObject("items") { put("type", "STRING") }
        }

        private val LINE_ROLES = listOf("MINE", "OF_PERSON", "PAID_BY_PERSON", "OFFERED_BY", "IGNORED", "SPLIT")

        private val personSchema = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("accountId", type("STRING"))
                put("name", type("STRING"))
            }
        }

        private val lineSchema = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("text", type("STRING"))
                put("amount", type("STRING", "Importo in euro come scritto, per esempio 1,20"))
                putJsonObject("role") {
                    put("type", "STRING")
                    put("format", "enum")
                    putJsonArray("enum") { LINE_ROLES.forEach { add(JsonPrimitive(it)) } }
                }
                putJsonObject("people") {
                    put("type", "ARRAY")
                    put("items", personSchema)
                }
                putJsonObject("shares") {
                    put("type", "ARRAY")
                    putJsonObject("items") { put("type", "INTEGER") }
                }
                put("paidBy", personSchema)
                putJsonObject("uncertain") { put("type", "BOOLEAN") }
            }
            putJsonArray("required") { add(JsonPrimitive("text")); add(JsonPrimitive("amount")); add(JsonPrimitive("role")) }
        }

        /**
         * Lo schema di [EngineOutput] nel sottoinsieme OpenAPI di Gemini. Importi solo in euro (`amount`,
         * `receiptTotal`): i campi in centesimi non si chiedono, perché le somme le fa il codice.
         */
        internal val outputSchema: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            putJsonObject("properties") {
                put("place", type("STRING"))
                put("placeTagId", type("STRING"))
                put("date", type("STRING", "AAAA-MM-GG"))
                put("time", type("STRING", "HH:mm"))
                put("receiptTotal", type("STRING", "Totale dello scontrino in euro come scritto"))
                putJsonObject("lines") {
                    put("type", "ARRAY")
                    put("items", lineSchema)
                }
                put("categoryId", type("STRING"))
                put("accountId", type("STRING"))
                put("tagIds", strings())
                put("uncertain", strings())
            }
            putJsonArray("required") { add(JsonPrimitive("lines")) }
        }

        private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation { cancel() }
            enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) = cont.resumeWithException(e)
                override fun onResponse(call: Call, response: Response) = cont.resume(response) { _, r, _ -> r.close() }
            })
        }
    }
}
