package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.security.SecureRandom

// Il file del database sul telefono non deve essere leggibile senza la passphrase
@RunWith(AndroidJUnit4::class)
class EncryptedDatabaseTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file get() = context.getDatabasePath(FinanzeDatabase.FILE_NAME)
    private fun passphrase() = ByteArray(32).also { SecureRandom().nextBytes(it) }

    @Before
    @After
    fun pulisci() {
        context.deleteDatabase(FinanzeDatabase.FILE_NAME)
    }

    private fun scriviConto(pass: ByteArray) = runBlocking {
        val db = FinanzeDatabase.create(context, pass)
        db.accountDao().replaceAll(listOf(AccountEntity("1", "0", "Cash", 1, "EUR", 1500, true, false, false, 0)))
        db.close()
    }

    @Test
    fun fileNonLeggibileInChiaro() {
        scriviConto(passphrase())
        val bytes = file.readBytes()
        val header = String(bytes.copyOfRange(0, 16), Charsets.ISO_8859_1)
        assertFalse("intestazione SQLite in chiaro", header == "SQLite format 3\u0000")
        assertFalse("nome del conto in chiaro", String(bytes, Charsets.ISO_8859_1).contains("Cash"))
    }

    @Test
    fun passphraseSbagliataFallisce() {
        scriviConto(passphrase())
        val altra = FinanzeDatabase.create(context, passphrase())
        assertThrows(Exception::class.java) { runBlocking { altra.accountDao().observeAll().first() } }
        altra.close()
    }

    @Test
    fun riaperturaConStessaPassphrase() = runBlocking {
        val pass = passphrase()
        scriviConto(pass)
        val db = FinanzeDatabase.create(context, pass)
        assertEquals("Cash", db.accountDao().observeAll().first().single().name)
        db.close()
    }
}
