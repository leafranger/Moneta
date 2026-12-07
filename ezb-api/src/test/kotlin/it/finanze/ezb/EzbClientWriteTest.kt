package it.finanze.ezb

import it.finanze.ezb.dto.AccountCreateDto
import it.finanze.ezb.dto.AccountModifyDto
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.TransactionModifyDto
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

// Le scritture mandano i campi giusti e non vengono mai ritentate di nascosto
class EzbClientWriteTest {

    private lateinit var server: MockWebServer
    private lateinit var client: EzbClient
    private val sessione = "6f1c2c1e-0000-4000-8000-000000000001"
    private val transazione = """{"id":"9","type":3,"time":1,"sourceAccountId":"1","sourceAmount":120}"""

    @BeforeEach
    fun avvia() {
        server = MockWebServer()
        server.start()
        client = EzbClient(EzbConfig(server.url("/"), "tok"))
    }

    @AfterEach
    fun ferma() = server.shutdown()

    private fun risponde(result: String) = server.enqueue(
        MockResponse().setHeader("Content-Type", "application/json").setBody("""{"success":true,"result":$result}"""),
    )

    private fun spesa() = TransactionCreateDto(
        type = TxType.EXPENSE, categoryId = "11", time = 1764500000, utcOffset = 60,
        sourceAccountId = "3827462938471625412", sourceAmount = 120, clientSessionId = sessione,
    )

    @Test
    fun modificaContoNonInviaSaldoNeValuta() = runBlocking {
        risponde("""{"id":"5","name":"Marco","category":2,"type":1,"currency":"EUR"}""")
        val req = AccountModifyDto(
            id = "5", name = "Marco", category = 2, icon = "900", iconType = 0, color = "FFFFFF",
            comment = "", hidden = true,
        )
        assertEquals("5", client.modifyAccount(req).id)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/api/v1/accounts/modify.json", r.path)
        val body = r.body.readUtf8()
        assertTrue(body.contains("\"id\":\"5\""), body)
        assertTrue(body.contains("\"hidden\":true"), body)
        assertTrue(body.contains("\"icon\":\"900\""), body)
        assertFalse(body.contains("balance"), body)
        assertFalse(body.contains("currency"), body)
    }

    @Test
    fun contoSingolo() = runBlocking {
        risponde("""{"id":"5","name":"Marco","category":2,"type":1,"currency":"EUR"}""")
        assertEquals("Marco", client.account("5").name)
        assertEquals("/api/v1/accounts/get.json?id=5", server.takeRequest().path)
    }

