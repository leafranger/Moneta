package it.finanze.ezb

import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Tag
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Test contro il server vero. Si lanciano solo con `./gradlew :ezb-api:contractTest` e leggono
 * la configurazione da variabili d'ambiente (mai da file versionati):
 * - EBK_TEST_TARGET: `lan` (default) o `tailnet`
 * - EBK_TEST_TOKEN: token API generato dall'utente per i test
 * - EBK_TEST_ALLOW_WRITE=1: abilita il test che scrive (solo dopo un backup verificato)
 */
@Tag("contract")
class ContractTest {

    private val token: String? = System.getenv("EBK_TEST_TOKEN")?.takeIf { it.isNotBlank() }

    private fun client(): EzbClient {
        assumeTrue(token != null, "EBK_TEST_TOKEN non impostato: test di contratto saltato")
        val cfg = if (System.getenv("EBK_TEST_TARGET") == "tailnet") EzbConfigs.tailnet(token!!) else EzbConfigs.lan(token!!)
        return EzbClient(cfg)
    }

    @Test
    fun versione220() = runBlocking {
        val c = client()
        assertTrue(c.serverVersion().startsWith("2.2.0"))
    }

    @Test
    fun profiloConTokenApi() = runBlocking {
        assertTrue(client().profile().username.isNotBlank())
    }

    @Test
    fun letturaCompleta() = runBlocking {
        val c = client()
        val nomiConti = c.accounts().flatMap { listOf(it) + it.subAccounts }.map { it.name }
        // I nomi reali possono avere prefissi (es. "Mirko's Cash"): si cerca la parola, non il nome esatto
        val attesi = listOf("Cash", "PostePay", "PayPal")
        assertTrue(attesi.all { parola -> nomiConti.any { it.contains(parola) } }, nomiConti.toString())
        assertTrue(c.tagGroups().any { it.name == "Luogo" })
        assertTrue(c.templates(TemplateType.SCHEDULE).size >= 2)
        val ora = Instant.now().epochSecond
        c.transactionsBetween(ora - 60L * 24 * 3600, ora)
        Unit
    }

    /**
     * Due invii con lo stesso clientSessionId devono restituire la stessa transazione.
     * Se fallisce con due ID diversi, il controllo duplicati del server è spento.
     * Le transazioni create vengono sempre cancellate.
     */
    @Test
    fun duplicatoStessoClientSessionId() = runBlocking {
        val c = client()
        assumeTrue(System.getenv("EBK_TEST_ALLOW_WRITE") == "1", "EBK_TEST_ALLOW_WRITE non impostato: scrittura saltata")
        val cash = c.accounts().first { it.name.contains("Cash") }
        val categoria = c.categories().first { it.type == 2 && it.parentId != "0" }
        val ora = Instant.now()
        val offsetMinuti = ZoneId.of("Europe/Rome").rules.getOffset(ora).totalSeconds / 60
        val sessione = UUID.randomUUID().toString()
        val richiesta = TransactionCreateDto(
            type = TxType.EXPENSE, categoryId = categoria.id, time = ora.epochSecond, utcOffset = offsetMinuti,
            sourceAccountId = cash.id, sourceAmount = 1, comment = "TEST-FINANZE-$sessione", clientSessionId = sessione,
        )
        val creati = mutableSetOf<String>()
        try {
            creati += c.addTransaction(richiesta).id
            creati += c.addTransaction(richiesta).id
            assertEquals(1, creati.size, "controllo duplicati spento: creati ${creati.size} ID")
        } finally {
            creati.forEach { c.deleteTransaction(it) }
        }
    }
}
