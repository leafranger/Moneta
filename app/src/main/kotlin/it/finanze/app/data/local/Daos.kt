package it.finanze.app.data.local

import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import it.finanze.app.data.remote.contentHash
import it.finanze.app.data.remote.picturesList
import it.finanze.ezb.SignedUrls
import it.finanze.app.data.remote.toServerDto
import it.finanze.app.data.remote.toSnapshot
import it.finanze.app.sync.matches
import kotlinx.coroutines.flow.Flow

// I dati di riferimento (conti, categorie, tag, template) arrivano sempre interi dal server:
// si sostituiscono in blocco dentro una transazione.

@Dao
abstract class AccountDao {
    /** Le persone create sul telefono (pending) restano finché il server non le conferma. */
    @Query("DELETE FROM accounts WHERE pending = 0") protected abstract suspend fun deleteSynced()
    @Insert protected abstract suspend fun insertAll(items: List<AccountEntity>)

    @Transaction
    open suspend fun replaceAll(items: List<AccountEntity>) {
        deleteSynced()
        insertAll(items)
    }

    @Query("SELECT * FROM accounts ORDER BY category, displayOrder")
    abstract fun observeAll(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts ORDER BY category, displayOrder")
    abstract suspend fun all(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    abstract suspend fun byId(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE category = :category ORDER BY displayOrder, id")
    abstract suspend fun inCategory(category: Int): List<AccountEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLocal(a: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id")
    abstract suspend fun delete(id: String)

    /** Nome, icona e colore di una persona cambiati sul telefono. */
    @Update abstract suspend fun update(a: AccountEntity)

    /** Aggiunge [delta] centesimi al saldo salvato: l'effetto di un movimento appena confermato dal server. */
    @Query("UPDATE accounts SET balanceCents = balanceCents + :delta WHERE id = :id")
    abstract suspend fun addToBalance(id: String, delta: Long)
}

@Dao
abstract class CategoryDao {
    @Query("DELETE FROM categories") protected abstract suspend fun deleteAll()
    @Insert protected abstract suspend fun insertAll(items: List<CategoryEntity>)

    @Transaction
    open suspend fun replaceAll(items: List<CategoryEntity>) {
        deleteAll()
        insertAll(items)
    }

    @Query("SELECT * FROM categories ORDER BY type, displayOrder")
    abstract fun observeAll(): Flow<List<CategoryEntity>>

    /** La prima sottocategoria visibile di un tipo del server (1 entrata, 2 uscita, 3 trasferimento); null se non c'è. */
    @Query("SELECT * FROM categories WHERE type = :type AND hidden = 0 AND parentId != '0' ORDER BY displayOrder, id LIMIT 1")
    abstract suspend fun firstSubcategory(type: Int): CategoryEntity?
}

@Dao
abstract class CachedImageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(e: CachedImageEntity)

    @Query("DELETE FROM cached_images WHERE path = :path")
    abstract suspend fun delete(path: String)

    @Query("SELECT * FROM cached_images WHERE kind = :kind")
    abstract suspend fun all(kind: String): List<CachedImageEntity>

    @Query("SELECT path FROM cached_images")
    abstract fun observePaths(): Flow<List<String>>

    @Query("SELECT COALESCE(SUM(bytes), 0) FROM cached_images WHERE kind = :kind")
    abstract suspend fun totalBytes(kind: String): Long

    @Query("DELETE FROM cached_images WHERE kind = :kind")
    abstract suspend fun deleteKind(kind: String)
}

@Dao
abstract class TagDao {
    /** I negozi creati sul telefono (pending) restano finché il server non li conferma. */
    @Query("DELETE FROM tags WHERE pending = 0") protected abstract suspend fun deleteTags()
    @Query("DELETE FROM tag_groups") protected abstract suspend fun deleteGroups()
    @Insert protected abstract suspend fun insertTags(items: List<TagEntity>)
    @Insert protected abstract suspend fun insertGroups(items: List<TagGroupEntity>)

    @Transaction
    open suspend fun replaceAll(tags: List<TagEntity>, groups: List<TagGroupEntity>) {
        deleteTags()
        deleteGroups()
        insertGroups(groups)
        insertTags(tags)
    }

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLocal(t: TagEntity)

    @Query("SELECT * FROM tags WHERE id = :id")
    abstract suspend fun byId(id: String): TagEntity?

    @Query("DELETE FROM tags WHERE id = :id")
    abstract suspend fun delete(id: String)

    @Query("SELECT * FROM tags ORDER BY displayOrder")
    abstract fun observeAll(): Flow<List<TagEntity>>

    @Query("SELECT * FROM tag_groups ORDER BY displayOrder")
    abstract fun observeGroups(): Flow<List<TagGroupEntity>>

    @Query("SELECT * FROM tag_groups ORDER BY displayOrder")
    abstract suspend fun groups(): List<TagGroupEntity>

    @Query("SELECT * FROM tags WHERE groupId = :groupId ORDER BY displayOrder")
    abstract suspend fun inGroup(groupId: String): List<TagEntity>
}

@Dao
abstract class DraftDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract suspend fun upsert(d: DraftEntity)

    @Query("SELECT * FROM drafts WHERE id = :id")
    abstract suspend fun byId(id: String): DraftEntity?

    @Query("DELETE FROM drafts WHERE id = :id")
    abstract suspend fun delete(id: String)

    /** Tutte le bozze, dalla toccata per prima all'ultima. */
    @Query("SELECT * FROM drafts ORDER BY updatedAt, rowid")
    abstract fun observeAll(): Flow<List<DraftEntity>>

    @Query("SELECT * FROM drafts ORDER BY updatedAt, rowid")
    abstract suspend fun all(): List<DraftEntity>
}

/** Righe e foto degli scontrini confermati. */
@Dao
abstract class ReceiptDao {
    @Insert abstract suspend fun insertLines(lines: List<ReceiptLineEntity>)

    @Query("SELECT * FROM receipt_lines WHERE groupId = :groupId ORDER BY idx")
    abstract suspend fun lines(groupId: String): List<ReceiptLineEntity>

    @Insert abstract suspend fun insertPicture(p: PendingPictureEntity)

    @Update abstract suspend fun updatePicture(p: PendingPictureEntity)

    @Query("SELECT * FROM pending_pictures WHERE groupId = :groupId")
    abstract suspend fun picture(groupId: String): PendingPictureEntity?

    @Query("DELETE FROM receipt_lines WHERE groupId = :groupId")
    abstract suspend fun deleteLines(groupId: String)

    @Query("DELETE FROM pending_pictures WHERE groupId = :groupId")
    abstract suspend fun deletePicture(groupId: String)
}

@Dao
abstract class TemplateDao {
    @Query("DELETE FROM templates") protected abstract suspend fun deleteAll()
    @Insert protected abstract suspend fun insertAll(items: List<TemplateEntity>)

    @Transaction
    open suspend fun replaceAll(items: List<TemplateEntity>) {
        deleteAll()
        insertAll(items)
    }

    @Query("SELECT * FROM templates ORDER BY templateType, displayOrder")
    abstract fun observeAll(): Flow<List<TemplateEntity>>
}

@Dao
abstract class TransactionDao {

    @Query("SELECT * FROM transactions ORDER BY time DESC LIMIT :limit")
    abstract fun observeRecent(limit: Int): Flow<List<TransactionEntity>>

    /**
     * Le transazioni di Movimenti: come [observeRecent], senza quelle eliminate sul telefono in attesa
     * del server. Un'eliminazione rifiutata (coda `failed`) torna visibile, per Riprova o Annulla; una in
     * conflitto (coda `conflict`, modificata sul server) anche, per risolverlo.
     */
    @Query(
        "SELECT * FROM transactions t WHERE t.localChange IS NULL OR t.localChange != 'delete' " +
            "OR EXISTS (SELECT 1 FROM outbox o WHERE o.entityId = t.localId AND o.status IN ('failed', 'conflict')) " +
            "ORDER BY t.time DESC LIMIT :limit",
    )
    abstract fun observeVisible(limit: Int): Flow<List<TransactionEntity>>

    /** Come [observeVisible], solo le transazioni che usano il conto come origine o destinazione, tutte: lo storico di una persona. */
    @Query(
        "SELECT * FROM transactions t WHERE (t.sourceAccountId = :accountId OR t.destinationAccountId = :accountId) " +
            "AND (t.localChange IS NULL OR t.localChange != 'delete' " +
            "OR EXISTS (SELECT 1 FROM outbox o WHERE o.entityId = t.localId AND o.status IN ('failed', 'conflict'))) " +
            "ORDER BY t.time DESC",
    )
    abstract fun observeVisibleWithAccount(accountId: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE time BETWEEN :from AND :to ORDER BY time DESC")
    abstract fun observeBetween(from: Long, to: Long): Flow<List<TransactionEntity>>

    /** Somma delle uscite (tipo 3) nell'intervallo, in centesimi; le eliminate sul telefono non contano. */
    @Query(
        "SELECT COALESCE(SUM(sourceAmount), 0) FROM transactions WHERE type = 3 AND time BETWEEN :from AND :to " +
            "AND (localChange IS NULL OR localChange != 'delete')",
    )
    abstract fun observeExpenseSum(from: Long, to: Long): Flow<Long>

    @Query("SELECT COUNT(*) FROM transactions WHERE syncStatus IN ('pending', 'processing')")
    abstract fun observePendingCount(): Flow<Int>

    /** Transazioni in uno degli stati indicati (es. errori o conflitti, per gli avvisi). */
    @Query("SELECT COUNT(*) FROM transactions WHERE syncStatus IN (:statuses)")
    abstract fun observeCountIn(statuses: List<String>): Flow<Int>

    /** Cancella una transazione creata sul telefono e non ancora inviata; restituisce le righe tolte. */
    @Query("DELETE FROM transactions WHERE localId = :localId AND syncStatus = 'pending' AND remoteId IS NULL")
    abstract suspend fun deletePending(localId: String): Int

    /**
     * Le transazioni non ancora confermate dal server che contano nel saldo mostrato: in coda o in invio.
     * Quelle ferme (errore, da controllare, conflitto) non contano finché non sono risolte.
     */
    @Query("SELECT * FROM transactions WHERE syncStatus IN ('pending', 'processing')")
    abstract fun observeUnconfirmed(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE syncStatus IN ('pending', 'processing')")
    abstract suspend fun unconfirmed(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE time >= :from ORDER BY time DESC")
    abstract suspend fun since(from: Long): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions")
    abstract suspend fun count(): Int

    @Query("SELECT * FROM transactions WHERE remoteId IS NOT NULL AND pictures != '[]' AND (:fromTime IS NULL OR time >= :fromTime) ORDER BY time DESC")
    protected abstract suspend fun withPicturesSince(fromTime: Long?): List<TransactionEntity>

    /**
     * Le foto delle transazioni già sul server con data da [fromTime] in poi (null = sempre), come percorsi
     * senza token. Le foto con un indirizzo che non si riconosce si saltano.
     */
    open suspend fun picturesInWindow(fromTime: Long?): List<PictureRef> =
        withPicturesSince(fromTime).flatMap { tx ->
            tx.picturesList().mapNotNull { p ->
                SignedUrls.path(p.originalUrl)?.let { PictureRef(it, requireNotNull(tx.remoteId), tx.time) }
            }
        }

    @Query("SELECT remoteId FROM transactions WHERE syncStatus = 'synced' AND remoteId IS NOT NULL AND time BETWEEN :from AND :to")
    abstract suspend fun syncedRemoteIdsBetween(from: Long, to: Long): List<String>

    @Query("DELETE FROM transactions WHERE syncStatus = 'synced' AND remoteId IN (:ids)")
    abstract suspend fun deleteSyncedByRemoteIds(ids: List<String>)

    /** Transazioni già sul server con una modifica locale o in conflitto, nell'intervallo (per le sparite dal server). */
    @Query(
        "SELECT * FROM transactions WHERE remoteId IS NOT NULL AND (localChange IS NOT NULL OR syncStatus = 'conflict') " +
            "AND time BETWEEN :from AND :to",
    )
    abstract suspend fun changedBetween(from: Long, to: Long): List<TransactionEntity>

    /** Inserisce una transazione creata sul telefono (o una riga già pronta, nei test). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLocal(item: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE remoteId = :remoteId")
    abstract suspend fun byRemoteId(remoteId: String): TransactionEntity?

    @Update abstract suspend fun save(item: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE localId = :localId")
    abstract suspend fun byLocalId(localId: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE localId = :localId")
    abstract fun observeByLocalId(localId: String): Flow<TransactionEntity?>

    @Query("DELETE FROM transactions WHERE localId = :localId")
    abstract suspend fun deleteByLocalId(localId: String)

    /** Le transazioni di uno scontrino. */
    @Query("SELECT * FROM transactions WHERE groupId = :groupId ORDER BY localId")
    abstract suspend fun inGroup(groupId: String): List<TransactionEntity>

    /** Transazioni che usano il conto, come origine o come destinazione. */
    @Query("SELECT * FROM transactions WHERE sourceAccountId = :accountId OR destinationAccountId = :accountId")
    abstract suspend fun withAccount(accountId: String): List<TransactionEntity>

    /** Transazioni che hanno il tag nell'elenco CSV (voce intera, non parte di un altro id). */
    @Query("SELECT * FROM transactions WHERE instr(',' || tagIds || ',', ',' || :tagId || ',') > 0")
    abstract suspend fun withTag(tagId: String): List<TransactionEntity>

    /**
     * Transazioni create sul telefono, senza remoteId, che possono essere già sul server: `pending` o
     * `processing` con l'invio già partito almeno una volta, oppure con esito sconosciuto in qualunque
     * stato (anche `failed` o `needs_review`, in attesa di Riprova). Una spesa mai inviata no.
     * Ogni download passa dallo stesso Mutex dell'invio (AppContainer.syncGate): una riga `processing`
     * vista da un pull è quindi un invio interrotto (blocco, app chiusa), mai uno in corso.
     * Così una copia scaricata di una spesa con esito sconosciuto non resta mai come riga a parte, e
     * l'invio può escludere dalla ricerca ogni remoteId già presente in locale (PushSync.candidates).
     */
    @Query(
        "SELECT t.* FROM transactions t JOIN outbox o ON o.entityId = t.localId " +
            "WHERE t.remoteId IS NULL AND o.op = 'create_transaction' AND (o.ambiguousSince IS NOT NULL " +
            "OR (t.syncStatus IN ('pending', 'processing') AND o.attempts > 0))",
    )
    abstract suspend fun unsentWithoutRemote(): List<TransactionEntity>

    @Query("DELETE FROM outbox WHERE entityId = :localId")
    abstract suspend fun deleteOutboxOf(localId: String)

    @Query("UPDATE outbox SET status = 'conflict' WHERE entityId = :localId")
    protected abstract suspend fun markOutboxConflict(localId: String)

    /**
     * Conflitto con il server: la transazione tiene la versione del telefono e la copia del server
     * ([serverSnapshot]; null se il server l'ha cancellata), la sua riga di coda resta ferma (`conflict`).
     */
    @Transaction
    open suspend fun markConflict(tx: TransactionEntity, serverSnapshot: String?) {
        save(tx.copy(syncStatus = SyncStatus.CONFLICT, serverSnapshot = serverSnapshot, serverDeleted = serverSnapshot == null))
        markOutboxConflict(tx.localId)
    }

    /**
     * Applica le transazioni scaricate dal server (design §6.4), confrontandone l'impronta con `baseHash`:
     * - nuove → inserite;
     * - `synced` → prendono il server (mantenendo localId, localUpdatedAt e groupId) se `baseHash` è nullo o diverso;
     *   con la stessa impronta si aggiornano solo `editable` e i dati delle foto;
     * - con una modifica locale → restano quelle del telefono, con la copia del server (`serverSnapshot`) aggiornata,
     *   se il server è quello di partenza (`baseHash`, o null: lo controlla l'invio) o ha già la versione del
     *   telefono; altrimenti conflitto, anche con la coda `failed`;
     * - in conflitto → si aggiorna solo la copia del server;
     * - le altre (create in coda o ferme) → lasciate stare.
     *
     * Una spesa del server con id sconosciuto che coincide con una di [unsent] (spese locali mai
     * confermate dal server, di solito per un invio senza risposta) non si inserisce: quella riga
     * locale prende i dati del server e la sua impronta, resta `synced` con lo stesso localId e localUpdatedAt,
     * ed esce dalla coda. Le coppie si fanno in ordine di `time` e poi di `localUpdatedAt`; ogni riga
     * locale si usa una volta.
     */
    @Transaction
    open suspend fun upsertFromServer(items: List<TransactionEntity>, unsent: List<TransactionEntity> = emptyList()) {
        val free = unsent.sortedWith(compareBy({ it.time }, { it.localUpdatedAt })).toMutableList()
        for (item in items.sortedBy { it.time }) {
            val existing = byRemoteId(requireNotNull(item.remoteId) { "Transazione dal server senza remoteId" })
            val serverHash = item.contentHash()
            when {
                existing == null -> {
                    val local = free.firstOrNull { it.matches(item) }
                    if (local == null) {
                        insertLocal(item)
                    } else {
                        free.remove(local)
                        save(item.copy(localId = local.localId, localUpdatedAt = local.localUpdatedAt, baseHash = serverHash, groupId = local.groupId))
                        deleteOutboxOf(local.localId)
                    }
                }
                existing.syncStatus == SyncStatus.CONFLICT ->
                    save(existing.copy(serverSnapshot = item.toServerDto().toSnapshot(), serverDeleted = false))
                existing.localChange != null -> {
                    val unchanged = existing.baseHash == null || serverHash == existing.baseHash
                    val arrived = serverHash == existing.contentHash()
                    val snapshot = item.toServerDto().toSnapshot()
                    // Altrimenti la copia del server segue il download, come il saldo dei conti: il saldo mostrato
                    // non conta due volte una modifica già arrivata sul server (spec 3b.2 §6.1)
                    if (!unchanged && !arrived) markConflict(existing, snapshot) else save(existing.copy(serverSnapshot = snapshot))
                }
                existing.syncStatus == SyncStatus.SYNCED -> when {
                    existing.baseHash != serverHash ->
                        save(item.copy(localId = existing.localId, localUpdatedAt = existing.localUpdatedAt, baseHash = serverHash, groupId = existing.groupId))
                    // Stessa impronta: `editable` e i dati delle foto (es. l'indirizzo) possono essere cambiati lo stesso
                    existing.editable != item.editable || existing.pictures != item.pictures ->
                        save(existing.copy(editable = item.editable, pictures = item.pictures))
                    else -> Unit
                }
                else -> Unit
            }
        }
    }
}

/** Una foto da tenere sul telefono: percorso relativo senza token e transazione a cui appartiene. */
data class PictureRef(val path: String, val transactionRemoteId: String, val transactionTime: Long)

/** Una transazione ferma in coda: [tx], lo stato della sua riga di coda ([OutboxStatus]) e il motivo, se c'è. */
data class StoppedRow(
    @Embedded val tx: TransactionEntity,
    val outStatus: String,
    val outError: String?,
)

@Dao
abstract class OutboxDao {
    @Insert abstract suspend fun insert(e: OutboxEntity): Long

    @Update abstract suspend fun update(e: OutboxEntity)

    @Query("DELETE FROM outbox WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT * FROM outbox WHERE entityId = :entityId ORDER BY id LIMIT 1")
    abstract suspend fun byEntity(entityId: String): OutboxEntity?

    @Query("SELECT * FROM outbox WHERE id = :id")
    abstract suspend fun byId(id: Long): OutboxEntity?

    /** La prima riga di [op] per [entityId]: una persona può avere insieme la sua creazione (o modifica) e la sua icona. */
    @Query("SELECT * FROM outbox WHERE entityId = :entityId AND op = :op ORDER BY id LIMIT 1")
    abstract suspend fun byEntityOp(entityId: String, op: String): OutboxEntity?

    /** Righe ancora da inviare o in invio, nell'ordine di inserimento. */
    @Query("SELECT * FROM outbox WHERE status IN ('pending', 'processing') ORDER BY id")
    abstract suspend fun active(): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE status IN ('pending', 'processing')")
    abstract suspend fun countActive(): Int

    @Query("SELECT COUNT(*) FROM outbox WHERE op = :op AND status IN ('pending', 'processing')")
    abstract fun observeActiveCount(op: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE status IN ('failed', 'needs_review')")
    abstract suspend fun countProblems(): Int

    /**
     * Le transazioni ferme in coda (errore, da controllare, conflitto) con il loro stato di coda e il motivo,
     * nell'ordine della coda. Le righe dei tag (negozi nuovi) non entrano: non hanno una transazione.
     */
    @Query(
        "SELECT t.*, o.status AS outStatus, o.lastError AS outError FROM outbox o JOIN transactions t ON t.localId = o.entityId " +
            "WHERE o.op IN ('create_transaction', 'modify_transaction', 'delete_transaction') " +
            "AND o.status IN ('failed', 'needs_review', 'conflict') ORDER BY o.id",
    )
    abstract fun observeStopped(): Flow<List<StoppedRow>>

    /** Righe di coda delle transazioni (creazione, modifica, eliminazione) in ogni stato, per mostrare in Movimenti invio in corso, errori ed esito sconosciuto. */
    @Query("SELECT * FROM outbox WHERE op IN ('create_transaction', 'modify_transaction', 'delete_transaction') ORDER BY id")
    abstract fun observeTransactionRows(): Flow<List<OutboxEntity>>

    /** Righe ferme per un errore o da controllare a mano. */
    @Query("SELECT * FROM outbox WHERE status IN ('failed', 'needs_review') ORDER BY id")
    abstract fun observeProblems(): Flow<List<OutboxEntity>>
}

@Dao
abstract class MetadataDao {
    @Query("SELECT value FROM metadata WHERE `key` = :key")
    abstract suspend fun get(key: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun insert(item: MetadataEntity)

    suspend fun put(key: String, value: String) = insert(MetadataEntity(key, value))

    @Query("DELETE FROM metadata WHERE `key` = :key")
    abstract suspend fun delete(key: String)

    @Query("SELECT value FROM metadata WHERE `key` = :key")
    abstract fun observe(key: String): Flow<String?>
}
