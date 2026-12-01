package it.finanze.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

@Database(
    entities = [
        AccountEntity::class, CategoryEntity::class, TagEntity::class, TagGroupEntity::class,
        TemplateEntity::class, TransactionEntity::class, MetadataEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class FinanzeDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun categoryDao(): CategoryDao
    abstract fun tagDao(): TagDao
    abstract fun templateDao(): TemplateDao
    abstract fun transactionDao(): TransactionDao
    abstract fun metadataDao(): MetadataDao

    companion object {
        const val FILE_NAME = "finanze.db"

        /**
         * Con [passphrase] apre il database cifrato con SQLCipher sul file [FILE_NAME].
         * Con null crea un database in memoria, senza cifratura: solo per i test.
         */
        fun create(context: Context, passphrase: ByteArray?): FinanzeDatabase {
            if (passphrase == null) {
                return Room.inMemoryDatabaseBuilder(context, FinanzeDatabase::class.java).build()
            }
            System.loadLibrary("sqlcipher")
            return Room.databaseBuilder(context, FinanzeDatabase::class.java, FILE_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase))
                .build()
        }
    }
}
