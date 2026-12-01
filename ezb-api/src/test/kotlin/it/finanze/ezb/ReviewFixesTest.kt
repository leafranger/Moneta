package it.finanze.ezb

import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Regressioni trovate nella revisione finale della fase 0
class ReviewFixesTest {

    private val url = "https://example.invalid/".toHttpUrl()

    @Test
    fun tokenConSpaziVieneRipulito() {
        assertEquals("tok", EzbConfig(url, " tok\n").token)
    }

    @Test
    fun tokenNonValidoRifiutatoSenzaMostrarlo() {
        val e = assertFailsWith<IllegalArgumentException> { EzbConfig(url, "to kèn") }
        assertFalse(e.message.orEmpty().contains("to kèn"))
        assertFailsWith<IllegalArgumentException> { EzbConfig(url, "   ") }
    }

    @Test
    fun scritturaNonSegueRedirect() = runBlocking {
        val server = MockWebServer()
        server.start()
        try {
            server.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/altrove"))
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json")
                    .setBody("""{"success":true,"result":{"id":"9","type":3,"time":1,"sourceAccountId":"1","sourceAmount":1}}"""),
            )
            val client = EzbClient(EzbConfig(server.url("/"), "tok"))
            val spesa = TransactionCreateDto(
                type = TxType.EXPENSE, categoryId = "1", time = 1, utcOffset = 60,
                sourceAccountId = "1", sourceAmount = 1, clientSessionId = "s",
            )
            val e = assertFailsWith<EzbException.UnexpectedResponse> { client.addTransaction(spesa) }
            assertEquals(307, e.httpStatus)
            assertEquals(1, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rispostaArrivataDopoAnnullamentoVieneChiusa() = runBlocking {
        val chiamata = ChiamataManuale()
        val attesa = async(start = CoroutineStart.UNDISPATCHED) { chiamata.await() }
        attesa.cancel()
        val corpo = CorpoTracciato()
        chiamata.callback!!.onResponse(chiamata, risposta(chiamata.request(), corpo))
        assertTrue(corpo.chiuso, "la risposta scartata deve essere chiusa, altrimenti la connessione resta bloccata")
    }

    private fun risposta(request: Request, body: ResponseBody) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build()

    private class CorpoTracciato : ResponseBody() {
        var chiuso = false
        override fun contentType() = "application/json".toMediaType()
        override fun contentLength() = 0L
        override fun source(): BufferedSource = Buffer()
        override fun close() {
            chiuso = true
        }
    }

    /** Call finta: conserva il callback per farlo scattare quando vuole il test. */
    private class ChiamataManuale : Call {
        var callback: Callback? = null
        private val req = Request.Builder().url("https://example.invalid/").build()
        override fun request() = req
        override fun execute(): Response = throw UnsupportedOperationException()
        override fun enqueue(responseCallback: Callback) {
            callback = responseCallback
        }
        override fun cancel() {}
        override fun isExecuted() = callback != null
        override fun isCanceled() = false
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = this
    }
}
