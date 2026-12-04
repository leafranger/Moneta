package it.finanze.ezb

import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.Envelope
import it.finanze.ezb.dto.EzbJson
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

// Verifica che i DTO leggano e scrivano il JSON di ezBookkeeping 2.2.0 senza perdere dati
class DtoParsingTest {

    private val idEnorme = "3827462938471625412"

    private val transazioneJson = """
        {"id":"$idEnorme","timeSequenceId":"1764500000000","type":3,"categoryId":"11",
         "time":1764500000,"utcOffset":60,"sourceAccountId":"21","sourceAmount":1234,
         "hideAmount":false,"tagIds":["31"],"comment":"caffè","editable":true}
    """.trimIndent()

    private fun create(sourceAccountId: String = "21") = TransactionCreateDto(
        type = TxType.EXPENSE,
        categoryId = "11",
        time = 1764500000,
        utcOffset = 60,
        sourceAccountId = sourceAccountId,
        sourceAmount = 120,
        destinationAmount = 0,
        tagIds = listOf("31"),
        comment = "caffè",
        clientSessionId = "6f1c2c1e-0000-4000-8000-000000000001",
    )

    @Test
    fun idEnormeRestaStringa() {
        val dto = EzbJson.decodeFromString(TransactionDto.serializer(), transazioneJson)
        assertEquals(idEnorme, dto.id)

        val json = EzbJson.encodeToString(TransactionCreateDto.serializer(), create(sourceAccountId = idEnorme))
        assertTrue(json.contains("\"sourceAccountId\":\"$idEnorme\""), json)
    }

    @Test
    fun importoInCentesimi() {
        val dto = EzbJson.decodeFromString(TransactionDto.serializer(), transazioneJson)
        assertEquals(1234L, dto.sourceAmount)
    }

    @Test
    fun tipoNumerico() {
        val dto = EzbJson.decodeFromString(TransactionDto.serializer(), transazioneJson)
        assertEquals(TxType.EXPENSE, dto.type)
        assertEquals("4", EzbJson.encodeToString(TxType.serializer(), TxType.TRANSFER))
    }

    @Test
    fun envelopeErrore() {
        val env = EzbJson.decodeFromString(
            Envelope.serializer(TransactionDto.serializer()),
            """{"success":false,"errorCode":100001,"errorMessage":"x"}""",
        )
        assertFalse(env.success)
        assertEquals(100001, env.errorCode)
        assertEquals("x", env.errorMessage)
    }

    @Test
    fun campiSconosciutiIgnorati() {
        val conExtra = transazioneJson.dropLast(1) +
            ""","category":{"id":"11","name":"Bar"},"pictures":[{"pictureId":"1"}],"nuovoCampo":7}"""
        val dto = EzbJson.decodeFromString(TransactionDto.serializer(), conExtra)
        assertEquals("caffè", dto.comment)
    }

    @Test
    fun createContieneClientSessionId() {
        val json = EzbJson.encodeToString(TransactionCreateDto.serializer(), create())
        assertTrue(json.contains("\"clientSessionId\":\"6f1c2c1e-0000-4000-8000-000000000001\""), json)
        assertTrue(json.contains("\"comment\":\"caffè\""), json)
        assertTrue(json.contains("\"type\":3"), json)
    }

    @Test
    fun contiAnnidati() {
        val json = """[{"id":"1","name":"Cash","parentId":"0","category":1,"type":1,"icon":"1",
            "iconType":0,"color":"000000","currency":"EUR","balance":"1500","comment":"",
            "displayOrder":1,"isAsset":true,"hidden":false,
            "subAccounts":[{"id":"2","name":"Sub","parentId":"1","category":1,"type":1,"icon":"1",
            "color":"000000","currency":"EUR","balance":"0","displayOrder":1,"hidden":false}]}]"""
        val conti = EzbJson.decodeFromString(ListSerializer(AccountDto.serializer()), json)
        assertEquals("1500", conti[0].balance)
        assertEquals("2", conti[0].subAccounts.single().id)
    }

    @Test
    fun categoriePerTipo() {
        val json = """{"2":[{"id":"10","name":"Ristoranti e bar","parentId":"0","type":2,"icon":"1",
            "color":"ff0000","displayOrder":1,"hidden":false,
            "subCategories":[{"id":"11","name":"Bar","parentId":"10","type":2,"icon":"1",
            "color":"ff0000","displayOrder":1,"hidden":false}]}]}"""
        val mappa = EzbJson.decodeFromString(
            MapSerializer(String.serializer(), ListSerializer(CategoryDto.serializer())), json,
        )
        assertEquals("Bar", mappa.getValue("2")[0].subCategories.single().name)
    }

    @Test
    fun templateConCampiTransazioneInline() {
        val json = """{"id":"50","type":3,"categoryId":"60","sourceAccountId":"21","sourceAmount":2196,
            "tagIds":[],"comment":"","templateType":2,"name":"Claude Pro",
            "scheduledFrequencyType":2,"scheduledFrequency":"8","nextScheduledTime":1765152000,
            "displayOrder":1,"hidden":false}"""
        val t = EzbJson.decodeFromString(TemplateDto.serializer(), json)
        assertEquals(TemplateType.SCHEDULE, t.templateType)
        assertEquals(2196L, t.sourceAmount)
        assertEquals("8", t.scheduledFrequency)
    }

    @Test
    fun transazioneConFotoEPosizione() {
        val json = """
            {"id":"9","type":3,"time":1,"sourceAccountId":"1","sourceAmount":1,
             "pictures":[{"pictureId":"77","originalUrl":"https://h/pictures/77.jpg"},{"pictureId":"78","originalUrl":"https://h/pictures/78.png"}],
             "geoLocation":{"latitude":45.46,"longitude":9.19}}
        """.trimIndent()
        val dto = EzbJson.decodeFromString(TransactionDto.serializer(), json)
        assertEquals(2, dto.pictures.size)
        assertEquals("77", dto.pictures[0].pictureId)
        assertEquals(GeoLocationDto(45.46, 9.19), dto.geoLocation)

        val senza = EzbJson.decodeFromString(TransactionDto.serializer(), transazioneJson)
        assertEquals(emptyList(), senza.pictures)
        assertEquals(null, senza.geoLocation)
    }
}
