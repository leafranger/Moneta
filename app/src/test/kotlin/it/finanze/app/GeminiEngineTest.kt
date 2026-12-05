package it.finanze.app

import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineOffline
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.GeminiEngine
import it.finanze.app.draft.engine.Named
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64

// Gemini: la chiave sta solo nell'header, la risposta in schema diventa righe, senza rete si lancia EngineOffline
class GeminiEngineTest {
    private val server = MockWebServer()
    private val secret = "AIza-chiave-segreta-123"
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar")),
        accounts = listOf(Named("1", "Contanti")),
        people = listOf(Named("50", "Nicola")),
        places = emptyList(),
        tags = emptyList(),
        defaultAccountId = "1",
    )
    private val photo = byteArrayOf(1, 2, 3, 4)

    @Before fun start() = server.start()

    @After fun stop() = runCatching { server.shutdown() }.let { }

    private fun engine(key: String? = secret) = GeminiEngine(server.url("/"), { key }, "gemini-test")

    private fun reply(text: String) = MockResponse().setBody(
        """{"candidates":[{"content":{"parts":[{"text":${Json.encodeToString(kotlinx.serialization.serializer<String>(), text)}}]}}]}""",
    )

    private val answer = """{"place":"Bar","date":"2026-07-15","time":"12:30","categoryId":"10","accountId":"1","lines":[
        {"text":"Panino","amount":"3,00","role":"MINE"},
        {"text":"Spritz","amount":"5,00","role":"OF_PERSON","people":[{"accountId":"50","name":"Nicola"}]}]}"""

    @Test
    fun chiaveNellHeaderNonNellUrl() {
        server.enqueue(reply(answer))
        runBlocking { engine().run(photo, "frase", 0L, catalog).toList() }
        val req = server.takeRequest()
        assertEquals(secret, req.getHeader("x-goog-api-key"))
        assertFalse(req.requestUrl.toString().contains(secret))
        assertFalse(req.requestUrl.toString().contains("key="))
        assertEquals("/v1beta/models/gemini-test:generateContent", req.requestUrl!!.encodedPath)
        assertEquals("POST", req.method)
    }

    @Test
    fun rispostaInSchema() {
        server.enqueue(reply(answer))
        val events = runBlocking { engine().run(photo, "il mio panino", 0L, catalog).toList() }
        assertEquals("Analisi con Gemini", events.filterIsInstance<EngineEvent.Diary>().first().text)
        val parsed = events.filterIsInstance<EngineEvent.LineParsed>().map { it.line }
        assertEquals(listOf("Panino", "Spritz"), parsed.map { it.text })
        assertEquals(listOf(300L, 500L), parsed.map { it.amountCents })
        val done = events.last() as EngineEvent.Done
        assertEquals(2, done.output.lines.size)
        assertEquals("10", done.output.categoryId)

        val body = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        val cfg = body["generationConfig"]!!.jsonObject
        assertEquals("application/json", cfg["responseMimeType"]!!.jsonPrimitive.content)
        // Lo schema ha una proprietà per ogni campo di EngineOutput, tranne il totale in centesimi: le somme le fa il codice
        val schema = cfg["responseSchema"]!!.jsonObject
        val names = (0 until EngineOutput.serializer().descriptor.elementsCount).map { EngineOutput.serializer().descriptor.getElementName(it) }
        assertEquals((names - "receiptTotalCents").toSet(), schema["properties"]!!.jsonObject.keys)
        assertEquals("OBJECT", schema["type"]!!.jsonPrimitive.content)
        // Foto inline in base64 e prompt senza righe OCR
        val parts = body["contents"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray.map { it.jsonObject }
        val inline = parts.first { "inline_data" in it }["inline_data"]!!.jsonObject
        assertEquals("image/jpeg", inline["mime_type"]!!.jsonPrimitive.content)
        assertEquals(Base64.getEncoder().encodeToString(photo), inline["data"]!!.jsonPrimitive.content)
        val prompt = parts.first { "text" in it }["text"]!!.jsonPrimitive.content
        assertTrue(prompt.contains("il mio panino"))
        assertTrue(prompt.contains("(nessuna)"))
    }

    @Test
    fun senzaFotoNienteInlineData() {
        server.enqueue(reply(answer))
        runBlocking { engine().run(null, "solo frase", 0L, catalog).toList() }
        val body = server.takeRequest().body.readUtf8()
        assertFalse(body.contains("inline_data"))
    }

    @Test
    fun offlineLanciaEngineOffline() {
        val e = engine()
        server.shutdown()
        assertThrows(EngineOffline::class.java) { runBlocking { e.run(photo, "x", 0L, catalog).toList() } }
    }

    @Test
    fun senzaChiaveNessunaRichiesta() {
        assertThrows(IllegalStateException::class.java) { runBlocking { engine(null).run(photo, "x", 0L, catalog).toList() } }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun erroreHttpSenzaChiaveNelMessaggio() {
        server.enqueue(MockResponse().setResponseCode(400).setBody("""{"error":{"message":"API key not valid: $secret"}}"""))
        val e = assertThrows(Exception::class.java) { runBlocking { engine().run(photo, "x", 0L, catalog).toList() } }
        assertFalse(e is EngineOffline)
        assertFalse(e.message.orEmpty().contains(secret))
        assertTrue(e.message.orEmpty().contains("400"))
    }

    @Test
    fun toStringSenzaChiave() {
        assertFalse(engine().toString().contains(secret))
    }
}
