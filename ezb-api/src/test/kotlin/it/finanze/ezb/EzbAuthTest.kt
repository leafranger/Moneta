package it.finanze.ezb

import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.TokenRefreshDto
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull

// Login con nome e password, seconda verifica e codici di recupero: nessun token API di mezzo
class EzbAuthTest {

    private lateinit var server: MockWebServer
    private lateinit var auth: EzbAuth

    @BeforeEach
    fun avvia() {
        server = MockWebServer()
        server.start()
        auth = EzbAuth(EzbBase(server.url("/")))
    }

    @AfterEach
    fun ferma() = server.shutdown()

    private fun json(code: Int, body: String) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun loginMandaNomeEPassword() = runBlocking {
        server.enqueue(json(200, """{"success":true,"result":{"token":"ebk-tk-s","need2FA":false,"user":{"username":"mirko","nickname":"Mirko","email":"a@b.c"}}}"""))
        val r = auth.login("mirko", "segreta1")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/authorize.json", req.path)
        assertEquals("""{"loginName":"mirko","password":"segreta1"}""", req.body.readUtf8())
        assertNull(req.getHeader("Authorization"))
        assertNotNull(req.getHeader("X-Timezone-Name"))
        assertEquals("ebk-tk-s", r.token)
        assertFalse(r.need2FA)
        assertEquals("mirko", r.user?.username)
    }

    @Test
    fun passwordSbagliata() = runBlocking {
        server.enqueue(json(401, """{"success":false,"errorCode":201002,"errorMessage":"no"}"""))
        val e = runCatching { auth.login("mirko", "x") }.exceptionOrNull()
        assertIs<EzbException.Unauthorized>(e)
        assertEquals(201002, e.errorCode)
    }

    @Test
    fun dueFattoriUsaIlTokenTemporaneo() = runBlocking {
        server.enqueue(json(200, """{"success":true,"result":{"token":"ebk-tk-s","need2FA":false}}"""))
        server.enqueue(json(200, """{"success":true,"result":{"token":"ebk-tk-s2"}}"""))
        assertEquals("ebk-tk-s", auth.twoFactor("ebk-2fa-x", "123456").token)
        val a = server.takeRequest()
        assertEquals("/api/2fa/authorize.json", a.path)
        assertEquals("Bearer ebk-2fa-x", a.getHeader("Authorization"))
        assertEquals("""{"passcode":"123456"}""", a.body.readUtf8())
        auth.recovery("ebk-2fa-x", "abcde-fghij")
        val b = server.takeRequest()
        assertEquals("/api/2fa/recovery.json", b.path)
        assertEquals("Bearer ebk-2fa-x", b.getHeader("Authorization"))
        assertEquals("""{"recoveryCode":"abcde-fghij"}""", b.body.readUtf8())
    }

    @Test
    fun troppiTentativi() = runBlocking {
        server.enqueue(json(400, """{"success":false,"errorCode":200018,"errorMessage":"troppi"}"""))
        val e = runCatching { auth.login("mirko", "x") }.exceptionOrNull()
        assertIs<EzbException.Api>(e)
        assertEquals(200018, e.errorCode)
    }

    @Test
    fun loginNonSegueIRedirect() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/altro"))
        val e = runCatching { auth.login("mirko", "x") }.exceptionOrNull()
        assertIs<EzbException.UnexpectedResponse>(e)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun toStringNonContieneIlToken() {
        assertFalse(AuthResponseDto(token = "ebk-tk-segreto").toString().contains("ebk-"))
        assertFalse(TokenRefreshDto(newToken = "ebk-tk-n").toString().contains("ebk-"))
    }
}
