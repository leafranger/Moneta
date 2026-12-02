package it.finanze.app.data.local

import it.finanze.ezb.dto.TxType
import androidx.room.withTransaction
import java.util.UUID

/** Negozio (tag) creato sul telefono: nome e gruppo in cui metterlo. */
data class NewPlace(val name: String, val groupId: String)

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
    /** Negozio nuovo da creare sul server insieme alla spesa. */
    val newPlace: NewPlace? = null,
)

/**
 * Scrive nel database locale le transazioni create sul telefono (stato `pending`, nessuna rete) e
 * la relativa coda di invio. Tutto avviene in una transazione del database.
 * Con il database chiuso (app bloccata) non fa nulla e non lancia eccezioni.
 */
class LocalWriter(
    private val db: () -> FinanzeDatabase?,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val clock: () -> Long,
) {

    /**
     * Salva la transazione e la mette in coda; restituisce il suo localId, null se il database è chiuso.
     * Con [NewTransaction.newPlace] crea prima il tag `local:<id>` e la sua riga `create_tag`.
     */
    suspend fun save(tx: NewTransaction): String? {
        val db = db() ?: return null
        return db.withTransaction {
            val now = clock()
            var tagIds = tx.tagIds
            val place = tx.newPlace
            if (place != null) {
                val tagId = LOCAL_TAG_PREFIX + newId()
                db.tagDao().insertLocal(
                    TagEntity(
                        id = tagId, name = place.name.trim().take(32), groupId = place.groupId,
                        hidden = false, displayOrder = 0, pending = true,
                    ),
                )
                db.outboxDao().insert(
                    OutboxEntity(
                        op = OutboxOp.CREATE_TAG, entityId = tagId, status = OutboxStatus.PENDING,
                        createdAt = now, updatedAt = now,
                    ),
                )
                tagIds = tagIds + tagId
            }
            val localId = newId()
            // Come una uscita scaricata dal server: nessun conto di destinazione né importo di arrivo
            val hasDestination = tx.type != TxType.EXPENSE.code && tx.destinationAccountId != null
            db.transactionDao().insertLocal(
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
                    tagIds = tagIds.sorted().joinToString(","),
                    comment = tx.comment,
                    syncStatus = SyncStatus.PENDING,
                    baseHash = null,
                    localUpdatedAt = now,
                ),
            )
            db.outboxDao().insert(
                OutboxEntity(
                    op = OutboxOp.CREATE_TRANSACTION, entityId = localId, status = OutboxStatus.PENDING,
                    createdAt = now, updatedAt = now,
                ),
            )
            localId
        }
    }

    /** Annulla una transazione appena salvata; false se il database è chiuso o non è più `pending`. */
    suspend fun undo(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId)
            if (row?.syncStatus != SyncStatus.PENDING) false else removeLocal(db, row)
        }
    }

    /**
     * Toglie dal telefono una spesa mai arrivata sul server, con la sua riga di coda e i negozi
     * locali che nessun'altra spesa usa. False se ha un remoteId o è in invio.
     */
    suspend fun discard(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val row = db.transactionDao().byLocalId(localId)
            if (row == null) false else removeLocal(db, row)
        }
    }

    /**
     * Rimette in coda una spesa `failed` insieme ai negozi locali che non sono riusciti a partire.
     * L'esito sconosciuto resta: se un invio precedente potrebbe essere arrivato, prima si cerca sul server.
     */
    suspend fun retry(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val txRow = db.transactionDao().byLocalId(localId) ?: return@withTransaction false
            val out = db.outboxDao().byEntity(localId)
            if (out == null || out.status != OutboxStatus.FAILED) return@withTransaction false
            val now = clock()
            for (tagId in localTagIds(txRow)) {
                val tagOut = db.outboxDao().byEntity(tagId)
                if (tagOut != null && tagOut.status == OutboxStatus.FAILED) {
                    db.outboxDao().update(requeued(tagOut, now))
                }
            }
            db.outboxDao().update(requeued(out, now))
            db.transactionDao().save(txRow.copy(syncStatus = SyncStatus.PENDING, localUpdatedAt = now))
            true
        }
    }

    /** "Invia comunque": da `needs_review` a `pending` con un nuovo clientSessionId, senza ambiguità. */
    suspend fun sendAnyway(localId: String): Boolean {
        val db = db() ?: return false
        return db.withTransaction {
            val txRow = db.transactionDao().byLocalId(localId) ?: return@withTransaction false
            val out = db.outboxDao().byEntity(localId)
            if (out == null || out.status != OutboxStatus.NEEDS_REVIEW) return@withTransaction false
            val now = clock()
            db.outboxDao().update(requeued(out, now).copy(clientSessionId = newId(), ambiguousSince = null))
            db.transactionDao().save(txRow.copy(syncStatus = SyncStatus.PENDING, localUpdatedAt = now))
            true
        }
    }

    /** Di nuovo `pending`, con i contatori azzerati; l'ambiguità la decide chi chiama. */
    private fun requeued(row: OutboxEntity, now: Long) = row.copy(
        status = OutboxStatus.PENDING, transientFailures = 0, updatedAt = now,
    )

    private fun localTagIds(tx: TransactionEntity): List<String> =
        tx.tagIds.split(",").filter { it.startsWith(LOCAL_TAG_PREFIX) }

    /** Cancella la spesa, la sua riga di coda e i tag locali rimasti senza uso; false se non si può. */
    private suspend fun removeLocal(db: FinanzeDatabase, tx: TransactionEntity): Boolean {
        val out = db.outboxDao().byEntity(tx.localId)
        if (tx.remoteId != null || out?.status == OutboxStatus.PROCESSING) return false
        db.transactionDao().deleteByLocalId(tx.localId)
        if (out != null) db.outboxDao().delete(out.id)
        for (tagId in localTagIds(tx)) {
            if (db.transactionDao().withTag(tagId).isNotEmpty()) continue
            val tagOut = db.outboxDao().byEntity(tagId)
            if (tagOut?.status == OutboxStatus.PROCESSING) continue
            if (tagOut != null) db.outboxDao().delete(tagOut.id)
            db.tagDao().delete(tagId)
        }
        return true
    }
}