    @Test
    fun addInviaClientSessionId() = runBlocking {
        risponde(transazione)
        assertEquals("9", client.addTransaction(spesa()).id)
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/transactions/add.json", req.path)
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"clientSessionId\":\"$sessione\""), body)
        assertTrue(body.contains("\"sourceAccountId\":\"3827462938471625412\""), body)
        assertTrue(body.contains("\"sourceAmount\":120"), body)
    }

    @Test
    fun addNonRitentaDaSolo() = runBlocking {
        // Il caso reale: connessione riusata dal pool che cade dopo l'invio della richiesta.
        // OkHttp con retryOnConnectionFailure(true) rimanderebbe la POST in silenzio.
        risponde(transazione)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        risponde(transazione)
        client.addTransaction(spesa())
        assertFailsWith<EzbException.Network> { client.addTransaction(spesa()) }
        server.takeRequest(1, TimeUnit.SECONDS)
        server.takeRequest(1, TimeUnit.SECONDS)
        assertEquals(2, server.requestCount)
    }

    @Test
    fun deleteInviaIdStringa() = runBlocking {
        risponde("true")
        client.deleteTransaction("3827462938471625412")
        val req = server.takeRequest()
        assertEquals("/api/v1/transactions/delete.json", req.path)
        assertEquals("""{"id":"3827462938471625412"}""", req.body.readUtf8())
    }

    @Test
    fun deleteAccount() = runBlocking {
        risponde("true")
        client.deleteAccount("42")
        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/api/v1/accounts/delete.json", req.path)
        assertEquals("""{"id":"42"}""", req.body.readUtf8())
    }

    @Test
    fun uploadMultipart() = runBlocking {
        risponde("""{"pictureId":"77","originalUrl":"/pictures/x.jpg?token=segreto"}""")
        assertEquals("77", client.uploadPicture(byteArrayOf(1, 2, 3), "scontrino.jpg", "image/jpeg").pictureId)
        val req = server.takeRequest()
        assertEquals("/api/v1/transaction/pictures/upload.json", req.path)
        assertTrue(req.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        val body = req.body.readUtf8()
        assertTrue(body.contains("name=\"picture\"; filename=\"scontrino.jpg\""), body)
    }

    @Test
    fun addTagNelGruppo() = runBlocking {
        risponde("""{"id":"40","name":"Bar Centrale","groupId":"5"}""")
        assertEquals("40", client.addTag("Bar Centrale", "5").id)
        val req = server.takeRequest()
        assertEquals("/api/v1/transaction/tags/add.json", req.path)
        assertEquals("""{"groupId":"5","name":"Bar Centrale"}""", req.body.readUtf8())
    }

    @Test
    fun addAccountBalanceStringa() = runBlocking {
        risponde("""{"id":"70","name":"Nicola","category":6,"type":1,"currency":"EUR","balance":"0"}""")
        val conto = AccountCreateDto(name = "Nicola", category = 6, icon = "1", color = "000000", clientSessionId = sessione)
        assertEquals("70", client.addAccount(conto).id)
        val req = server.takeRequest()
        assertEquals("/api/v1/accounts/add.json", req.path)
        val body = req.body.readUtf8()
        assertTrue(body.contains("\"balance\":\"0\""), body)
        assertTrue(body.contains("\"clientSessionId\":\"$sessione\""), body)
    }

    private fun modifica(geo: GeoLocationDto?) = TransactionModifyDto(
        id = "9", type = TxType.EXPENSE, categoryId = "11", time = 1764500000, utcOffset = 60,
        sourceAccountId = "1", sourceAmount = 120, geoLocation = geo,
    )

    @Test
    fun modifyMandaLaPosizione() = runBlocking {
        risponde(transazione)
        risponde(transazione)
        client.modifyTransaction(modifica(GeoLocationDto(45.46, 9.19)))
        client.modifyTransaction(modifica(null))
        val con = server.takeRequest()
        assertEquals("/api/v1/transactions/modify.json", con.path)
        val bodyCon = con.body.readUtf8()
        assertTrue(bodyCon.contains("\"geoLocation\":{\"latitude\":45.46,\"longitude\":9.19}"), bodyCon)
        val bodySenza = server.takeRequest().body.readUtf8()
        assertFalse(bodySenza.contains("geoLocation"), bodySenza)
    }

    private fun errore(codice: Int) = server.enqueue(
        MockResponse().setResponseCode(400).setHeader("Content-Type", "application/json")
            .setBody("""{"success":false,"errorCode":$codice,"errorMessage":"x"}"""),
    )

    @Test
    fun erroriRiconosciuti() = runBlocking {
        errore(205001)
        errore(200004)
        errore(202001)
        val nonTrovata = assertFailsWith<EzbException.Api> { client.modifyTransaction(modifica(null)) }
        assertTrue(nonTrovata.isNotFound)
        assertFalse(nonTrovata.isNothingWillBeUpdated)
        val nulla = assertFailsWith<EzbException.Api> { client.modifyTransaction(modifica(null)) }
        assertTrue(nulla.isNothingWillBeUpdated)
        assertFalse(nulla.isNotFound)
        val altro = assertFailsWith<EzbException.Api> { client.modifyTransaction(modifica(null)) }
        assertFalse(altro.isNotFound || altro.isNothingWillBeUpdated)
    }
}
