package it.finanze.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import it.finanze.app.sync.matches
import kotlinx.coroutines.flow.Flow

// I dati di riferimento (conti, categorie, tag, template) arrivano sempre interi dal server:
// si sostituiscono in blocco dentro una transazione.

@Dao
abstract class AccountDao {
    @Query("DELETE FROM accounts") protected abstract suspend fun deleteAll()
    @Insert protected abstract suspend fun insertAll(items: List<AccountEntity>)

    @Transaction
    open suspend fun replaceAll(items: List<AccountEntity>) {
        deleteAll()
        insertAll(items)
    }

    @Query("SELECT * FROM accounts ORDER BY category, displayOrder")
    abstract fun observeAll(): Flow<List<AccountEntity>>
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
     * del server. Un'eliminazione rifiutata (coda `failed`) torna visibile, per Riprova o Annulla.
     */
    @Query(
        "SELECT * FROM transactions t WHERE t.localChange IS NULL OR t.localChange != 'delete' " +
            "OR EXISTS (SELECT 1 FROM outbox o WHERE o.entityId = t.localId AND o.status = 'failed') " +
            "ORDER BY t.time DESC LIMIT :limit",
    )
    abstract fun observeVisible(limit: Int): Flow<List<TransactionEntity>>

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

    @Query("SELECT * FROM transactions WHERE time >= :from ORDER BY time DESC")
    abstract suspend fun since(from: Long): List<TransactionEntity>

    @Query("SELECT COUNT(*) FROM transactions")
    abstract suspend fun count(): Int

    @Query("SELECT remoteId FROM transactions WHERE syncStatus = 'synced' AND remoteId IS NOT NULL AND time BETWEEN :from AND :to")
    abstract suspend fun syncedRemoteIdsBetween(from: Long, to: Long): List<String>

    @Query("DELETE FROM transactions WHERE syncStatus = 'synced' AND remoteId IN (:ids)")
    abstract suspend fun deleteSyncedByRemoteIds(ids: List<String>)

    /** Inserisce una transazione creata sul telefono (o una riga già pronta, nei test). */
    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract suspend fun insertLocal(item: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE remoteId = :remoteId")
    abstract suspend fun byRemoteId(remoteId: String): TransactionEntity?

    @Update abstract suspend fun save(item: TransactionEntity)

    @Query("SELECT * FROM transactions WHERE localId = :localId")
    abstract suspend fun byLocalId(localId: String): TransactionEntity?

    @Query("DELETE FROM transactions WHERE localId = :localId")
    abstract suspend fun deleteByLocalId(localId: String)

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

    /**
     * Applica le transazioni scaricate dal server: nuove → inserite; già presenti e `synced` →
     * aggiornate mantenendo localId e localUpdatedAt; presenti con modifiche locali non inviate → lasciate stare
     * (i conflitti li gestisce la sync in scrittura, fase 2).
     *
     * Una spesa del server con id sconosciuto che coincide con una di [unsent] (spese locali mai
     * confermate dal server, di solito per un invio senza risposta) non si inserisce: quella riga
     * locale prende i dati del server, resta `synced` con lo stesso localId e localUpdatedAt, ed esce dalla coda.
     * Le coppie si fanno in ordine di `time` e poi di `localUpdatedAt`; ogni riga locale si usa una volta.
     */
    @Transaction
    open suspend fun upsertFromServer(items: List<TransactionEntity>, unsent: List<TransactionEntity> = emptyList()) {
        val free = unsent.sortedWith(compareBy({ it.time }, { it.localUpdatedAt })).toMutableList()
        for (item in items.sortedBy { it.time }) {
            val existing = byRemoteId(requireNotNull(item.remoteId) { "Transazione dal server senza remoteId" })
            when {
                existing == null -> {
                    val local = free.firstOrNull { it.matches(item) }
                    if (local == null) {
                        insertLocal(item)
                    } else {
                        free.remove(local)
                        save(item.copy(localId = local.localId, localUpdatedAt = local.localUpdatedAt))
                        deleteOutboxOf(local.localId)
                    }
                }
                existing.syncStatus == SyncStatus.SYNCED ->
                    save(item.copy(localId = existing.localId, localUpdatedAt = existing.localUpdatedAt))
                else -> Unit
            }
        }
    }
}

@Dao
abstract class OutboxDao {
    @Insert abstract suspend fun insert(e: OutboxEntity): Long

    @Update abstract suspend fun update(e: OutboxEntity)

    @Query("DELETE FROM outbox WHERE id = :id")
    abstract suspend fun delete(id: Long)

    @Query("SELECT * FROM outbox WHERE entityId = :entityId ORDER BY id LIMIT 1")
    abstract suspend fun byEntity(entityId: String): OutboxEntity?

    /** Righe ancora da inviare o in invio, nell'ordine di inserimento. */
    @Query("SELECT * FROM outbox WHERE status IN ('pending', 'processing') ORDER BY id")
    abstract suspend fun active(): List<OutboxEntity>

    @Query("SELECT COUNT(*) FROM outbox WHERE status IN ('pending', 'processing')")
    abstract suspend fun countActive(): Int

    @Query("SELECT COUNT(*) FROM outbox WHERE op = :op AND status IN ('pending', 'processing')")
    abstract fun observeActiveCount(op: String): Flow<Int>

    @Query("SELECT COUNT(*) FROM outbox WHERE status IN ('failed', 'needs_review')")
    abstract suspend fun countProblems(): Int

    /** Righe create_transaction in ogni stato, per mostrare in Movimenti invio in corso ed esito sconosciuto. */
    @Query("SELECT * FROM outbox WHERE op = 'create_transaction' ORDER BY id")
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
