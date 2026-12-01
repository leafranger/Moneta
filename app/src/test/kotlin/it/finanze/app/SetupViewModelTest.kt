package it.finanze.app

import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.security.SecretError
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.setup.SetupState
import it.finanze.app.ui.setup.SetupViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Il token si salva solo dopo che il server l'ha accettato; i problemi del Keystore non fanno crashare
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class SetupViewModelTest {

    private var salvato: String? = null
    private var provato: String? = null

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun vm(esito: SyncState, save: (String) -> Unit = { salvato = it }) =
        SetupViewModel(saveToken = save, tryPull = { provato = it; esito })

    @Test
    fun tokenNonValidoNonSalvato() {
        val vm = vm(SyncState.Done(1))
        vm.submit("a b")
        assertEquals(SetupState.Invalid, vm.state.value)
        assertNull(provato)
        assertNull(salvato)
    }

    @Test
    fun tokenAccettatoSalvatoRipulito() {
        val vm = vm(SyncState.Done(1))
        vm.submit("  ebk-ok\n")
        assertEquals(SetupState.Done, vm.state.value)
        assertEquals("ebk-ok", provato)
        assertEquals("ebk-ok", salvato)
    }

    @Test
    fun tokenRifiutatoDalServerNonSalvato() {
        val vm = vm(SyncState.TokenInvalid("codice 202002: token is invalid"))
        vm.submit("ebk-sbagliato")
        val s = vm.state.value
        assertTrue(s is SetupState.Failed && s.reason is SyncState.TokenInvalid)
        assertNull(salvato)
    }

    @Test
    fun chiaveScadutaChiedeSbloccoPoiRiprova() {
        var tentativi = 0
        val vm = vm(SyncState.Done(1)) {
            tentativi++
            if (tentativi == 1) throw SecretError.NeedsUnlock(UserNotAuthenticatedException())
            salvato = it
        }
        vm.submit("ebk-ok")
        assertEquals(SetupState.NeedsAuth, vm.state.value)
        assertNull(salvato)
        vm.retryAfterAuth()
        assertEquals(SetupState.Done, vm.state.value)
        assertEquals("ebk-ok", salvato)
    }

    @Test
    fun chiaveInvalidataSegnalata() {
        val vm = vm(SyncState.Done(1)) { throw SecretError.KeyInvalidated(null) }
        vm.submit("ebk-ok")
        assertEquals(SetupState.KeyInvalidated, vm.state.value)
    }

    @Test
    fun doneConsumatoTornaIdle() {
        val vm = vm(SyncState.Done(1))
        vm.submit("ebk-ok")
        vm.consumeDone()
        assertEquals(SetupState.Idle, vm.state.value)
    }
}
