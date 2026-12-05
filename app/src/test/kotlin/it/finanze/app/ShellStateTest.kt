package it.finanze.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.SessionHooks
import it.finanze.app.ui.components.TxKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import it.finanze.app.ui.draft.DraftStart
import it.finanze.app.ui.shell.Overlay
import it.finanze.app.ui.shell.ShellState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
    fun overlayEditNuovoViewModelAOgniApertura() {
        val stato = ShellState()
        val prima = Overlay.Edit("a")
        val seconda = Overlay.Edit("a")
        // Come Settings: due aperture della stessa transazione sono pagine diverse
        assertNotEquals(prima, seconda)
        val vm = sonda(stato.storeFor(ShellState.PAGINA, prima))
        val nuovo = sonda(stato.storeFor(ShellState.PAGINA, seconda))
        assertTrue(vm.chiuso)
        assertNotSame(vm, nuovo)
        assertEquals("a", seconda.localId)
    }

    @Test
    fun puntoSicuro() {
        val stato = ShellState()
        assertTrue(stato.atSafePoint)
        stato.overlay = Overlay.Settings()
        assertTrue(stato.atSafePoint)
        stato.overlay = Overlay.ComingSoon
        assertTrue(stato.atSafePoint)
        stato.overlay = Overlay.Amount(null, TxKind.EXPENSE)
        assertFalse(stato.atSafePoint)
        stato.overlay = Overlay.Edit("a")
        assertFalse(stato.atSafePoint)
        stato.overlay = Overlay.Conflict("a")
        assertFalse(stato.atSafePoint)
        stato.overlay = Overlay.Gallery(listOf("pictures/1.jpg"), 0)
        assertTrue(stato.atSafePoint)
    }

    @Test
    fun confermaRicreataSoloSeCambiaLaDurata() {
        val stato = ShellState()
        val c = stato.snackbar(5)
        assertSame(c, stato.snackbar(5))
        assertEquals(8, stato.snackbar(8).undoSeconds)
    }

    @Test
    fun alBloccoGliArchiviSiSvuotanoPrimaDellaChiusura() = runBlocking {
        val hooks = SessionHooks(Dispatchers.Unconfined)
        val stato = ShellState(hooks)
        val sessione = sonda(stato.storeFor(ShellState.SESSIONE, Any()))
        val pagina = sonda(stato.storeFor(ShellState.PAGINA, Any()))
        stato.overlay = Overlay.Amount(null, TxKind.EXPENSE)
        // Come AppContainer.lockAndClose: prima le azioni del blocco, poi la chiusura del database
        val ordine = mutableListOf<String>()
        hooks.add { ordine += if (sessione.chiuso && pagina.chiuso) "vm chiusi" else "vm vivi" }
        hooks.beforeClose()
        ordine += "db chiuso"
        assertEquals(listOf("vm chiusi", "db chiuso"), ordine)
        assertNull(stato.overlay)
    }

    @Test
    fun archivioSvuotatoDalBloccoSiSvuotaAncheAllUscita() {
        val stato = ShellState()
        val chiave = Any()
        val store = stato.storeFor(ShellState.SESSIONE, chiave)
        stato.closeSession()
        // Un ViewModel creato nell'archivio orfano prima che Compose smonti la shell
        val tardivo = sonda(store)
        stato.release(ShellState.SESSIONE, chiave, store)
        assertTrue(tardivo.chiuso)
    }

    @Test
    fun laShellChiusaNonAscoltaPiuIlBlocco() = runBlocking {
        val hooks = SessionHooks(Dispatchers.Unconfined)
        val stato = ShellState(hooks)
        val activity = ViewModelStore()
        ViewModelProvider.create(activity, viewModelFactory { initializer { stato } })[ShellState::class]
        activity.clear()
        stato.overlay = Overlay.Amount(null, TxKind.EXPENSE)
        hooks.beforeClose()
        // Nessuna azione registrata: la shell chiusa non viene più toccata
        assertTrue(stato.overlay != null)
    }

    @Test
    fun draftNonEPuntoSicuro() {
        val stato = ShellState()
        assertTrue(stato.atSafePoint)
        stato.overlay = Overlay.Draft(DraftStart(photo = null, phrase = "Spritz con Nicola"))
        assertFalse(stato.atSafePoint)
    }

    @Test
    fun ilBloccoSvuotaLaBozzaAperta() = runBlocking {
        val hooks = SessionHooks(Dispatchers.Unconfined)
        val stato = ShellState(hooks)
        val chiave = Any()
        // Il ViewModel della bozza sta nell'archivio della pagina, come ogni altra pagina
        val store = stato.storeFor(ShellState.PAGINA, chiave)
        val vm = sonda(store)
        stato.overlay = Overlay.Draft(DraftStart(null, "Pizza"))
        hooks.beforeClose()
        assertTrue(vm.chiuso)
        assertNull(stato.overlay)
    }
}
