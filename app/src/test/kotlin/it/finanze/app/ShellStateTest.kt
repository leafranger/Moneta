package it.finanze.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.shell.Overlay
import it.finanze.app.ui.shell.ShellState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// La shell tiene i ViewModel per sessione: sopravvivono alla rotazione, non a un nuovo sblocco
class ShellStateTest {

    private class Sonda : ViewModel() {
        var chiuso = false
        public override fun onCleared() {
            chiuso = true
        }
    }

    private fun sonda(store: ViewModelStore): Sonda =
        ViewModelProvider.create(store, viewModelFactory { initializer { Sonda() } })[Sonda::class]

    @Test
    fun stessaSessioneStessoArchivio() {
        val stato = ShellState()
        val db = Any()
        val primo = stato.storeFor(ShellState.SESSIONE, db)
        val vm = sonda(primo)
        // Rotazione: la shell rientra con lo stesso database
        assertSame(primo, stato.storeFor(ShellState.SESSIONE, db))
        assertSame(vm, sonda(primo))
        assertFalse(vm.chiuso)
    }

    @Test
    fun nuovoSbloccoSvuotaLArchivioEChiudeLaPagina() {
        val stato = ShellState()
        val vm = sonda(stato.storeFor(ShellState.SESSIONE, Any()))
        stato.overlay = Overlay.Amount(null, TxKind.EXPENSE)
        val conferma = stato.snackbar(5)
        val nuovo = stato.storeFor(ShellState.SESSIONE, Any())
        assertTrue(vm.chiuso)
        assertNotSame(vm, sonda(nuovo))
        assertNull(stato.overlay)
        assertNotSame(conferma, stato.snackbar(5))
    }

    @Test
    fun releaseEOnClearedSvuotano() {
        val stato = ShellState()
        val chiavePagina = Any()
        val pagina = sonda(stato.storeFor(ShellState.PAGINA, chiavePagina))
        val sessione = sonda(stato.storeFor(ShellState.SESSIONE, Any()))
        stato.release(ShellState.PAGINA, chiavePagina)
        assertTrue(pagina.chiuso)
        assertFalse(sessione.chiuso)
        // L'activity finisce davvero: il suo archivio chiama onCleared della shell
        val activity = ViewModelStore()
        ViewModelProvider.create(activity, viewModelFactory { initializer { stato } })[ShellState::class]
        activity.clear()
        assertTrue(sessione.chiuso)
    }

    @Test
    fun laPaginaInUscitaNonChiudeQuellaNuova() {
        val stato = ShellState()
        val vecchia = Any()
        stato.storeFor(ShellState.PAGINA, vecchia)
        val nuova = sonda(stato.storeFor(ShellState.PAGINA, Any()))
        // La vecchia esce dalla composizione solo dopo la sua animazione
        stato.release(ShellState.PAGINA, vecchia)
        assertFalse(nuova.chiuso)
    }

    @Test
    fun confermaRicreataSoloSeCambiaLaDurata() {
        val stato = ShellState()
        val c = stato.snackbar(5)
        assertSame(c, stato.snackbar(5))
        assertEquals(8, stato.snackbar(8).undoSeconds)
    }
}
