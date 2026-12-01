package it.finanze.app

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

// Il token viene validato prima di salvarlo e mai mostrato negli errori
@OptIn(ExperimentalCoroutinesApi::class)
class SetupViewModelTest {

    private var salvato: String? = null

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun vm(esito: SyncState) = SetupViewModel(saveToken = { salvato = it }, firstPull = { esito })

    @Test
    fun tokenNonValidoNonSalvato() {
        val vm = vm(SyncState.Done(1))
        vm.submit("a b")
        assertEquals(SetupState.Invalid, vm.state.value)
        assertNull(salvato)
    }

    @Test
    fun tokenValidoRipulitoEPull() {
        val vm = vm(SyncState.Done(1))
        vm.submit("  ebk-ok\n")
        assertEquals(SetupState.Done, vm.state.value)
        assertEquals("ebk-ok", salvato)
    }

    @Test
    fun pullFallitoRiportato() {
        val vm = vm(SyncState.TokenInvalid())
        vm.submit("ebk-ok")
        val s = vm.state.value
        assertTrue(s is SetupState.Failed && s.reason is SyncState.TokenInvalid)
    }
}
