package it.finanze.app.sync

import androidx.room.withTransaction
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.data.remote.flatten
import it.finanze.app.data.remote.toEntity
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.TemplateType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import kotlin.coroutines.cancellation.CancellationException

/**
 * Scarica dal server e aggiorna la copia locale (design §8, regola 3).
 * Prima scarica tutto in memoria, poi scrive in un'unica transazione: se qualcosa fallisce
 * a metà, il database resta quello dell'ultimo pull completo.
 *
 * @param clock ora corrente in secondi Unix.
 */
class PullSync(
    private val db: FinanzeDatabase,
    private val remote: RemoteSource,
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    val state: StateFlow<SyncState> = _state.asStateFlow()

    suspend fun pull(): SyncState {
        _state.value = SyncState.Running
        val result = try {
            doPull()
        } catch (e: EzbException.Network) {
            SyncState.Offline
        } catch (e: EzbException.Unauthorized) {
            SyncState.TokenInvalid(e.errorCode?.let { "codice $it: ${e.errorMessage.orEmpty()}" } ?: "")
        } catch (e: EzbException) {
            SyncState.Error(e.message.orEmpty())
        } catch (e: IllegalArgumentException) {
            // Dato del server non interpretabile (es. saldo non numerico)
            SyncState.Error(e.message.orEmpty())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Rete di sicurezza: es. database chiuso dal blocco durante il download
            SyncState.Error("Sincronizzazione interrotta (${e.javaClass.simpleName})")
        }
        _state.value = result
        return result
    }

    private suspend fun doPull(): SyncState {
        val version = remote.version()
        if (!version.startsWith("2.2.")) return SyncState.Error("Versione server non supportata: $version")

        val now = clock()
        val lastFull = db.metadataDao().get(KEY_LAST_FULL)?.toLongOrNull()
        val full = lastFull == null || now - lastFull > FULL_EVERY_SECONDS
        val start = if (full) 0L else now - WINDOW_SECONDS
        val end = now + DAY_SECONDS

        // 1. Tutto in memoria
        val accounts = remote.accounts().flatMap { it.flatten() }
        val categories = remote.categories().map { it.toEntity() }
        val tags = remote.tags().map { it.toEntity() }
        val groups = remote.tagGroups().map { it.toEntity() }
        val templates = (remote.templates(TemplateType.NORMAL) + remote.templates(TemplateType.SCHEDULE)).map { it.toEntity() }
        // Il profilo serve solo a riconoscere l'account della sessione: un suo errore non cambia l'esito
        val profile = try {
            remote.profile()
        } catch (e: EzbException) {
            null
        }
        val dtos = remote.transactionsBetween(start, end)
        val downloaded = dtos.map { it.id }.toSet()
        // Modifiche locali e conflitti che il server non ha dato: forse sparite, forse solo con un'ora
        // fuori dalla finestra (la finestra si confronta con l'ora del telefono). Si rileggono una per una.
        val missing = db.transactionDao().changedBetween(start, end).filterNot { it.remoteId in downloaded }
        val reread = missing.map { it to remote.transaction(requireNotNull(it.remoteId)) }
        // Una cancellazione ancora sul server la porta l'invio; le altre seguono le regole del download
        val found = reread.mapNotNull { (tx, dto) -> dto?.takeIf { tx.localChange != LocalChange.DELETE } }
        val transactions = (dtos + found).map { it.toEntity(newId(), now) }

        // 2. Una sola transazione
        db.withTransaction {
            db.accountDao().replaceAll(keepLocalEdits(accounts))
            db.categoryDao().replaceAll(categories)
            db.tagDao().replaceAll(tags, groups)
            db.templateDao().replaceAll(templates)
            db.transactionDao().upsertFromServer(transactions, db.transactionDao().unsentWithoutRemote())
            val gone = db.transactionDao().syncedRemoteIdsBetween(start, end).filterNot { it in downloaded }
            gone.chunked(500).forEach { db.transactionDao().deleteSyncedByRemoteIds(it) }
            removedOnServer(reread.filter { it.second == null }.map { it.first })
            profile?.let {
                db.metadataDao().put(MetaKeys.PROFILE_USERNAME, it.username)
                db.metadataDao().put(MetaKeys.PROFILE_NICKNAME, it.nickname)
            }
            db.metadataDao().put(KEY_LAST_PULL, now.toString())
            if (full) db.metadataDao().put(KEY_LAST_FULL, now.toString())
        }
        return SyncState.Done(now)
    }

    /**
     * Le persone con una modifica in coda (`update_account`) tengono nome, icona e colore del telefono finché la
     * modifica non arriva: altrimenti l'invio successivo rimanderebbe al server i suoi valori vecchi. Le persone con
     * l'eliminazione in coda (`delete_account`) restano nascoste. Una modifica o un'eliminazione fallita non parte più
     * da sola: vincono i valori del server.
     */
    private suspend fun keepLocalEdits(accounts: List<AccountEntity>): List<AccountEntity> = accounts.map { a ->
        val edited = if (isActive(a.id, OutboxOp.UPDATE_ACCOUNT)) {
            db.accountDao().byId(a.id)?.let { local ->
                a.copy(name = local.name, icon = local.icon, iconType = local.iconType, color = local.color)
            } ?: a
        } else {
            a
        }
        if (isActive(a.id, OutboxOp.DELETE_ACCOUNT)) edited.copy(hidden = true) else edited
    }

    /** Vero se il conto [id] ha una riga [op] da inviare o in invio. */
    private suspend fun isActive(id: String, op: String): Boolean {
        val status = db.outboxDao().byEntityOp(id, op)?.status
        return status == OutboxStatus.PENDING || status == OutboxStatus.PROCESSING
    }

    /**
     * Transazioni con una modifica locale o in conflitto che il server dice inesistenti: una cancellata anche qui
     * si toglie con la sua coda (la cancellazione è fatta); le altre diventano conflitto "cancellata sul server".
     */
    private suspend fun removedOnServer(gone: List<TransactionEntity>) {
        for (tx in gone) {
            if (tx.localChange == LocalChange.DELETE) {
                db.transactionDao().deleteByLocalId(tx.localId)
                db.transactionDao().deleteOutboxOf(tx.localId)
            } else {
                db.transactionDao().markConflict(tx, serverSnapshot = null)
            }
        }
    }

    companion object {
        const val KEY_LAST_PULL = "last_pull"
        const val KEY_LAST_FULL = "last_full_pull"
        private const val DAY_SECONDS = 86_400L
        private const val WINDOW_SECONDS = 60 * DAY_SECONDS
        private const val FULL_EVERY_SECONDS = DAY_SECONDS
    }
}
