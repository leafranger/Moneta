package it.finanze.ezb

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EzbSessionClientTest {

    private lateinit var server: MockWebServer
    private lateinit var client: EzbSessionClient

    @BeforeEach
    fun avvia() {
        server = MockWebServer()
        server.start()
        client = EzbSessionClient(EzbConfig(server.url("/"), "ebk-tk-s"))
    }

    @AfterEach
    fun ferma() = server.shutdown()

    private fun risponde(result: String) = server.enqueue(
        MockResponse().setHeader("Content-Type", "application/json").setBody("""{"success":true,"result":$result}"""),
    )

    @Test
    fun rinnovoERevoca() = runBlocking {
        risponde("""{"newToken":"ebk-tk-n","oldTokenId":"5","user":{"username":"mirko"}}""")
        risponde("""{"user":{"username":"mirko"}}""")
        risponde("true")
        risponde("true")
        val r = client.refresh()
        assertEquals("ebk-tk-n", r.newToken)
        val a = server.takeRequest()
        assertEquals("POST", a.method)
        assertEquals("/api/v1/tokens/refresh.json", a.path)
        assertEquals("Bearer ebk-tk-s", a.getHeader("Authorization"))
        assertNull(client.refresh().newToken)
        server.takeRequest()
        client.revoke("77")
        val b = server.takeRequest()
        assertEquals("/api/v1/tokens/revoke.json", b.path)
        assertEquals("""{"tokenId":"77"}""", b.body.readUtf8())
        client.logout()
        val c = server.takeRequest()
        assertEquals("GET", c.method)
        assertEquals("/api/logout.json", c.path)
    }

    @Test
    fun downloadConTokenInQuery() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3, -1)
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(Buffer().write(bytes)))
        assertContentEquals(bytes, client.download("pictures/5.jpg", "ebk-tk.p-abc"))
        val req = server.takeRequest()
        assertEquals("/pictures/5.jpg?token=ebk-tk.p-abc", req.path)
        assertNull(req.getHeader("Authorization"))

        server.enqueue(
            MockResponse().setResponseCode(401).setHeader("Content-Type", "application/json")
                .setBody("""{"success":false,"errorCode":202003,"errorMessage":"scaduto"}"""),
        )
        val e = runCatching { client.download("pictures/5.jpg", "x") }.exceptionOrNull()
        assertIs<EzbException.Unauthorized>(e)
        assertEquals(202003, e.errorCode)
    }

    @Test
    fun downloadNonSegueIRedirect() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url("/altrove.jpg").toString()))
        val e = runCatching { client.download("pictures/5.jpg", "x") }.exceptionOrNull()
        assertIs<EzbException.UnexpectedResponse>(e)
        assertEquals(1, server.requestCount)
    }

    @Test
    fun downloadRifiutaUnTipoCheNonEUnImmagine() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "text/html").setBody("<html>"))
        val e = runCatching { client.download("pictures/5.jpg", "x") }.exceptionOrNull()
        assertIs<EzbException.UnexpectedResponse>(e)
        Unit
    }

    @Test
    fun downloadAccettaOctetStream() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/octet-stream").setBody("img"))
        assertEquals("img", client.download("pictures/5.jpg", "x").decodeToString())
    }

    @Test
    fun downloadRifiutaUnJson() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json; charset=utf-8").setBody("{}"))
        val e = runCatching { client.download("pictures/5.jpg", "x") }.exceptionOrNull()
        assertIs<EzbException.UnexpectedResponse>(e)
        Unit
    }

    @Test
    fun downloadStatoInatteso() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(404).setBody("no"))
        val e = runCatching { client.download("pictures/5.jpg", "x") }.exceptionOrNull()
        assertIs<EzbException.UnexpectedResponse>(e)
        Unit
    }

    @Test
    fun iconePersonalizzate() = runBlocking {
        risponde("""{"items":[{"id":"9","displayOrder":1,"originalUrl":"https://x/icons/9.png?token=t"}],"expiresAt":1700000000}""")
        val l = client.customIcons()
        assertEquals("/api/v1/custom_icons/list.json", server.takeRequest().path)
        assertEquals("9", l.items.single().id)
        assertEquals(1700000000L, l.expiresAt)
        assertFalse(l.toString().contains("token="))
    }

    @Test
    fun uploadPicture() = runBlocking {
        risponde("""{"pictureId":"77","originalUrl":"/pictures/77.jpg?token=segreto"}""")
        val foto = client.uploadPicture(byteArrayOf(1, 2, 3), "g1.jpg", "image/jpeg", clientSessionId = "g1")
        assertEquals("77", foto.pictureId)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/transaction/pictures/upload.json", req.path)
        // Con la sessione, non con il token API
        assertEquals("Bearer ebk-tk-s", req.getHeader("Authorization"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"picture\"; filename=\"g1.jpg\""), body)
        assertTrue(body.contains("Content-Type: image/jpeg"), body)
        // L'anti-duplicato del server per le foto: stesso clientSessionId, stessa foto
        assertTrue(body.contains("name=\"clientSessionId\""), body)
        assertTrue(body.contains("g1"), body)
        assertFalse(foto.toString().contains("token"))
    }

    @Test
    fun uploadCustomIcon() = runBlocking {
        risponde("""{"id":"31","displayOrder":2,"originalUrl":"https://x/icons/31.png?token=segreto"}""")
        val icona = client.uploadCustomIcon(byteArrayOf(1, 2, 3), clientSessionId = "i1")
        assertEquals("31", icona.id)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/custom_icons/upload.json", req.path)
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"icon\"; filename=\"icon.png\""), body)
        assertTrue(body.contains("Content-Type: image/png"), body)
        assertTrue(body.contains("name=\"clientSessionId\""), body)
        assertFalse(icona.toString().contains("token"))
    }

    @Test
    fun transazioneConFoto() = runBlocking {
        risponde("""{"id":"7","type":3,"time":1,"sourceAccountId":"1","sourceAmount":1}""")
        assertEquals("7", client.transaction("7").id)
        assertEquals("/api/v1/transactions/get.json?id=7&with_pictures=true", server.takeRequest().path)
    }
}
