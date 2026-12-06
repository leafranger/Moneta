package it.finanze.app

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.finanze.app.data.local.FinanzeDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// La migrazione non deve perdere dati, soprattutto le transazioni non ancora inviate
@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), FinanzeDatabase::class.java)

    @Test
    fun da1a2AggiungeIconaEColore() {
        helper.createDatabase(DB, 1).apply {
            execSQL("INSERT INTO categories VALUES ('11', '0', 'Caffè', 2, 0, 3)")
            execSQL(
                "INSERT INTO transactions VALUES ('L1', NULL, 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '1,2', 'caffè', 'pending', NULL, 99)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 2, true, FinanzeDatabase.MIGRATION_1_2)

        db.query("SELECT name, icon, color FROM categories WHERE id = '11'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Caffè", c.getString(0))
            assertEquals("", c.getString(1))
            assertEquals("", c.getString(2))
        }
        db.query("SELECT categoryId, sourceAmount, tagIds, comment, syncStatus, localUpdatedAt FROM transactions WHERE localId = 'L1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("11", c.getString(0))
            assertEquals(120L, c.getLong(1))
            assertEquals("1,2", c.getString(2))
            assertEquals("caffè", c.getString(3))
            assertEquals("pending", c.getString(4))
            assertEquals(99L, c.getLong(5))
        }
        db.close()
    }

    @Test
    fun da2a3MetteInCodaLePending() {
        helper.createDatabase(DB, 2).apply {
            execSQL(
                "INSERT INTO transactions VALUES ('L1', NULL, 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '1,2', 'caffè', 'pending', NULL, 99)",
            )
            execSQL(
                "INSERT INTO transactions VALUES ('L2', '77', 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '', '', 'synced', 'h', 50)",
            )
            execSQL("INSERT INTO tags VALUES ('31', 'Bar', '5', 0, 1)")
            close()
        }

        val db = helper.runMigrationsAndValidate(DB, 3, true, FinanzeDatabase.MIGRATION_1_2, FinanzeDatabase.MIGRATION_2_3)

        db.query("SELECT op, entityId, status, createdAt FROM outbox").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("create_transaction", c.getString(0))
            assertEquals("L1", c.getString(1))
            assertEquals("pending", c.getString(2))
            assertEquals(99L, c.getLong(3))
        }
        db.query("SELECT pending FROM tags WHERE id = '31'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(0, c.getInt(0))
        }
        db.close()
    }

    @Test
    fun da3a4ConservaLeTransazioni() {
        helper.createDatabase(DB, 3).apply {
            execSQL(
                "INSERT INTO transactions VALUES ('L2', '77', 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '1,2', 'caffè', 'synced', 'h', 50)",
            )
            execSQL("INSERT INTO metadata VALUES ('last_full_pull', '1796000000')")
            execSQL("INSERT INTO metadata VALUES ('last_pull', '1796040000')")
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB, 4, true, FinanzeDatabase.MIGRATION_1_2, FinanzeDatabase.MIGRATION_2_3, FinanzeDatabase.MIGRATION_3_4,
        )

        db.query("SELECT remoteId, sourceAmount, tagIds, baseHash, pictures, editable, localChange, geoLatitude, serverDeleted FROM transactions WHERE localId = 'L2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("77", c.getString(0))
            assertEquals(120L, c.getLong(1))
            assertEquals("1,2", c.getString(2))
            assertEquals("h", c.getString(3))
            assertEquals("[]", c.getString(4))
            assertEquals(1, c.getInt(5))
            assertTrue(c.isNull(6))
            assertTrue(c.isNull(7))
            assertEquals(0, c.getInt(8))
        }
        // Il primo giro dopo l'aggiornamento scarica tutto: foto, posizione ed editable anche per le righe vecchie
        db.query("SELECT key FROM metadata ORDER BY key").use { c ->
            assertEquals(1, c.count)
            assertTrue(c.moveToFirst())
            assertEquals("last_pull", c.getString(0))
        }
        db.close()
    }

    @Test
    fun da4a5CreaIndiceImmaginiETipoIcona() {
        helper.createDatabase(DB, 4).apply {
            execSQL("INSERT INTO categories VALUES ('11', '0', 'Caffè', 2, 0, 3, '5', 'ff0000')")
            execSQL(
                "INSERT INTO transactions VALUES ('L2', '77', 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '1,2', 'caffè', 'synced', 'h', 50, '[]', NULL, NULL, 1, NULL, NULL, 0)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB, 5, true, FinanzeDatabase.MIGRATION_1_2, FinanzeDatabase.MIGRATION_2_3, FinanzeDatabase.MIGRATION_3_4,
            FinanzeDatabase.MIGRATION_4_5,
        )

        db.query("SELECT name, icon, iconType FROM categories WHERE id = '11'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Caffè", c.getString(0))
            assertEquals("5", c.getString(1))
            assertEquals(0, c.getInt(2))
        }
        db.query("SELECT remoteId, sourceAmount, tagIds, baseHash FROM transactions WHERE localId = 'L2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("77", c.getString(0))
            assertEquals(120L, c.getLong(1))
            assertEquals("1,2", c.getString(2))
            assertEquals("h", c.getString(3))
        }
        db.execSQL("INSERT INTO cached_images VALUES ('pictures/1.jpg', 'picture', '77', 1796047500, 1000, 5)")
        db.query("SELECT kind, bytes FROM cached_images").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("picture", c.getString(0))
            assertEquals(1000L, c.getLong(1))
        }
        db.close()
    }

    @Test
    fun da5a6PersoneGruppiEFoto() {
        helper.createDatabase(DB, 5).apply {
            execSQL("INSERT INTO accounts VALUES ('2', '0', 'Contanti', 1, 'EUR', 5000, 1, 0, 0, 1)")
            execSQL(
                "INSERT INTO transactions VALUES ('L1', NULL, 3, '11', 1796047500, 60, '21', NULL, 120, NULL, 0, '1,2', 'caffè', 'pending', NULL, 99, '[]', NULL, NULL, 1, NULL, NULL, 0)",
            )
            execSQL(
                "INSERT INTO outbox (op, entityId, status, attempts, transientFailures, createdAt, updatedAt) " +
                    "VALUES ('create_transaction', 'L1', 'pending', 0, 0, 99, 99)",
            )
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB, 6, true, FinanzeDatabase.MIGRATION_1_2, FinanzeDatabase.MIGRATION_2_3, FinanzeDatabase.MIGRATION_3_4,
            FinanzeDatabase.MIGRATION_4_5, FinanzeDatabase.MIGRATION_5_6,
        )

        db.query("SELECT name, balanceCents, pending FROM accounts WHERE id = '2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Contanti", c.getString(0))
            assertEquals(5000L, c.getLong(1))
            assertEquals(0, c.getInt(2))
        }
        db.query("SELECT sourceAmount, syncStatus, groupId FROM transactions WHERE localId = 'L1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(120L, c.getLong(0))
            assertEquals("pending", c.getString(1))
            assertTrue(c.isNull(2))
        }
        db.query("SELECT op, status FROM outbox").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("create_transaction", c.getString(0))
            assertEquals("pending", c.getString(1))
        }
        db.execSQL("INSERT INTO drafts VALUES ('D1', '{}', 5)")
        db.execSQL("INSERT INTO receipt_lines VALUES ('G1', 0, 'Panino', 450, 'MINE', '[]')")
        db.execSQL("INSERT INTO receipt_lines VALUES ('G1', 1, 'Coperto', NULL, 'MINE', '[]')")
        db.execSQL("INSERT INTO pending_pictures VALUES ('G1', 'drafts/D1.jpg', 'L1', NULL, 'pending', 0)")
        db.query("SELECT COUNT(*) FROM receipt_lines WHERE groupId = 'G1'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals(2, c.getInt(0))
        }
        db.query("SELECT path, pictureId, status FROM pending_pictures").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("drafts/D1.jpg", c.getString(0))
            assertTrue(c.isNull(1))
            assertEquals("pending", c.getString(2))
        }
        db.close()
    }

    @Test
    fun da6a7AggiungeIconaEColoreDeiConti() {
        helper.createDatabase(DB, 6).apply {
            execSQL("INSERT INTO accounts VALUES ('2', '0', 'Contanti', 1, 'EUR', 5000, 1, 0, 0, 1, 0)")
            close()
        }

        val db = helper.runMigrationsAndValidate(
            DB, 7, true, FinanzeDatabase.MIGRATION_1_2, FinanzeDatabase.MIGRATION_2_3, FinanzeDatabase.MIGRATION_3_4,
            FinanzeDatabase.MIGRATION_4_5, FinanzeDatabase.MIGRATION_5_6, FinanzeDatabase.MIGRATION_6_7,
        )

        db.query("SELECT name, balanceCents, icon, iconType, color FROM accounts WHERE id = '2'").use { c ->
            assertTrue(c.moveToFirst())
            assertEquals("Contanti", c.getString(0))
            assertEquals(5000L, c.getLong(1))
            assertEquals("", c.getString(2))
            assertEquals(0, c.getInt(3))
            assertEquals("", c.getString(4))
        }
        db.close()
    }

    private companion object {
        const val DB = "migrazione-test.db"
    }
}
