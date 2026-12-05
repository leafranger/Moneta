package it.finanze.app.draft.engine

import it.finanze.app.draft.LineRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.net.UnknownServiceException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Il PC di casa non risponde (rete, tempo scaduto, 502/503/504 del proxy): chi chiama mette la bozza in attesa. */
class PcUnreachable(cause: Throwable? = null) : IOException("PC di casa non raggiungibile", cause)

/** Il PC ha risposto con un errore vero o senza un risultato leggibile. Il messaggio è il motivo breve, mai l'header. */
class OllamaException(message: String) : Exception(message)

/** Esito di "Prova collegamento": il modello c'è e legge le immagini. */
data class ProbeResult(val modelFound: Boolean, val vision: Boolean)

/**
 * L'indirizzo del PC di casa se ammesso: `https://` verso qualunque host, `http://` solo verso la rete di casa
 * (10/8, 172.16/12, 192.168/16, `.local`). Null se non è un indirizzo o non è ammesso.
 */
fun ollamaUrl(text: String): HttpUrl? {
    val url = text.trim().toHttpUrlOrNull() ?: return null
    return url.takeIf { it.isHttps || isHomeHost(it.host) }
}

/** Cosa non va nell'indirizzo scritto dall'utente, in breve; null se va bene. */
fun ollamaUrlProblem(text: String): String? = when {
    text.isBlank() -> "Manca l'indirizzo"
    text.trim().toHttpUrlOrNull() == null -> "Indirizzo non valido"
    ollamaUrl(text) == null -> "Serve https:// o un indirizzo di casa"
    else -> null
}

private fun isHomeHost(host: String): Boolean {
    if (host.endsWith(".local")) return true
    val parts = host.split('.').map { it.toIntOrNull() ?: return false }
    if (parts.size != 4 || parts.any { it !in 0..255 }) return false
    return parts[0] == 10 || (parts[0] == 172 && parts[1] in 16..31) || (parts[0] == 192 && parts[1] == 168)
}

/**
 * Motore che manda la bozza a Ollama sul PC di casa (`POST <indirizzo>/api/chat`, risposta nello schema di
 * [EngineOutput]). Con [vision] la foto va al PC; senza, la legge l'OCR del telefono ([ocr]) e al PC vanno le righe.
 * L'header di accesso arriva da [header] (nome e valore, il valore dal `SecretStore`) e non compare né in URL, né
 * in `toString`, né nei messaggi degli errori.
 */
