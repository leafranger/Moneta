package it.finanze.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.finanze.app.data.local.FinanzeDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.withTimeoutOrNull

/** Tempo massimo per fermare le coroutine di un ViewModel alla fine di un test. */
private const val ATTESA_CHIUSURA_MS = 5_000L

/**
 * Fine di un test con ViewModel e database in memoria, in quest'ordine: ferma le coroutine di
 * ogni ViewModel e aspetta che finiscano (al massimo 5 s ciascuno), poi chiude il database, poi
 * ripristina Main. Chiudere prima il database lascerebbe query di Room a metà sui loro thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun chiudiViewModelEDatabase(vms: Collection<ViewModel>, db: FinanzeDatabase) {
    try {
        runBlocking {
            vms.forEach { vm ->
                val job = vm.viewModelScope.coroutineContext[Job] ?: return@forEach
                withTimeoutOrNull(ATTESA_CHIUSURA_MS) { job.cancelAndJoin() }
            }
        }
        db.close()
    } finally {
        Dispatchers.resetMain()
    }
}
