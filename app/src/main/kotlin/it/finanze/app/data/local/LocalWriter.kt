package it.finanze.app.data.local

import it.finanze.ezb.dto.TxType
import java.util.UUID

/** Dati di una nuova transazione inserita sul telefono. L'importo è in centesimi, sempre positivo. */
data class NewTransaction(
    val type: Int,
    val categoryId: String,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val amountCents: Long,
    val tagIds: List<String>,
    val comment: String = "",
    val time: Long,
    val utcOffsetMinutes: Int,
)

/**
 * Scrive nel database locale le transazioni create sul telefono (stato `pending`, nessuna rete).
 * Con il database chiuso (app bloccata) non fa nulla e non lancia eccezioni.
 */
class LocalWriter(
    private val db: () -> FinanzeDatabase?,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long,
) {

    /** Salva la transazione e restituisce il suo localId; null se il database è chiuso. */
    suspend fun save(tx: NewTransaction): String? {
        val dao = db()?.transactionDao() ?: return null
        val localId = newId()
        // Come una uscita scaricata dal server: nessun conto di destinazione né importo di arrivo
        val hasDestination = tx.type != TxType.EXPENSE.code && tx.destinationAccountId != null
        dao.insertLocal(
            TransactionEntity(
                localId = localId,
                remoteId = null,
                type = tx.type,
                categoryId = tx.categoryId,
                time = tx.time,
                utcOffset = tx.utcOffsetMinutes,
                sourceAccountId = tx.sourceAccountId,
                destinationAccountId = if (hasDestination) tx.destinationAccountId else null,
                sourceAmount = tx.amountCents,
                destinationAmount = if (hasDestination) tx.amountCents else null,
                hideAmount = false,
                tagIds = tx.tagIds.sorted().joinToString(","),
                comment = tx.comment,
                syncStatus = SyncStatus.PENDING,
                baseHash = null,
                localUpdatedAt = clock(),
            ),
        )
        return localId
    }

    /** Annulla una transazione appena salvata; false se il database è chiuso o non è più `pending`. */
    suspend fun undo(localId: String): Boolean {
        val dao = db()?.transactionDao() ?: return false
        return dao.deletePending(localId) > 0
    }
}
