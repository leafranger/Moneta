package it.finanze.app.data.local

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

// Copia locale dei dati di ezBookkeeping. Gli ID sono stringhe (64 bit sul server), gli importi
// Long in centesimi. I tag sono salvati come elenco CSV ordinato.

@Entity(tableName = "accounts")
data class AccountEntity(
    @PrimaryKey val id: String,
    val parentId: String,
    val name: String,
    val category: Int,
    val currency: String,
    val balanceCents: Long,
    val isAsset: Boolean,
    val isLiability: Boolean,
    val hidden: Boolean,
    val displayOrder: Int,
)

@Entity(tableName = "categories")
data class CategoryEntity(
    @PrimaryKey val id: String,
    val parentId: String,
    val name: String,
    val type: Int,
    val hidden: Boolean,
    val displayOrder: Int,
    /** Id dell'icona di ezBookkeeping; vuoto se non noto. */
    val icon: String = "",
    /** Colore esadecimale senza #; vuoto se non noto. */
    val color: String = "",
    /** 0 = icona di ezBookkeeping, 1 = icona personalizzata (l'id in [icon] è quello dell'immagine). */
    val iconType: Int = 0,
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey val id: String,
    val name: String,
    val groupId: String,
    val hidden: Boolean,
    val displayOrder: Int,
    /** true per i negozi creati sul telefono e non ancora sul server (id con prefisso [LOCAL_TAG_PREFIX]). */
    val pending: Boolean = false,
)

@Entity(tableName = "tag_groups")
data class TagGroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val displayOrder: Int,
)

/** Template del server: templateType 1 = spesa rapida, 2 = ricorrenza (sola lettura). */
@Entity(tableName = "templates")
data class TemplateEntity(
    @PrimaryKey val id: String,
    val templateType: Int,
    val name: String,
    val type: Int,
    val categoryId: String,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val amountCents: Long,
    val tagIds: String,
    val comment: String,
    val frequencyType: Int?,
    val frequency: String?,
    val nextScheduledTime: Long?,
    val hidden: Boolean,
    val displayOrder: Int,
)

/**
 * Transazione locale. [localId] è l'identità sul telefono (UUID, sarà anche il clientSessionId);
 * [remoteId] è l'ID sul server, null finché non è stata inviata.
 * [baseHash] è l'impronta dell'ultima versione vista sul server: serve a riconoscere i conflitti.
 */
@Entity(tableName = "transactions", indices = [Index(value = ["remoteId"], unique = true), Index("time")])
data class TransactionEntity(
    @PrimaryKey val localId: String,
    val remoteId: String?,
    val type: Int,
    val categoryId: String,
    val time: Long,
    val utcOffset: Int,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val sourceAmount: Long,
    val destinationAmount: Long?,
    val hideAmount: Boolean,
    val tagIds: String,
    val comment: String,
    val syncStatus: String,
    val baseHash: String?,
    val localUpdatedAt: Long,
    /** JSON di List<PictureInfoDto>, dal server: il telefono non le cambia mai, le rimanda a ogni modifica. */
    val pictures: String = "[]",
    val geoLatitude: Double? = null,
    val geoLongitude: Double? = null,
    /** Dal server: false se la transazione non si può modificare. */
    val editable: Boolean = true,
    /** Modifica del telefono non ancora confermata: uno di [LocalChange]; null se la riga è quella del server. */
    val localChange: String? = null,
    /** JSON del TransactionDto visto dal server al momento del conflitto. */
    val serverSnapshot: String? = null,
    /** Conflitto: il server ha cancellato la transazione. */
    val serverDeleted: Boolean = false,
)

/** Modifica locale in attesa di conferma su una transazione già sul server. */
object LocalChange {
    const val MODIFY = "modify"
    const val DELETE = "delete"
}

@Entity(tableName = "metadata")
data class MetadataEntity(
    @PrimaryKey val key: String,
    val value: String,
)

/** Prefisso dell'id di un tag creato sul telefono, prima che il server gliene dia uno. */
const val LOCAL_TAG_PREFIX = "local:"

/**
 * Coda di invio: una riga per ogni operazione da portare sul server.
 * [entityId] è il localId della transazione o l'id "local:<uuid>" del tag.
 */
@Entity(tableName = "outbox", indices = [Index("entityId")])
data class OutboxEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** Uno di [OutboxOp]. */
    val op: String,
    val entityId: String,
    /** Uno di [OutboxStatus]. */
    val status: String,
    val attempts: Int = 0,
    /** Da quando l'esito dell'invio è sconosciuto (secondi Unix); null se noto. */
    val ambiguousSince: Long? = null,
    /** Esiti sconosciuti consecutivi non dovuti alla rete. */
    val transientFailures: Int = 0,
    /** Solo per create_transaction; null = si usa [entityId]. */
    val clientSessionId: String? = null,
    val lastError: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

object OutboxOp {
    const val CREATE_TAG = "create_tag"
    const val CREATE_TRANSACTION = "create_transaction"
    const val MODIFY_TRANSACTION = "modify_transaction"
    const val DELETE_TRANSACTION = "delete_transaction"
}

object OutboxStatus {
    const val PENDING = "pending"
    const val PROCESSING = "processing"
    const val FAILED = "failed"
    const val NEEDS_REVIEW = "needs_review"
    const val CONFLICT = "conflict"
}

/** Tipi di immagine tenuti sul telefono. */
object ImageKind {
    const val PICTURE = "picture"
    const val ICON = "icon"
}

/**
 * Indice delle immagini scaricate (i file stanno fuori dal database). [path] è il percorso relativo
 * senza token (`pictures/123.jpg`). Le foto portano la transazione e la sua data, per la pulizia.
 */
@Entity(tableName = "cached_images")
data class CachedImageEntity(
    @PrimaryKey val path: String,
    val kind: String,
    val transactionRemoteId: String?,
    val transactionTime: Long?,
    val bytes: Long,
    val downloadedAt: Long,
)

/** Stati di sincronizzazione di una transazione (design §7). */
object SyncStatus {
    const val SYNCED = "synced"
    const val PENDING = "pending"
    const val PROCESSING = "processing"
    const val FAILED = "failed"
    const val NEEDS_REVIEW = "needs_review"
    const val CONFLICT = "conflict"
}
