package it.finanze.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import it.finanze.app.sync.PullSync
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AccountEntity::class, CategoryEntity::class, TagEntity::class, TagGroupEntity::class,
        TemplateEntity::class, TransactionEntity::class, MetadataEntity::class, OutboxEntity::class,
        CachedImageEntity::class, DraftEntity::class, ReceiptLineEntity::class, PendingPictureEntity::class,
    ],
    version = 7,
    exportSchema = true,
)
abstract class FinanzeDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun templateDao(): TemplateDao
    abstract fun transactionDao(): TransactionDao
    abstract fun metadataDao(): MetadataDao
    abstract fun outboxDao(): OutboxDao
    abstract fun cachedImageDao(): CachedImageDao
    abstract fun draftDao(): DraftDao
    abstract fun receiptDao(): ReceiptDao

    companion object {
        const val FILE_NAME = "finanze.db"

        /** Versione 2: icona e colore delle categorie (vuoti finché la sincronizzazione non li porta). */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN icon TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE categories ADD COLUMN color TEXT NOT NULL DEFAULT ''")
            }
        }

        /** Versione 3: coda di invio, negozi creati sul telefono, e le pending esistenti messe in coda. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE tags ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS outbox (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "op TEXT NOT NULL, entityId TEXT NOT NULL, status TEXT NOT NULL, attempts INTEGER NOT NULL, " +
                        "ambiguousSince INTEGER, transientFailures INTEGER NOT NULL, clientSessionId TEXT, " +
                        "lastError TEXT, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_outbox_entityId ON outbox (entityId)")
                db.execSQL(
                    "INSERT INTO outbox (op, entityId, status, attempts, transientFailures, createdAt, updatedAt) " +
                        "SELECT 'create_transaction', localId, 'pending', 0, 0, localUpdatedAt, localUpdatedAt " +
                        "FROM transactions WHERE syncStatus = 'pending' AND remoteId IS NULL",
                )
            }
        }

        /**
         * Versione 4: foto, posizione, modificabilità e modifiche locali delle transazioni. L'ultimo download
         * completo si dimentica: il primo giro dopo l'aggiornamento riscarica tutto, così anche le righe vecchie
         * prendono foto, posizione, `editable` e la nuova impronta.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE transactions ADD COLUMN pictures TEXT NOT NULL DEFAULT '[]'")
                db.execSQL("ALTER TABLE transactions ADD COLUMN geoLatitude REAL")
                db.execSQL("ALTER TABLE transactions ADD COLUMN geoLongitude REAL")
                db.execSQL("ALTER TABLE transactions ADD COLUMN editable INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE transactions ADD COLUMN localChange TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN serverSnapshot TEXT")
                db.execSQL("ALTER TABLE transactions ADD COLUMN serverDeleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("DELETE FROM metadata WHERE `key` = '${PullSync.KEY_LAST_FULL}'")
            }
        }

        /**
         * Versione 5: indice delle immagini scaricate e tipo di icona delle categorie. Le categorie si
         * riscaricano per intero a ogni pull, quindi `iconType` si riempie da solo al primo giro.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE categories ADD COLUMN iconType INTEGER NOT NULL DEFAULT 0")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS cached_images (path TEXT NOT NULL, kind TEXT NOT NULL, " +
                        "transactionRemoteId TEXT, transactionTime INTEGER, bytes INTEGER NOT NULL, " +
                        "downloadedAt INTEGER NOT NULL, PRIMARY KEY(path))",
                )
            }
        }

        /**
         * Versione 6 (fase 3b.1): persone create sul telefono (`accounts.pending`), scontrini (`transactions.groupId`
         * e `receipt_lines`), bozze in sospeso e foto degli scontrini da caricare.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN pending INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE transactions ADD COLUMN groupId TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS drafts (id TEXT NOT NULL, json TEXT NOT NULL, updatedAt INTEGER NOT NULL, " +
                        "PRIMARY KEY(id))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS receipt_lines (groupId TEXT NOT NULL, idx INTEGER NOT NULL, text TEXT NOT NULL, " +
                        "amountCents INTEGER, role TEXT NOT NULL, people TEXT NOT NULL, PRIMARY KEY(groupId, idx))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS pending_pictures (groupId TEXT NOT NULL, path TEXT NOT NULL, " +
                        "targetLocalId TEXT NOT NULL, pictureId TEXT, status TEXT NOT NULL, attempts INTEGER NOT NULL, " +
                        "PRIMARY KEY(groupId))",
                )
            }
        }

        /** Versione 7 (fase 3b.2): icona, tipo di icona e colore dei conti (vuoti finché il pull non li porta). */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE accounts ADD COLUMN icon TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE accounts ADD COLUMN iconType INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE accounts ADD COLUMN color TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATIONS = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7,
        )

        /**
         * Con [passphrase] apre il database cifrato con SQLCipher sul file [FILE_NAME].
         * Con null crea un database in memoria, senza cifratura: solo per i test.
         */
        fun create(context: Context, passphrase: ByteArray?): FinanzeDatabase {
            if (passphrase == null) {
                return Room.inMemoryDatabaseBuilder(context, FinanzeDatabase::class.java)
                    .addMigrations(*MIGRATIONS)
                    .build()
            }
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, FinanzeDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .addMigrations(*MIGRATIONS)
                .build()
        }
    }
}
