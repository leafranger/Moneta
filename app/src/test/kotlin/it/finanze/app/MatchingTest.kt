package it.finanze.app

import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.sync.matches
import it.finanze.app.sync.sameTagName
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Una spesa locale va riconosciuta sul server anche se l'orario differisce di poco
class MatchingTest {

    private fun riga(comment: String = "caffè", destinazione: String? = null, importo: Long = 120) = TransactionEntity(
        localId = "L1", remoteId = null, type = TxType.EXPENSE.code, categoryId = "11", time = 1000,
        utcOffset = 60, sourceAccountId = "21", destinationAccountId = destinazione, sourceAmount = importo,
        destinationAmount = null, hideAmount = false, tagIds = "", comment = comment,
        syncStatus = SyncStatus.PENDING, baseHash = null, localUpdatedAt = 1,
    )

    private fun dto(time: Long = 1000, comment: String = "caffè", destinazione: String? = null, importo: Long = 120) =
        TransactionDto(
            id = "9", type = TxType.EXPENSE, categoryId = "11", time = time, sourceAccountId = "21",
            destinationAccountId = destinazione, sourceAmount = importo, comment = comment,
        )

    @Test
    fun stessaSpesaA59Secondi() = assertTrue(riga().matches(dto(time = 1059)))

    @Test
    fun diversaA61Secondi() = assertFalse(riga().matches(dto(time = 1061)))

    @Test
    fun girocontoNullUgualeZero() = assertTrue(riga(destinazione = null).matches(dto(destinazione = "0")))

    @Test
    fun commentoConSpaziUguale() = assertTrue(riga(comment = " caffè ").matches(dto(comment = "caffè")))

    @Test
    fun commentoLungoTagliatoA255() {
        val lungo = "a".repeat(300)
        assertTrue(riga(comment = lungo).matches(dto(comment = "a".repeat(255))))
    }

    @Test
    fun importoArrivoNonConta() {
        val server = dto().copy(destinationAmount = 120)
        assertTrue(riga().matches(server))
    }

    @Test
    fun importoDiverso() = assertFalse(riga().matches(dto(importo = 121)))

    @Test
    fun nomiNegozioSenzaMaiuscoleESpazi() {
        assertTrue(sameTagName(" coop", "Coop "))
        assertFalse(sameTagName("coop", "conad"))
    }
}