class OllamaEngine(
    private val baseUrl: HttpUrl,
    private val model: String,
    private val header: () -> Pair<String, String>?,
    private val vision: Boolean,
    private val ocr: suspend (ByteArray) -> List<OcrLine>,
    private val client: OkHttpClient = defaultClient(),
) : DraftEngine {
    override val name = NAME

    override fun toString() = "OllamaEngine(model=$model, vision=$vision)"

    override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
        val lines = if (photo == null || vision) emptyList() else {
            emit(EngineEvent.Progress(5))
            emit(EngineEvent.Diary("Leggo lo scontrino"))
            readLines(photo).also { read -> read.forEachIndexed { i, line -> emit(EngineEvent.LineRead(i, line)) } }
        }
        emit(EngineEvent.Diary("Analisi sul PC di casa"))
        emit(EngineEvent.Progress(20))

        val body = chatBody(buildPrompt(lines, phrase, now, catalog), photo.takeIf { vision })
        val (code, text) = post("api/chat", body)
        if (code !in 200..299) throw OllamaException(reason(code))
        emit(EngineEvent.Progress(80))

        val output = lenientDecode(answerText(text))?.takeIf { it.lines.isNotEmpty() }
            ?: throw OllamaException("nessuna riga leggibile")
        for (line in output.lines) {
            val draftLine = EngineOutput(lines = listOf(line)).toDraft(catalog, "", null, now).lines.single()
            emit(EngineEvent.LineParsed(draftLine))
        }
        emit(EngineEvent.Progress(100))
        emit(EngineEvent.Done(output))
    }.flowOn(Dispatchers.IO)

    /** "Prova collegamento": `POST /api/show` dice se il modello c'è e, da `capabilities`, se legge le immagini. */
    suspend fun probe(): ProbeResult {
        val (code, text) = post("api/show", buildJsonObject { put("model", model) })
        if (code == 404) return ProbeResult(modelFound = false, vision = false)
        if (code !in 200..299) throw OllamaException(reason(code))
        val capabilities = try {
            Json.parseToJsonElement(text).jsonObject["capabilities"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                .orEmpty()
        } catch (_: IllegalArgumentException) {
            throw OllamaException("risposta illeggibile")
        }
        return ProbeResult(modelFound = true, vision = "vision" in capabilities)
    }

    private suspend fun readLines(photo: ByteArray): List<OcrLine> = try {
        ocr(photo)
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        throw OllamaException("foto illeggibile")
    }

    /** Codice e testo della risposta; rete, tempo scaduto e 502/503/504 diventano [PcUnreachable]. */
    private suspend fun post(path: String, body: JsonObject): Pair<Int, String> {
        val builder = Request.Builder()
            .url(baseUrl.newBuilder().addPathSegments(path).build())
            .post(body.toString().toRequestBody(JSON_TYPE))
        val access = try {
            header()
        } catch (_: Exception) {
            throw OllamaException("header di accesso illeggibile")
        }
        if (access != null) {
            try {
                builder.header(access.first, access.second)
            } catch (_: IllegalArgumentException) {
                // Il messaggio di OkHttp può contenere il valore: non si propaga
                throw OllamaException("header di accesso non valido")
            }
        }
        val answer = try {
            client.newCall(builder.build()).await().use { it.code to it.body?.string().orEmpty() }
        } catch (_: UnknownServiceException) {
            // Android rifiuta http in chiaro: non è il PC spento, riprovare non serve
            throw OllamaException("http non permesso dal telefono")
        } catch (e: IOException) {
            throw PcUnreachable(e)
        }
        if (answer.first in 502..504) throw PcUnreachable()
        return answer
    }

    private fun answerText(body: String): String {
        val content = try {
            Json.parseToJsonElement(body).jsonObject["message"]?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
        } catch (_: IllegalArgumentException) {
            // anche SerializationException: JSON rotto o di un'altra forma
            throw OllamaException("risposta illeggibile")
        }
        return content?.takeIf { it.isNotBlank() } ?: throw OllamaException("risposta vuota")
    }

    private fun chatBody(prompt: String, photo: ByteArray?): JsonObject = buildJsonObject {
        put("model", model)
        putJsonArray("messages") {
            add(buildJsonObject {
                put("role", "user")
                put("content", prompt)
                if (photo != null) putJsonArray("images") { add(JsonPrimitive(photo.toByteString().base64())) }
            })
        }
        put("stream", false)
        put("format", outputSchema)
        putJsonObject("options") { put("temperature", 0) }
    }

    companion object {
        const val NAME = "PC di casa"

        private val JSON_TYPE = "application/json".toMediaType()

        /** Al primo uso Ollama carica il modello in memoria: lettura e chiamata hanno tempi lunghi. */
        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(180, TimeUnit.SECONDS)
            .callTimeout(240, TimeUnit.SECONDS)
            .build()

        /** "PC di casa" scelto senza indirizzo o modello: fallisce subito e la bozza passa al telefono. */
        val unconfigured: DraftEngine = object : DraftEngine {
            override val name = NAME
            override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> =
                flow { throw OllamaException("indirizzo o modello mancante") }
        }

        private fun reason(code: Int) = when (code) {
            401, 403 -> "accesso rifiutato"
            404 -> "modello assente"
            else -> "errore $code"
        }

        private fun type(t: String, description: String? = null) = buildJsonObject {
            put("type", t)
            if (description != null) put("description", description)
        }

        private fun arrayType(items: JsonObject) = buildJsonObject {
            put("type", "array")
            put("items", items)
        }

        private val personSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                put("accountId", type("string"))
                put("name", type("string"))
            }
        }

        private val lineSchema = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                put("text", type("string"))
                put("amount", type("string", "Importo in euro come scritto, per esempio 1,20"))
                putJsonObject("role") {
                    put("type", "string")
                    putJsonArray("enum") { LineRole.entries.forEach { add(JsonPrimitive(it.name)) } }
                }
                put("people", arrayType(personSchema))
                put("shares", arrayType(type("integer")))
                put("paidBy", personSchema)
                put("uncertain", type("boolean"))
            }
            putJsonArray("required") { add(JsonPrimitive("text")); add(JsonPrimitive("amount")); add(JsonPrimitive("role")) }
        }

        /**
         * Lo schema di [EngineOutput] in JSON Schema standard, per il `format` di Ollama. I campi facoltativi non sono
         * fra i `required`; importi solo in euro, perché le somme le fa il codice.
         */
        internal val outputSchema: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                put("place", type("string"))
                put("placeTagId", type("string"))
                put("date", type("string", "AAAA-MM-GG"))
                put("time", type("string", "HH:mm"))
                put("receiptTotal", type("string", "Totale dello scontrino in euro come scritto"))
                put("lines", arrayType(lineSchema))
                put("categoryId", type("string"))
                put("accountId", type("string"))
                put("tagIds", arrayType(type("string")))
                put("uncertain", arrayType(type("string")))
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
