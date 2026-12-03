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
import java.io.IOException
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

    /** Stato di un solo giro di [push]. */
    private class Round {
        /** Errori scritti in questo giro: se ce ne sono, l'ultimo errore dell'invio resta. */
        var errors = false
    }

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
        resumeInterrupted()
        val round = Round()
        for (row in db.outboxDao().active()) {
            val step = when (row.op) {
                OutboxOp.CREATE_TAG -> pushTag(row, round)
                OutboxOp.CREATE_TRANSACTION -> pushTransaction(row, round)
                else -> Step.Next
            }
            if (step is Step.Stop) return step.state
        }
        if (!round.errors && db.outboxDao().countActive() == 0) db.metadataDao().delete(MetaKeys.LAST_PUSH_ERROR)
        return SyncState.Done(clock())
    }

    /**
     * Le righe rimaste `processing` (app chiusa o bloccata a metà invio) tornano `pending` con esito
     * sconosciuto, da quando sono partite.
     */
    private suspend fun resumeInterrupted() {
        for (row in db.outboxDao().active().filter { it.status == OutboxStatus.PROCESSING }) {
            save(row.copy(status = OutboxStatus.PENDING, ambiguousSince = row.ambiguousSince ?: row.updatedAt))
        }
    }

    private suspend fun pushTag(row: OutboxEntity, round: Round): Step {
        val tag = db.tagDao().byId(row.entityId) ?: return Step.Next
        val label = "Negozio «${tag.name}»"
        val sent = markProcessing(row) ?: return Step.Next
        val remote = try {
            val sameName = read.tags().filter { sameTagName(it.name, tag.name) }
            val sameGroup = sameName.firstOrNull { it.groupId == tag.groupId }
            when {
                sameGroup != null -> sameGroup
                sameName.isNotEmpty() -> {
                    fail(sent, label, "Esiste già un'etichetta «${tag.name}» in un altro gruppo", round)
                    return Step.Next
                }
                else -> write.addTag(tag.name, tag.groupId)
            }
        } catch (e: EzbException) {
            return outcome(sent, label, e, round)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        try {
            linkTag(sent, tag, remote)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    private suspend fun pushTransaction(row: OutboxEntity, round: Round): Step {
        // Riga chiusa più indietro in questo giro (es. negozio rifiutato) o tolta nel frattempo
        val current = db.outboxDao().byEntity(row.entityId)
        if (current?.id != row.id || current.status !in ACTIVE) return Step.Next
        val tx = db.transactionDao().byLocalId(row.entityId) ?: return Step.Next
        // "Annulla" ancora aperto: se partisse, annullarla non la toglierebbe dal server
        // createdAt è troncato al secondo: si aspetta un secondo in più, mai meno della conferma
        val hold = holdSeconds()
        if (hold > 0 && clock() - row.createdAt < hold + 1) return Step.Next
        for (tagId in tx.tagIds.split(",").filter { it.startsWith(LOCAL_TAG_PREFIX) }) {
            val tagRow = db.outboxDao().byEntity(tagId)
            if (tagRow?.status == OutboxStatus.FAILED) {
                val name = db.tagDao().byId(tagId)?.name.orEmpty()
                fail(current, "Spesa", placeRejected(name, tagRow.lastError.orEmpty()), round)
            }
            // Negozio ancora in coda: la spesa aspetta, senza contare come errore
            return Step.Next
        }
        val sent = markProcessing(row) ?: return Step.Next
        // Esito sconosciuto da troppo: l'anti-duplicato del server potrebbe averla dimenticata
        var searching = pastWindow(sent)
        val dto = try {
            val found = if (searching) candidates(tx) else emptyList()
            searching = false
            when (found.size) {
                0 -> write.addTransaction(tx.toCreateDto(sent.clientSessionId ?: sent.entityId))
                1 -> found.single()
                else -> null
            }
        } catch (e: EzbException) {
            return outcome(sent, "Spesa", e, round, searching)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = e is IOException)
        }
        if (dto == null) {
            save(sent.copy(status = OutboxStatus.NEEDS_REVIEW, lastError = MAYBE_SENT))
            recordError("Spesa", MAYBE_SENT, round)
            return Step.Next
        }
        try {
            link(sent, tx, dto)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return interrupted(sent, e, mayHaveArrived = true)
        }
        return Step.Next
    }

    /** Vero se l'esito è sconosciuto da più di [AMBIGUITY_WINDOW] secondi. */
    private fun pastWindow(row: OutboxEntity): Boolean =
        row.ambiguousSince?.let { clock() - it > AMBIGUITY_WINDOW } == true

    /**
     * Spese del server, vicine per orario, che potrebbero essere questa già arrivata.
     * Una spesa il cui remoteId è già in una riga locale appartiene a un'altra spesa, anche se identica
     * e creata dopo l'esito sconosciuto: il pull collega da sé le copie delle spese con esito sconosciuto
     * (TransactionDao.unsentWithoutRemote), quindi una copia di questa non resta mai come riga a parte.
     */
    private suspend fun candidates(tx: TransactionEntity): List<TransactionDto> =
        read.transactionsBetween(tx.time - SEARCH_MARGIN, tx.time + SEARCH_MARGIN).filter { dto ->
            tx.matches(dto) && db.transactionDao().byRemoteId(dto.id) == null
        }

    /**
     * Segna la riga `processing` (e la spesa, se è una create_transaction) prima della chiamata.
     * Null se nel frattempo la riga è sparita o non è più da inviare.
     */
    private suspend fun markProcessing(row: OutboxEntity): OutboxEntity? = db.withTransaction {
        val current = db.outboxDao().byEntity(row.entityId)
        if (current == null || current.id != row.id ||
            current.status !in ACTIVE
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
     * Una copia `synced` con lo stesso remoteId viene tolta. Difensivo: dopo una ricerca non succede
     * (le candidate non hanno righe locali) e il pull collega le spese con esito sconosciuto; resta per un
     * download fuori dal giro di sync (es. la prova del token) mentre la spesa è `processing`, che il pull non collega.
     */
    private suspend fun link(row: OutboxEntity, tx: TransactionEntity, dto: TransactionDto) = db.withTransaction {
        db.transactionDao().deleteSyncedByRemoteIds(listOf(dto.id))
        db.transactionDao().save(tx.copy(remoteId = dto.id, syncStatus = SyncStatus.SYNCED, baseHash = dto.baseHash()))
        db.outboxDao().delete(row.id)
    }

    /**
     * Applica l'esito di una chiamata fallita (tabella degli esiti in §6.3).
     * Con [searching] è fallita la ricerca di una spesa con esito sconosciuto: un rifiuto non dice
     * nulla sull'invio di prima, quindi conta come un errore temporaneo e mai come `failed`.
     */
    private suspend fun outcome(
        row: OutboxEntity,
        label: String,
        e: EzbException,
        round: Round,
        searching: Boolean = false,
    ): Step = when {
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
        e is EzbException.UnexpectedResponse || (e is EzbException.Api && (e.httpStatus >= 500 || searching)) -> {
            val failures = row.transientFailures + 1
            val message = e.message.orEmpty()
            val counted = ambiguous(row).copy(transientFailures = failures)
            when {
                failures < MAX_TRANSIENT -> {
                    save(counted.copy(status = OutboxStatus.PENDING, lastError = message))
                    recordError(label, message, round)
                }
                // Un negozio non va mai "da controllare": diventa un errore, che Riprova sulla spesa rimette in coda
                row.op == OutboxOp.CREATE_TAG -> fail(counted, label, message, round)
                else -> {
                    save(counted.copy(status = OutboxStatus.NEEDS_REVIEW, lastError = message))
                    recordError(label, message, round)
                }
            }
            Step.Stop(SyncState.Error(message))
        }
        e is EzbException.Api -> {
            fail(row, label, "${e.errorMessage} (codice ${e.errorCode})", round)
            Step.Next
        }
        else -> interrupted(row, e, mayHaveArrived = true)
    }

    /**
     * Errore fuori dalla tabella degli esiti: la riga torna `pending`, così si può ancora eliminare.
     * Con [mayHaveArrived] la richiesta potrebbe essere arrivata al server, e l'esito diventa sconosciuto.
     */
    private suspend fun interrupted(row: OutboxEntity, e: Exception, mayHaveArrived: Boolean): Step {
        save((if (mayHaveArrived) ambiguous(row) else row).copy(status = OutboxStatus.PENDING))
        return Step.Stop(SyncState.Error("Invio interrotto (${e.javaClass.simpleName})"))
    }

    /** Esito sconosciuto: da quando la riga è partita (`processing`), se non lo era già. */
    private fun ambiguous(row: OutboxEntity) = row.copy(ambiguousSince = row.ambiguousSince ?: row.updatedAt)

    /**
     * Rifiuto: riga (e spesa) `failed` con il motivo, che diventa anche l'ultimo errore dell'invio.
     * Per un negozio falliscono subito anche le spese in coda che lo usano.
     */
    private suspend fun fail(row: OutboxEntity, label: String, reason: String, round: Round) {
        save(row.copy(status = OutboxStatus.FAILED, lastError = reason))
        recordError(label, reason, round)
        if (row.op != OutboxOp.CREATE_TAG) return
        val name = db.tagDao().byId(row.entityId)?.name.orEmpty()
        for (tx in db.transactionDao().withTag(row.entityId)) {
            val out = db.outboxDao().byEntity(tx.localId) ?: continue
            if (out.status in ACTIVE) fail(out, "Spesa", placeRejected(name, reason), round)
        }
    }

    private fun placeRejected(name: String, reason: String) = "Negozio «$name» non accettato: $reason"

    private suspend fun recordError(label: String, message: String, round: Round) {
        round.errors = true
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
        private const val MAYBE_SENT = "Potrebbe essere già sul server"
        private val ACTIVE = listOf(OutboxStatus.PENDING, OutboxStatus.PROCESSING)
    }
}
