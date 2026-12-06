package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LOCAL_ACCOUNT_PREFIX
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.PersonData
import it.finanze.app.data.local.PersonMove
import it.finanze.app.data.local.PersonResult
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.sync.PushSync
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.people.MoveUi
import it.finanze.app.ui.people.PersonUi
import it.finanze.app.ui.people.PersonViewModel
import it.finanze.app.ui.people.SavedMove
import it.finanze.app.ui.people.personHistory
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// Storico della pagina della persona: titolo, conto dell'utente ed effetto sul saldo mostrato; la pagina segue la
// persona quando l'invio le dà l'id del server
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PersonViewModelTest {

    private var db: FinanzeDatabase? = null
    private val vms = mutableListOf<PersonViewModel>()

    @After
    fun chiudi() {
        db?.let { chiudiViewModelEDatabase(vms, it) }
    }

    private fun apriDatabase(): FinanzeDatabase {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        return FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null).also {
            it.openHelper.writableDatabase
            db = it
        }
    }

    private suspend fun <T> StateFlow<T>.attendi(cond: (T) -> Boolean): T =
        withContext(Dispatchers.Default) { withTimeout(5_000) { first(cond) } }

    private fun tx(
        id: String,
        type: TxType,
        source: String,
        destination: String? = null,
        cents: Long,
        time: Long,
        category: String = "0",
        comment: String = "",
    ) = TransactionEntity(
        id, null, type.code, category, time, 60, source, destination, cents, destination?.let { cents }, false, "", comment,
        SyncStatus.SYNCED, null, 1,
    )

    private val nomi = mapOf("70" to "Alberto", "c1" to "Cash")
    private val categorie = mapOf("cin" to CategoryEntity("cin", "sv", "Cinema", 2, false, 0))

    @Test
    fun storicoConEffettoMostrato() {
        val txs = listOf(
            tx("saldo", TxType.MODIFY_BALANCE, "70", cents = 2000, time = 1000),
            tx("cinema", TxType.EXPENSE, "70", cents = 800, time = 2000, category = "cin"),
            tx("debito", TxType.TRANSFER, "c1", "70", cents = 350, time = 3000),
            tx("credito", TxType.TRANSFER, "70", "c1", cents = 500, time = 4000, comment = "rimborso — pizza"),
            tx("altro", TxType.EXPENSE, "c1", cents = 990, time = 5000, category = "cin"),
        )

        val righe = personHistory("70", txs, nomi, categorie)

        // Dal più recente; il movimento che non tocca la persona non c'è
        assertEquals(listOf("credito", "debito", "cinema", "saldo"), righe.map { it.localId })
        val (credito, debito, cinema, saldo) = righe
        // L'articolo prima di " — " va prima delle parole, che restano
        assertEquals("rimborso · Credito", credito.title)
        assertEquals("Cash", credito.accountName)
        assertEquals(500L, credito.shownEffect)
        assertEquals("Debito", debito.title)
        assertEquals("Cash", debito.accountName)
        assertEquals(-350L, debito.shownEffect)
        assertEquals("Cinema", cinema.title)
        assertNull(cinema.accountName)
        assertEquals(800L, cinema.shownEffect)
        assertEquals("Saldo iniziale", saldo.title)
        // La data del saldo iniziale è convenzionale (2000-01-01): non si mostra
        assertFalse(saldo.showsDate)
        assertTrue(debito.showsDate)
        assertEquals(-2000L, saldo.shownEffect)
        assertEquals(SyncStatus.SYNCED, saldo.syncStatus)
    }

    @Test
    fun creditoSenzaArticolo() {
        val riga = personHistory("70", listOf(tx("c", TxType.TRANSFER, "70", "c1", cents = 500, time = 1)), nomi, categorie).single()
        assertEquals("Credito", riga.title)
    }

    /** Ugo creato sul telefono (id locale), la sua pagina aperta e il foglio Credito con 5,00 € da Contanti. */
    private suspend fun paginaConFoglio(db: FinanzeDatabase, writer: LocalWriter): Pair<String, PersonViewModel> {
        db.seedReceipt()
        val locale = (writer.createPerson(PersonData("Ugo")) as PersonResult.Saved).id
        assertTrue(locale.startsWith(LOCAL_ACCOUNT_PREFIX))
        val vm = PersonViewModel(db, writer, locale, clock = { 1_796_047_500L }).also { vms += it }
        vm.ui.attendi { it.person?.id == locale }
        vm.openMove(PersonMove.CREDITO)
        vm.move.attendi { it != null }
        vm.moveKey('5')
        vm.setMoveAccount("2")
        return locale to vm
    }

    @Test
    fun paginaApertaSegueLaPersonaCreataDallInvio() = runTest {
        val db = apriDatabase()
        val writer = LocalWriter(db = { db }, clock = { 1_796_047_500L })
        val (locale, vm) = paginaConFoglio(db, writer)

        // La rete torna con la pagina e il foglio aperti: l'invio crea Ugo sul server
        val server = FakeServer()
        assertTrue(PushSync(db, server, server, clock = { server.now = 1_796_047_500L; 1_796_047_500L }, holdSeconds = { 0 }).push() is SyncState.Done)
        val nuovo = server.accounts.single().id

        val ui: PersonUi = vm.ui.attendi { it.person?.id == nuovo }
        assertEquals("Ugo", ui.person!!.name)
        val foglio: MoveUi = vm.move.value!!
        assertTrue(foglio.canSave)

        // Il foglio salva con la persona del server, non con l'id locale sparito
        vm.saveMove()
        val salvato: SavedMove = vm.saved.attendi { it != null }!!
        val tx = db.transactionDao().byLocalId(salvato.localId)!!
        assertEquals(nuovo, tx.sourceAccountId)
        assertEquals("2", tx.destinationAccountId)
        assertNull(db.accountDao().byId(locale))
        // E lo storico lo mostra
        assertEquals(listOf(salvato.localId), vm.ui.attendi { it.history.isNotEmpty() }.history.map { it.localId })
    }

    @Test
    fun personaSparitaNonEUnaCategoriaMancante() = runTest {
        val db = apriDatabase()
        val writer = LocalWriter(db = { db }, clock = { 1_796_047_500L })
        val (locale, vm) = paginaConFoglio(db, writer)

        db.accountDao().delete(locale)
        vm.saveMove()

        val errore = vm.move.attendi { it?.error != null }!!.error
        assertEquals("Questa persona non c'è più: riaprila dall'elenco dei debiti", errore)
    }
}
