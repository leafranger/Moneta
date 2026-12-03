package it.finanze.ezb

import it.finanze.ezb.dto.TemplateType
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

// Ogni metodo di lettura chiama il percorso giusto con i parametri giusti
class EzbClientReadTest {

    private lateinit var server: MockWebServer
    private lateinit var client: EzbClient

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

    private fun cat(id: String, parent: String, type: Int, figli: String = "[]") =
        """{"id":"$id","name":"c$id","parentId":"$parent","type":$type,"subCategories":$figli}"""

    @Test
    fun serverVersion() = runBlocking {
        risponde("""{"version":"2.2.0","commitHash":"abc"}""")
        assertEquals("2.2.0", client.serverVersion())
        assertEquals("/api/v1/systems/version.json", server.takeRequest().path)
    }

    @Test
    fun accounts() = runBlocking {
        risponde("""[{"id":"1","name":"Cash","category":1,"type":1,"currency":"EUR"}]""")
        assertEquals("Cash", client.accounts().single().name)
        assertEquals("/api/v1/accounts/list.json", server.takeRequest().path)
    }

    @Test
    fun categorieAppiattite() = runBlocking {
        risponde("""{"2":[${cat("10", "0", 2, "[${cat("11", "10", 2)}]")}],"1":[${cat("20", "0", 1)}]}""")
        val ids = client.categories().map { it.id }.toSet()
        assertEquals(setOf("10", "11", "20"), ids)
        assertEquals("/api/v1/transaction/categories/list.json", server.takeRequest().path)
    }

    @Test
    fun tagsEGruppi() = runBlocking {
        risponde("""[{"id":"31","name":"Coop","groupId":"5"}]""")
        risponde("""[{"id":"5","name":"Luogo"}]""")
        assertEquals("5", client.tags().single().groupId)
        assertEquals("Luogo", client.tagGroups().single().name)
        assertEquals("/api/v1/transaction/tags/list.json", server.takeRequest().path)
        assertEquals("/api/v1/transaction/tags/groups/list.json", server.takeRequest().path)
    }

    @Test
    fun templateRicorrenze() = runBlocking {
        risponde("""[{"id":"50","type":3,"templateType":2,"name":"Kena Mobile","sourceAmount":599}]""")
        assertEquals(599L, client.templates(TemplateType.SCHEDULE).single().sourceAmount)
        assertEquals("/api/v1/transaction/templates/list.json?template_type=2", server.takeRequest().path)
    }

    @Test
    fun transazioniPerIntervallo() = runBlocking {
        risponde("""[{"id":"9","type":3,"time":1764500000,"sourceAccountId":"1","sourceAmount":120}]""")
        assertEquals("9", client.transactionsBetween(1764000000, 1764600000).single().id)
        assertEquals(
            "/api/v1/transactions/list/all.json?start_time=1764000000&end_time=1764600000&with_pictures=true",
            server.takeRequest().path,
        )
    }

    @Test
    fun transazioneSingola() = runBlocking {
        risponde("""{"id":"3827462938471625412","type":3,"time":1,"sourceAccountId":"1","sourceAmount":1}""")
        assertEquals("3827462938471625412", client.transaction("3827462938471625412").id)
        assertEquals("/api/v1/transactions/get.json?id=3827462938471625412&with_pictures=true", server.takeRequest().path)
    }

    @Test
    fun getChiedeLeFoto() = runBlocking {
        risponde("""{"id":"7","type":3,"time":1,"sourceAccountId":"1","sourceAmount":1}""")
        client.transaction("7")
        assertEquals("/api/v1/transactions/get.json?id=7&with_pictures=true", server.takeRequest().path)
    }

    @Test
    fun elencoChiedeLeFoto() = runBlocking {
        risponde("[]")
        client.transactionsBetween(10, 20)
        assertEquals(
            "/api/v1/transactions/list/all.json?start_time=10&end_time=20&with_pictures=true",
            server.takeRequest().path,
        )
    }

    @Test
    fun byteDellaFotoConLeStesseCredenziali() = runBlocking {
        server.enqueue(MockResponse().setHeader("Content-Type", "image/jpeg").setBody(okio.Buffer().write(byteArrayOf(1, 2, 3))))
        val byte = client.pictureBytes(server.url("/pictures/77.jpg?token=x").toString())
        assertEquals(listOf<Byte>(1, 2, 3), byte.toList())
        val req = server.takeRequest()
        assertEquals("/pictures/77.jpg?token=x", req.path)
        assertEquals("Bearer tok", req.getHeader("Authorization"))
    }

    @Test
    fun byteDellaFotoSoloDelloStessoHost() {
        assertFailsWith<IllegalArgumentException> {
            runBlocking { client.pictureBytes("https://altro.example.org/pictures/77.jpg") }
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun byteDellaFotoConErroreDelServer() {
        server.enqueue(MockResponse().setHeader("Content-Type", "application/json").setBody("""{"success":false,"errorCode":202001,"errorMessage":"x"}"""))
        assertFailsWith<EzbException.Api> { runBlocking { client.pictureBytes("/pictures/77.jpg") } }
    }
}
