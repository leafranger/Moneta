package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.ui.people.DeleteStep
import it.finanze.ezb.dto.TxType
import it.finanze.app.ui.people.PersonEditUi
import it.finanze.app.ui.people.PersonEditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Nuova persona e modifica: nome unico, colore valido, saldo iniziale con le parole
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class PersonEditViewModelTest {

    private lateinit var db: FinanzeDatabase
    private lateinit var writer: LocalWriter
    private val vms = mutableListOf<PersonEditViewModel>()
    private val cancellate = mutableListOf<String>()

    @Before
    fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext<Context>(), passphrase = null)
        db.openHelper.writableDatabase
        var seq = 0
        writer = LocalWriter(
            db = { db }, newId = { "id${++seq}" }, clock = { 777 },
            deletePhoto = { cancellate += it }, saveImage = { _, _ -> },
        )
    }

    @After
    fun chiudi() = chiudiViewModelEDatabase(vms, db)

    private fun vm(personId: String? = null) = PersonEditViewModel(db, writer, personId).also { vms += it }

    private suspend fun PersonEditViewModel.attendi(cond: (PersonEditUi) -> Boolean): PersonEditUi =
        withContext(Dispatchers.Default) { withTimeout(5_000) { ui.first(cond) } }

    private suspend fun alberto() =
        db.accountDao().insertLocal(AccountEntity("70", "0", "Alberto", 6, "EUR", 1000, false, false, false, 1, icon = "900", color = "FFFFFF"))

    private suspend fun movimentoInviato(localId: String, remoteId: String) =
        db.transactionDao().insertLocal(
            TransactionEntity(
                localId, remoteId, TxType.TRANSFER.code, "40", 1000, 60, "2", "70", 300, 300, false, "", "",
                SyncStatus.SYNCED, "h", 0,
            ),
        )

    @Test
    fun cestinoSenzaMovimentiChiedeConferma() = runTest {
        alberto()
        val vm = vm("70")
        vm.attendi { it.loaded }
        vm.askDelete()

        assertEquals(DeleteStep.Simple, vm.attendi { it.deleteStep != null }.deleteStep)
        assertNotNull(db.accountDao().byId("70"))
        assertFalse(vm.ui.value.deleted)
    }

    @Test
    fun confermaElimina() = runTest {
        alberto()
        val vm = vm("70")
        vm.attendi { it.loaded }
        vm.askDelete()
        vm.attendi { it.deleteStep == DeleteStep.Simple }
        vm.confirmDelete()

        assertTrue(vm.attendi { it.deleted }.deleteStep == null)
        val riga = db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT)!!
        assertNull(riga.clientSessionId)
    }

    @Test
    fun conMovimentiDueConferme() = runTest {
        db.seedReceipt()
        alberto()
        movimentoInviato("S9", "r9")
        movimentoInviato("S8", "r8")
        val vm = vm("70")
        vm.attendi { it.loaded }
        vm.askDelete()
        assertEquals(DeleteStep.HasMovements(2), vm.attendi { it.deleteStep != null }.deleteStep)

        vm.confirmHistory()
        assertEquals(DeleteStep.History(2), vm.ui.value.deleteStep)
        assertNull(db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT))

        vm.confirmDelete()
        assertTrue(vm.attendi { it.deleted }.deleted)
        assertEquals("purge", db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT)!!.clientSessionId)
    }

    @Test
    fun annullaNonCambiaNulla() = runTest {
        alberto()
        val vm = vm("70")
        vm.attendi { it.loaded }
        vm.askDelete()
        vm.attendi { it.deleteStep != null }
        vm.dismissDelete()

        assertNull(vm.ui.value.deleteStep)
        assertFalse(vm.ui.value.deleted)
        assertFalse(db.accountDao().byId("70")!!.hidden)
        assertNull(db.outboxDao().byEntityOp("70", OutboxOp.DELETE_ACCOUNT))
    }

    @Test
    fun nomeDoppioBloccaSalva() = runTest {
        alberto()
        val vm = vm()
        vm.setName("albertò")

        val ui = vm.attendi { it.nameTaken }
        assertEquals("Esiste già una persona con questo nome", ui.nameError)
        assertFalse(ui.canSave)
        vm.save()
        assertEquals(1, db.accountDao().inCategory(6).size)

        // Con un nome libero si può salvare
        vm.setName("Alberto B.")
        assertTrue(vm.attendi { !it.nameTaken && it.name == "Alberto B." }.canSave)
    }

    @Test
    fun nomeDellaPersonaStessaNonEDoppio() = runTest {
        alberto()
        val vm = vm("70")
        val ui = vm.attendi { it.loaded }
        assertEquals("Alberto", ui.name)
        vm.setName("ALBERTO")
        assertTrue(vm.attendi { it.name == "ALBERTO" && !it.checkingName }.canSave)
    }

    @Test
    fun saldoInizialeNegativoDiceTiDeve() = runTest {
        val vm = vm()
        vm.setName("Ugo")
        vm.balanceKey('2')
        vm.balanceKey('0')
        assertEquals("gli devi 20,00 €", vm.ui.value.balanceWords)
        vm.toggleSign()
        assertEquals("ti deve 20,00 €", vm.ui.value.balanceWords)
        assertEquals(-2000L, vm.ui.value.shownBalance)

        vm.attendi { it.canSave }
        vm.save()
        val id = vm.attendi { it.savedId != null }.savedId!!
        // Mostrato −20,00 €: sul server il conto Credito vale +20,00 €
        assertEquals(2000L, db.accountDao().byId(id)!!.balanceCents)
    }

    @Test
    fun esadecimaleNonValidoNonSiSalva() = runTest {
        val vm = vm()
        vm.setName("Ugo")
        vm.attendi { it.canSave }
        vm.setColor("12G4")
        val ui = vm.ui.value
        assertFalse(ui.colorValid)
        assertFalse(ui.canSave)
        vm.save()
        assertTrue(db.accountDao().inCategory(6).isEmpty())

        vm.setColor("a98bff")
        assertEquals("A98BFF", vm.ui.value.color)
        assertTrue(vm.ui.value.canSave)
    }

    @Test
    fun immagineScartataSiCancella() = runTest {
        val vm = vm()
        vm.useImage(byteArrayOf(1))
        val prima = vm.attendi { it.stagedIcon != null }.stagedIcon!!
        vm.useImage(byteArrayOf(2))
        val seconda = vm.attendi { it.stagedIcon != null && it.stagedIcon != prima }.stagedIcon!!
        // La prima immagine non serve più
        assertEquals(listOf(prima), cancellate)
        vm.setIcon("901")
        assertNull(vm.attendi { it.stagedIcon == null }.stagedIcon)
        assertEquals(listOf(prima, seconda), cancellate)
    }

    @Test
    fun chiusoSenzaSalvareCancellaLImmagine() = runTest {
        val vm = vm()
        vm.useImage(byteArrayOf(1))
        val percorso = vm.attendi { it.stagedIcon != null }.stagedIcon!!
        vm.discardUnsaved()
        assertEquals(listOf(percorso), cancellate)
    }

    @Test
    fun immagineSalvataResta() = runTest {
        val vm = vm()
        vm.setName("Ugo")
        vm.useImage(byteArrayOf(1))
        vm.attendi { it.stagedIcon != null && it.canSave }
        vm.save()
        vm.attendi { it.savedId != null }
        vm.discardUnsaved()
        assertTrue(cancellate.isEmpty())
    }
}
