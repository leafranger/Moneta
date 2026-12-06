package it.finanze.app

import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.domain.pendingDeltas
import it.finanze.app.domain.txEffect
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import org.junit.Assert.assertEquals
import org.junit.Test

// Il saldo mostrato è quello del server più l'effetto dei movimenti non ancora confermati (spec §6.1)
class PendingBalancesTest {

    private fun riga(
        type: TxType,
        source: String,
        amount: Long,
        destination: String? = null,
        remoteId: String? = null,
        change: String? = null,
        server: TransactionDto? = null,
    ) = TransactionEntity(
        localId = "L1", remoteId = remoteId, type = type.code, categoryId = "5", time = 1, utcOffset = 60,
        sourceAccountId = source, destinationAccountId = destination, sourceAmount = amount, destinationAmount = null,
        hideAmount = false, tagIds = "", comment = "", syncStatus = SyncStatus.PENDING, baseHash = null, localUpdatedAt = 0,
        localChange = change, serverSnapshot = server?.toSnapshot(),
    )

    private fun suServer(source: String, amount: Long, type: TxType = TxType.EXPENSE) = TransactionDto(
        id = "9", type = type, categoryId = "5", time = 1, sourceAccountId = source, sourceAmount = amount,
    )

    @Test
    fun spesaNuovaTogliedallOrigine() {
        assertEquals(mapOf("cash" to -350L), pendingDeltas(listOf(riga(TxType.EXPENSE, "cash", 350))))
    }

    @Test
    fun trasferimentoVersoPersona() {
        assertEquals(
            mapOf("cash" to -500L, "p1" to 500L),
            pendingDeltas(listOf(riga(TxType.TRANSFER, "cash", 500, destination = "p1"))),
        )
    }

    @Test
    fun modificaCambiaConto() {
        val modificata = riga(
            TxType.EXPENSE, "poste", 1200, remoteId = "9", change = LocalChange.MODIFY, server = suServer("cash", 1000),
        )
        assertEquals(mapOf("cash" to 1000L, "poste" to -1200L), pendingDeltas(listOf(modificata)))
    }

    @Test
    fun eliminazioneRestituisce() {
        val eliminata = riga(
            TxType.EXPENSE, "cash", 800, remoteId = "9", change = LocalChange.DELETE, server = suServer("cash", 800),
        )
        assertEquals(mapOf("cash" to 800L), pendingDeltas(listOf(eliminata)))
    }

    @Test
    fun modificaSaldoAggiunge() {
        assertEquals(mapOf("p1" to 2000L), pendingDeltas(listOf(riga(TxType.MODIFY_BALANCE, "p1", 2000))))
    }

    @Test
    fun entrataAggiunge() {
        assertEquals(mapOf("cash" to 700L), txEffect(TxType.INCOME.code, "cash", null, 700, null))
    }

    @Test
    fun trasferimentoTraValuteUsaLImportoDiArrivo() {
        assertEquals(mapOf("cash" to -1000L, "usd" to 1100L), txEffect(TxType.TRANSFER.code, "cash", "usd", 1000, 1100))
    }

    @Test
    fun modificaSoloDelCommentoNonCambiaNulla() {
        val modificata = riga(
            TxType.EXPENSE, "cash", 1000, remoteId = "9", change = LocalChange.MODIFY, server = suServer("cash", 1000),
        )
        assertEquals(emptyMap<String, Long>(), pendingDeltas(listOf(modificata)))
    }

    @Test
    fun piuRigheSiSommano() {
        val righe = listOf(
            riga(TxType.EXPENSE, "cash", 350),
            riga(TxType.TRANSFER, "cash", 500, destination = "p1").copy(localId = "L2"),
        )
        assertEquals(mapOf("cash" to -850L, "p1" to 500L), pendingDeltas(righe))
    }

    @Test
    fun senzaCopiaDelServerIlVecchioEffettoVale0() {
        val modificata = riga(TxType.EXPENSE, "cash", 1200, remoteId = "9", change = LocalChange.MODIFY)
        assertEquals(mapOf("cash" to -1200L), pendingDeltas(listOf(modificata)))
    }
}
