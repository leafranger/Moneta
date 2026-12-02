package it.finanze.app.sync

import androidx.room.withTransaction
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LOCAL_TAG_PREFIX
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.data.remote.RemoteWriter
import it.finanze.app.data.remote.baseHash
import it.finanze.app.data.remote.toCreateDto
import it.finanze.app.data.remote.toEntity
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TransactionDto
import kotlin.coroutines.cancellation.CancellationException

/**
 * Porta sul server la coda di invio (design §6.3), riga per riga in ordine di id.
 * Ogni riga passa a `processing` con una scrittura propria prima della chiamata; l'esito si scrive
 * in una transazione del database, quindi un blocco a metà non lascia dati mezzi scritti.
 *
 * @param clock ora corrente in secondi Unix.
 * @param holdSeconds durata di "Annulla": una spesa più giovane non parte.
 */
class PushSync(
    private val db: FinanzeDatabase,
    private val read: RemoteSource,
    private val write: RemoteWriter,
    private val clock: () -> Long,
    private val holdSeconds: () -> Long,
) {

    /** Come prosegue il giro dopo una riga. */
    private sealed interface Step {
        data object Next : Step
        data class Stop(val state: SyncState) : Step
    }

    /** Errori scritti in questo giro: se ce ne sono, l'ultimo errore dell'invio resta. */
    private var errors = false

    /** Svuota la coda. Done(clock()) anche con righe failed; Offline / TokenInvalid fermano il giro. */
    suspend fun push(): SyncState = try {
        drain()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        // Rete di sicurezza: es. database chiuso dal blocco durante l'invio
        SyncState.Error("Invio interrotto (${e.javaClass.simpleName})")
    }

    private suspend fun drain(): SyncState {
        errors = false
        for (row in db.outboxDao().active()) {
            val step = when (row.op) {
                OutboxOp.CREATE_TAG -> pushTag(row)
                OutboxOp.CREATE_TRANSACTION -> pushTransaction(row)
                else -> Step.Next
            }
            if (step is Step.Stop) return step.state
        }
        if (!errors && db.outboxDao().countActive() == 0) db.metadataDao().delete(MetaKeys.LAST_PUSH_ERROR)
        return SyncState.Done(clock())
    }

    private suspend fun pushTag(row: OutboxEntity): Step {
        val tag = db.tagDao().byId(row.entityId) ?: return Step.Next
        val label = "Negozio «${tag.name}»"
        val sent = markProcessing(row) ?: return Step.Next
        val remote = try {
            val sameName = read.tags().filter { sameTagName(it.name, tag.name) }
            val sameGroup = sameName.firstOrNull { it.groupId == tag.groupId }
            when {
                sameGroup != null -> sameGroup
                sameName.isNotEmpty() -> {
                    fail(sent, label, "Esiste già un'etichetta «${tag.name}» in un altro gruppo")
                    return Step.Next
                }
                else -> write.addTag(tag.name, tag.groupId)
            }
        } catch (e: EzbException) {
            return outcome(sent, label, e)
        }
        linkTag(sent, tag, remote)
        return Step.Next
    }

    private suspend fun pushTransaction(row: OutboxEntity): Step {
        val tx = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        // "Annulla" ancora aperto: se partisse, annullarla non la toglierebbe dal server
        if (clock() - row.createdAt < holdSeconds()) return Step.Next
        for (tagId in tx.tagIds.split(",").filter { it.startsWith(LOCAL_TAG_PREFIX) }) {
            val tagRow = db.outboxDao().byEntity(tagId)
            if (tagRow?.status == OutboxStatus.FAILED) {
                val name = db.tagDao().byId(tagId)?.name.orEmpty()
                fail(row, "Spesa", "Negozio «$name» non accettato: ${tagRow.lastError.orEmpty()}")
            }
            // Negozio ancora in coda: la spesa aspetta, senza contare come errore
            return Step.Next
        }
        val sent = markProcessing(row) ?: return Step.Next
        val dto = try {
            write.addTransaction(tx.toCreateDto(sent.clientSessionId ?: sent.entityId))
        } catch (e: EzbException) {
            return outcome(sent, "Spesa", e)
        }
        link(sent, tx, dto)
        return Step.Next
    }

    /**
     * Segna la riga `processing` (e la spesa, se è una create_transaction) prima della chiamata.
     * Null se nel frattempo la riga è sparita o non è più da inviare.
     */
    private suspend fun markProcessing(row: OutboxEntity): OutboxEntity? = db.withTransaction {
        val current = db.outboxDao().byEntity(row.entityId)
        if (current == null || current.id != row.id ||
            current.status !in listOf(OutboxStatus.PENDING, OutboxStatus.PROCESSING)
        ) {
            return@withTransaction null
        }
        val updated = current.copy(status = OutboxStatus.PROCESSING, attempts = current.attempts + 1, updatedAt = clock())
        save(updated)
        updated
    }

    /** Il negozio ha un id sul server: lo sostituisce a quello locale ovunque e toglie la riga di coda. */
    private suspend fun linkTag(row: OutboxEntity, tag: TagEntity, remote: TagDto) = db.withTransaction {
        if (db.tagDao().byId(remote.id) == null) db.tagDao().insertLocal(remote.toEntity())
        db.tagDao().delete(tag.id)
        for (tx in db.transactionDao().withTag(tag.id)) {
            val ids = tx.tagIds.split(",").map { if (it == tag.id) remote.id else it }.distinct().sorted()
            db.transactionDao().save(tx.copy(tagIds = ids.joinToString(",")))
        }
        db.outboxDao().delete(row.id)
    }

    /**
     * La spesa è sul server: scrive remoteId, `synced` e l'impronta, e toglie la riga di coda.
     * Una copia `synced` con lo stesso remoteId, scaricata da un pull nel frattempo, viene tolta.
     */
    private suspend fun link(row: OutboxEntity, tx: TransactionEntity, dto: TransactionDto) = db.withTransaction {
        db.transactionDao().deleteSyncedByRemoteIds(listOf(dto.id))
        db.transactionDao().save(tx.copy(remoteId = dto.id, syncStatus = SyncStatus.SYNCED, baseHash = dto.baseHash()))
        db.outboxDao().delete(row.id)
    }

    /** Applica l'esito di una chiamata fallita (tabella degli esiti in §6.3). */
    private suspend fun outcome(row: OutboxEntity, label: String, e: EzbException): Step = when {
        e is EzbException.Network -> {
            save(ambiguous(row).copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.Offline)
        }
        e is EzbException.Unauthorized -> {
            save(row.copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.TokenInvalid(e.errorCode?.let { "codice $it: ${e.errorMessage.orEmpty()}" } ?: ""))
        }
        e is EzbException.Api && e.httpStatus == 429 -> {
            // Il server non l'ha elaborata: nessuna ambiguità
            save(row.copy(status = OutboxStatus.PENDING))
            Step.Stop(SyncState.Error(e.message.orEmpty()))
        }
        e is EzbException.UnexpectedResponse || (e is EzbException.Api && e.httpStatus >= 500) -> {
            val failures = row.transientFailures + 1
            val status = if (failures >= MAX_TRANSIENT) OutboxStatus.NEEDS_REVIEW else OutboxStatus.PENDING
            val message = e.message.orEmpty()
            save(ambiguous(row).copy(status = status, transientFailures = failures, lastError = message))
            recordError(label, message)
            Step.Stop(SyncState.Error(message))
        }
        e is EzbException.Api -> {
            fail(row, label, "${e.errorMessage} (codice ${e.errorCode})")
            Step.Next
        }
        else -> Step.Stop(SyncState.Error(e.message.orEmpty()))
    }

    /** Esito sconosciuto: da quando, se non lo era già. */
    private fun ambiguous(row: OutboxEntity) = row.copy(ambiguousSince = row.ambiguousSince ?: clock())

    /** Rifiuto: riga (e spesa) `failed` con il motivo, che diventa anche l'ultimo errore dell'invio. */
    private suspend fun fail(row: OutboxEntity, label: String, reason: String) {
        save(row.copy(status = OutboxStatus.FAILED, lastError = reason))
        recordError(label, reason)
    }

    private suspend fun recordError(label: String, message: String) {
        errors = true
        db.metadataDao().put(MetaKeys.LAST_PUSH_ERROR, "$label: $message")
    }

    /**
     * Scrive la riga di coda e allinea lo stato della spesa, in una transazione.
     * Gli stati della coda e quelli della spesa usano gli stessi nomi.
     */
    private suspend fun save(row: OutboxEntity) = db.withTransaction {
        db.outboxDao().update(row.copy(updatedAt = clock()))
        if (row.op == OutboxOp.CREATE_TRANSACTION) {
            val tx = db.transactionDao().byLocalId(row.entityId)
            if (tx != null) db.transactionDao().save(tx.copy(syncStatus = row.status))
        }
    }

    companion object {
        const val AMBIGUITY_WINDOW = 240L
        const val SEARCH_MARGIN = 60L
        const val MAX_TRANSIENT = 3
    }
}
