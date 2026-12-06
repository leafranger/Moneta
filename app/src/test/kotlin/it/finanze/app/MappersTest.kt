package it.finanze.app

import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.contentHash
import it.finanze.app.data.remote.picturesList
import it.finanze.app.data.remote.toModifyDto
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.PictureDto
import org.junit.Assert.assertNotNull
import it.finanze.app.data.remote.flatten
import it.finanze.app.data.remote.toCreateDto
import it.finanze.app.data.remote.toEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// La copia locale deve rispecchiare il server senza perdere né inventare dati
class MappersTest {

    private fun conto(id: String, balance: String = "0", figli: List<AccountDto> = emptyList()) =
        AccountDto(id = id, name = "c$id", category = 1, type = 1, currency = "EUR", balance = balance, subAccounts = figli)

    @Test
    fun contoPortaIconaEColore() {
        val e = AccountDto(
            id = "1", name = "Marco", category = 2, type = 1, currency = "EUR", icon = "900", iconType = 0, color = "FFFFFF",
        ).flatten()[0]
        assertEquals("900", e.icon)
        assertEquals(0, e.iconType)
        assertEquals("FFFFFF", e.color)
    }

    @Test
    fun iconType() {
        val e = CategoryDto(id = "1", name = "x", type = 2, iconType = 1, icon = "123456789012").toEntity()
        assertEquals(1, e.iconType)
        assertEquals(0, CategoryDto(id = "1", name = "x", type = 2).toEntity().iconType)
    }

    private fun tx(tagIds: List<String> = listOf("2", "1"), comment: String = "caffè") = TransactionDto(
        id = "9", type = TxType.EXPENSE, categoryId = "11", time = 1796047500, utcOffset = 60,
        sourceAccountId = "21", sourceAmount = 120, tagIds = tagIds, comment = comment,
    )

    private fun riga(tagIds: String = "31,5") = TransactionEntity(
        localId = "L1", remoteId = null, type = TxType.EXPENSE.code, categoryId = "11", time = 1796047500,
        utcOffset = 60, sourceAccountId = "21", destinationAccountId = null, sourceAmount = 120,
        destinationAmount = null, hideAmount = false, tagIds = tagIds, comment = "caffè",
        syncStatus = SyncStatus.PENDING, baseHash = null, localUpdatedAt = 1,
    )

    @Test
    fun creazioneDaRigaLocale() {
        val r = riga().toCreateDto("L1")
        assertEquals(listOf("31", "5"), r.tagIds)
        assertEquals("0", r.destinationAccountId)
        assertEquals(0L, r.destinationAmount)
        assertEquals("L1", r.clientSessionId)
        assertEquals(TxType.EXPENSE, r.type)
    }

    @Test
    fun creazioneConTagLocaleFallisce() {
        assertThrows(IllegalStateException::class.java) { riga("31,local:abc").toCreateDto("L1") }
    }

    @Test
    fun saldoStringaInCentesimi() {
        assertEquals(-1550L, conto("1", "-1550").flatten().single().balanceCents)
        val e = assertThrows(IllegalArgumentException::class.java) { conto("77", "abc").flatten() }
        assertTrue(e.message!!.contains("77"))
    }

    @Test
    fun contiFigliAppiattiti() {
        val lista = conto("1", figli = listOf(conto("2"), conto("3"))).flatten()
        assertEquals(listOf("1", "2", "3"), lista.map { it.id })
        assertEquals(listOf("1", "1"), lista.drop(1).map { it.parentId })
    }

    @Test
    fun hashIgnoraOrdineTag() {
        assertEquals(tx(listOf("2", "1")).baseHash(), tx(listOf("1", "2")).baseHash())
    }

    @Test
    fun hashCambiaConCommento() {
        assertNotEquals(tx(comment = "a").baseHash(), tx(comment = "b").baseHash())
    }

    @Test
    fun transazioneSincronizzata() {
        val e = tx().toEntity("L1", 99)
        assertEquals("L1", e.localId)
        assertEquals("9", e.remoteId)
        assertEquals(SyncStatus.SYNCED, e.syncStatus)
        assertEquals(99L, e.localUpdatedAt)
        assertEquals("1,2", e.tagIds)
        assertEquals(tx().baseHash(), e.baseHash)
    }

    private fun txCompleta(
        tagIds: List<String> = listOf("9", "3"),
        foto: List<String> = listOf("p1", "p2"),
        geo: GeoLocationDto? = GeoLocationDto(45.5, 9.2),
    ) = TransactionDto(
        id = "9", type = TxType.EXPENSE, categoryId = "11", time = 1796047500, utcOffset = 60,
        sourceAccountId = "21", sourceAmount = 120, tagIds = tagIds, comment = "caffè",
        pictures = foto.map { PictureDto(it, "http://x/$it.jpg") }, geoLocation = geo, editable = true,
    )

    @Test
    fun stessaImprontaPerDtoERiga() {
        val dto = txCompleta()
        assertEquals(dto.baseHash(), dto.toEntity("l", 0).contentHash())
    }

    @Test
    fun improntaCambiaConFotoEPosizione() {
        val base = txCompleta().baseHash()
        assertNotEquals(base, txCompleta(foto = listOf("p1")).baseHash())
        assertNotEquals(base, txCompleta(geo = GeoLocationDto(45.6, 9.2)).baseHash())
        assertNotEquals(base, txCompleta(geo = null).baseHash())
        assertEquals(base, txCompleta(tagIds = listOf("3", "9")).baseHash())
    }

    @Test
    fun modifyDtoConservaTutto() {
        val riga = txCompleta().toEntity("l", 0)
        val m = riga.toModifyDto()
        assertEquals("9", m.id)
        assertEquals(listOf("3", "9"), m.tagIds)
        assertEquals(listOf("p1", "p2"), m.pictureIds)
        assertNotNull(m.geoLocation)
        assertEquals("0", m.destinationAccountId)
        assertEquals(listOf("p1", "p2"), riga.picturesList().map { it.pictureId })
    }

    @Test
    fun categoriaConIconaEColore() {
        val c = CategoryDto(id = "11", name = "Caffè", parentId = "1", type = 2, icon = "31", color = "FF6B00").toEntity()
        assertEquals("31", c.icon)
        assertEquals("FF6B00", c.color)
        assertEquals("1", c.parentId)
    }

    @Test
    fun templateCsvTag() {
        val t = TemplateDto(id = "50", type = TxType.EXPENSE, templateType = TemplateType.NORMAL, name = "Caffè", tagIds = listOf("5", "3"))
        assertEquals("3,5", t.toEntity().tagIds)
    }
}
