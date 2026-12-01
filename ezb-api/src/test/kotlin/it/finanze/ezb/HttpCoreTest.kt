package it.finanze.ezb

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Verifica header, mapping degli errori e che il token non finisca nei log
class HttpCoreTest {

    private lateinit var server: MockWebServer
    private val versione = MapSerializer(String.serializer(), String.serializer())

    @BeforeEach
    fun avvia() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun ferma() = server.shutdown()

    private fun core(logger: ((String) -> Unit)? = null) =
        HttpCore(EzbConfig(server.url("/"), "tok"), logger)

    private fun json(code: Int, body: String) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun aggiungeHeader() = runBlocking {
        server.enqueue(json(200, """{"success":true,"result":{"version":"2.2.0"}}"""))
        val r = core().get("systems/version.json", emptyMap(), versione)
        assertEquals("2.2.0", r["version"])
        val req = server.takeRequest()
        assertEquals("/api/v1/systems/version.json", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
        assertEquals("Europe/Rome", req.getHeader("X-Timezone-Name"))
    }

    @Test
    fun successFalseDiventaApi() = runBlocking {
        server.enqueue(json(200, """{"success":false,"errorCode":200004,"errorMessage":"m"}"""))
        val e = assertFailsWith<EzbException.Api> { core().get("systems/version.json", emptyMap(), versione) }
        assertEquals(200004, e.errorCode)
        assertEquals("m", e.errorMessage)
        assertEquals(200, e.httpStatus)
    }

    @Test
    fun http401DiventaUnauthorized() = runBlocking {
        server.enqueue(json(401, """{"success":false,"errorCode":202001,"errorMessage":"token invalid"}"""))
        assertFailsWith<EzbException.Unauthorized> { core().get("systems/version.json", emptyMap(), versione) }
        Unit
    }

    @Test
    fun http401ConservaCodiceServer() = runBlocking {
        server.enqueue(json(401, """{"success":false,"errorCode":202001,"errorMessage":"token is invalid"}"""))
        val e = assertFailsWith<EzbException.Unauthorized> { core().get("systems/version.json", emptyMap(), versione) }
        assertEquals(202001, e.errorCode)
        assertEquals("token is invalid", e.errorMessage)
        assertTrue(e.message!!.contains("202001"))
    }

    @Test
    fun http401SenzaCorpoResta() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(401))
        val e = assertFailsWith<EzbException.Unauthorized> { core().get("systems/version.json", emptyMap(), versione) }
        assertEquals(null, e.errorCode)
    }

    @Test
    fun htmlDiventaUnexpected() = runBlocking {
        server.enqueue(
            MockResponse().setResponseCode(404).setHeader("Content-Type", "text/html").setBody("404 page not found"),
        )
        val e = assertFailsWith<EzbException.UnexpectedResponse> {
            core().get("systems/version.json", emptyMap(), versione)
        }
        assertEquals(404, e.httpStatus)
        assertTrue(e.contentType!!.startsWith("text/html"))
    }

    @Test
    fun ioDiventaNetwork() = runBlocking {
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))
        assertFailsWith<EzbException.Network> { core().get("systems/version.json", emptyMap(), versione) }
        Unit
    }

    @Test
    fun tokenNonNeiLog() = runBlocking {
        val righe = mutableListOf<String>()
        server.enqueue(json(200, """{"success":true,"result":{"version":"2.2.0"}}"""))
        core { righe += it }.get("systems/version.json", emptyMap(), versione)
        assertTrue(righe.isNotEmpty(), "il logger deve essere stato usato")
        assertFalse(righe.any { it.contains("tok") }, righe.joinToString("\n"))
        assertFalse(EzbConfig(server.url("/"), "tok").toString().contains("tok"))
    }
}
