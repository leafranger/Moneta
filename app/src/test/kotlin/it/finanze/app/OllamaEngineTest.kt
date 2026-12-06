package it.finanze.app

import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineOutput
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.OllamaEngine
import it.finanze.app.draft.engine.OllamaException
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.draft.engine.ProbeResult
import it.finanze.app.draft.engine.ollamaUrl
import it.finanze.app.draft.engine.ollamaUrlProblem
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import it.finanze.ezb.EzbConfigs
import it.finanze.ezb.LanDns
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.Base64
import java.util.concurrent.TimeUnit

// PC di casa: chat con schema JSON sotto l'indirizzo dell'utente, header di accesso segreto, irraggiungibile o errore vero
class OllamaEngineTest {
    private val server = MockWebServer()
    private val secret = "valore-segreto-123"
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar")),
        accounts = listOf(Named("1", "Contanti")),
        people = listOf(Named("50", "Nicola")),
        places = emptyList(),
        tags = emptyList(),
        defaultAccountId = "1",
    )
    private val photo = byteArrayOf(1, 2, 3, 4)
    private var ocrCalls = 0

    @Before fun start() = server.start()

    @After fun stop() = runCatching { server.shutdown() }.let { }

    private fun engine(
        vision: Boolean = false,
        header: Pair<String, String>? = null,
        client: OkHttpClient = OllamaEngine.defaultClient(),
    ) = OllamaEngine(
        baseUrl = server.url("/ollama"),
        model = "qwen-test",
        header = { header },
        vision = vision,
        ocr = { ocrCalls++; listOf(OcrLine("PANINO 3,00", null), OcrLine("SPRITZ 5,00", null)) },
        client = client,
    )

    private fun reply(content: String) = MockResponse().setBody(
        """{"model":"qwen-test","message":{"role":"assistant","content":${Json.encodeToString(kotlinx.serialization.serializer<String>(), content)}},"done":true}""",
    )

    private val answer = """{"place":"Bar","categoryId":"10","accountId":"1","lines":[
        {"text":"Panino","amount":"3,00","role":"MINE"},
        {"text":"Spritz","amount":"5,00","role":"OF_PERSON","people":[{"accountId":"50","name":"Nicola"}]}]}"""

    private fun body() = Json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject

    private fun JsonObject.message() = this["messages"]!!.jsonArray.single().jsonObject

    @Test
    fun richiestaChatConSchema() {
        server.enqueue(reply(answer))
        val events = runBlocking { engine().run(null, "il mio panino", 0L, catalog).toList() }

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/ollama/api/chat", req.requestUrl!!.encodedPath)
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals("qwen-test", body["model"]!!.jsonPrimitive.content)
        assertFalse(body["stream"]!!.jsonPrimitive.boolean)
        assertEquals(0, body["options"]!!.jsonObject["temperature"]!!.jsonPrimitive.int)
        // JSON Schema standard: tipi minuscoli, una proprietà per campo di EngineOutput tranne il totale in centesimi
        val format = body["format"]!!.jsonObject
        assertEquals("object", format["type"]!!.jsonPrimitive.content)
        val names = (0 until EngineOutput.serializer().descriptor.elementsCount).map { EngineOutput.serializer().descriptor.getElementName(it) }
        assertEquals((names - "receiptTotalCents").toSet(), format["properties"]!!.jsonObject.keys)
        assertEquals("array", format["properties"]!!.jsonObject["lines"]!!.jsonObject["type"]!!.jsonPrimitive.content)
        val message = body.message()
        assertEquals("user", message["role"]!!.jsonPrimitive.content)
        assertTrue(message["content"]!!.jsonPrimitive.content.contains("il mio panino"))

        assertEquals(listOf("Panino", "Spritz"), events.filterIsInstance<EngineEvent.LineParsed>().map { it.line.text })
        assertEquals(listOf(300L, 500L), events.filterIsInstance<EngineEvent.LineParsed>().map { it.line.amountCents })
        val done = events.last() as EngineEvent.Done
        assertEquals("10", done.output.categoryId)
    }

    @Test
    fun indirizzoConBarraFinale() {
        server.enqueue(reply(answer))
        val e = OllamaEngine(server.url("/ollama/"), "m", { null }, false, { emptyList() })
        runBlocking { e.run(null, "x", 0L, catalog).toList() }
        assertEquals("/ollama/api/chat", server.takeRequest().requestUrl!!.encodedPath)
    }

    @Test
    fun fotoSoloConVision() {
        // Con vision: la foto va in images, niente OCR sul telefono
        server.enqueue(reply(answer))
        val conVista = runBlocking { engine(vision = true).run(photo, "x", 0L, catalog).toList() }
        val immagini = body().message()["images"]!!.jsonArray
        assertEquals(Base64.getEncoder().encodeToString(photo), immagini.single().jsonPrimitive.content)
        assertEquals(0, ocrCalls)
        assertTrue(conVista.none { it is EngineEvent.LineRead })

        // Senza vision: OCR sul telefono, righe nel prompt, eventi LineRead, nessuna immagine
        server.enqueue(reply(answer))
        val senza = runBlocking { engine(vision = false).run(photo, "x", 0L, catalog).toList() }
        val message = body().message()
        assertNull(message["images"])
        assertTrue(message["content"]!!.jsonPrimitive.content.contains("PANINO 3,00"))
        assertEquals(1, ocrCalls)
        assertEquals(listOf("PANINO 3,00", "SPRITZ 5,00"), senza.filterIsInstance<EngineEvent.LineRead>().map { it.line.text })
    }

    @Test
    fun headerDiAccesso() {
        server.enqueue(reply(answer))
        val e = engine(header = "X-Accesso" to secret)
        runBlocking { e.run(null, "x", 0L, catalog).toList() }
        val req = server.takeRequest()
        assertEquals(secret, req.getHeader("X-Accesso"))
        assertFalse(req.requestUrl.toString().contains(secret))
        assertFalse(e.toString().contains(secret))
        // Un valore non valido per un header non finisce nel messaggio dell'errore
        val rotto = engine(header = "X-Accesso" to "$secret\n")
        val err = assertThrows(OllamaException::class.java) { runBlocking { rotto.run(null, "x", 0L, catalog).toList() } }
        assertFalse(err.message.orEmpty().contains(secret))
    }

    @Test
    fun irraggiungibileLanciaPcUnreachable() {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertThrows(PcUnreachable::class.java) { runBlocking { engine().run(null, "x", 0L, catalog).toList() } }
        for (code in listOf(502, 503, 504)) {
            server.enqueue(MockResponse().setResponseCode(code))
            assertThrows("risposta $code", PcUnreachable::class.java) { runBlocking { engine().run(null, "x", 0L, catalog).toList() } }
        }
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val lento = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        assertThrows(PcUnreachable::class.java) { runBlocking { engine(client = lento).run(null, "x", 0L, catalog).toList() } }
        val spento = engine()
        server.shutdown()
        assertThrows(PcUnreachable::class.java) { runBlocking { spento.run(null, "x", 0L, catalog).toList() } }
    }

    @Test
    fun erroreVeroLanciaOllamaException() {
        val e = engine(header = "X-Accesso" to secret)
        server.enqueue(MockResponse().setResponseCode(401).setBody("header $secret rifiutato"))
        val rifiutato = assertThrows(OllamaException::class.java) { runBlocking { e.run(null, "x", 0L, catalog).toList() } }
        assertEquals("accesso rifiutato", rifiutato.message)
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"model 'qwen-test' not found"}"""))
        val assente = assertThrows(OllamaException::class.java) { runBlocking { e.run(null, "x", 0L, catalog).toList() } }
        assertEquals("modello assente", assente.message)
        server.enqueue(MockResponse().setBody("non è json"))
        assertThrows(OllamaException::class.java) { runBlocking { e.run(null, "x", 0L, catalog).toList() } }
        server.enqueue(reply("niente righe"))
        assertThrows(OllamaException::class.java) { runBlocking { e.run(null, "x", 0L, catalog).toList() } }
        server.enqueue(MockResponse().setResponseCode(500))
        val altro = assertThrows(OllamaException::class.java) { runBlocking { e.run(null, "x", 0L, catalog).toList() } }
        assertFalse(altro.message.orEmpty().contains(secret))
    }

    @Test
    fun probeLeggeCapabilities() {
        server.enqueue(MockResponse().setBody("""{"capabilities":["completion","vision"]}"""))
        assertEquals(ProbeResult(modelFound = true, vision = true), runBlocking { engine().probe() })
        val req = server.takeRequest()
        assertEquals("/ollama/api/show", req.requestUrl!!.encodedPath)
        assertEquals("qwen-test", Json.parseToJsonElement(req.body.readUtf8()).jsonObject["model"]!!.jsonPrimitive.content)

        server.enqueue(MockResponse().setBody("""{"capabilities":["completion"]}"""))
        assertEquals(ProbeResult(modelFound = true, vision = false), runBlocking { engine().probe() })
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        assertEquals(ProbeResult(modelFound = false, vision = false), runBlocking { engine().probe() })
        server.enqueue(MockResponse().setResponseCode(503))
        assertThrows(PcUnreachable::class.java) { runBlocking { engine().probe() } }
    }

    @Test
    fun indirizziAmmessi() {
        assertNotNull(ollamaUrl("https://dominio.it/ollama"))
        assertNotNull(ollamaUrl("https://192.168.1.20:11434"))
        // Android blocca http in chiaro: solo https, anche in rete di casa
        assertNull(ollamaUrl("http://dominio.it/ollama"))
        assertNull(ollamaUrl("http://192.168.1.20:11434"))
        assertNull(ollamaUrl("http://pc-di-casa.local:11434"))
        assertNull(ollamaUrl("ftp://dominio.it"))
        assertNull(ollamaUrl("dominio.it"))
        assertNull(ollamaUrlProblem(" https://dominio.it/ollama "))
        assertEquals("Manca l'indirizzo", ollamaUrlProblem(" "))
        assertEquals("Indirizzo non valido", ollamaUrlProblem("dominio.it"))
        assertEquals("Serve un indirizzo https://", ollamaUrlProblem("http://192.168.1.20"))
    }

    @Test
    fun serverDiCasaRisoltoAllIndirizzoDiCasa() {
        val dns = OllamaEngine.defaultClient().dns
        // Sul PC di sviluppo il DNS normale può già dare l'indirizzo di casa: si verifica anche che sia il resolver di casa
        assertTrue(dns is LanDns)
        assertEquals(listOf(EzbConfigs.LAN_ADDRESS), dns.lookup(EzbConfigs.LAN_HOST))
        // Gli altri nomi restano al DNS normale
        assertFalse(dns.lookup("localhost").contains(EzbConfigs.LAN_ADDRESS))
    }

    @Test
    fun nonConfiguratoLanciaOllamaException() {
        assertThrows(OllamaException::class.java) { runBlocking { OllamaEngine.unconfigured.run(null, "x", 0L, catalog).toList() } }
        assertEquals("PC di casa", OllamaEngine.unconfigured.name)
    }
}
