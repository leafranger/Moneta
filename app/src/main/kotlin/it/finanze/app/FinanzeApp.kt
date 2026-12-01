package it.finanze.app

import android.app.Application
import android.util.Log
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Application: crea il grafo delle dipendenze e chiude i dati quando l'app si blocca. */
class FinanzeApp : Application() {

    lateinit var container: AppContainer
        private set

    /**
     * Scope dell'intera app, per lavori che non devono morire con una schermata (es. sync).
     * Un errore imprevisto viene registrato senza far chiudere l'app; il messaggio non contiene segreti.
     */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> Log.e("Finanze", "Errore in background: ${e.javaClass.simpleName}") },
    )

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this, appScope)

        // Quando l'app si blocca: stop delle sync, poi chiusura del database e token fuori dalla memoria
        appScope.launch {
            container.lock.locked.collect { locked -> if (locked) container.lockAndClose() }
        }
    }
}
