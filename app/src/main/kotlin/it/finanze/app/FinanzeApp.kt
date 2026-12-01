package it.finanze.app

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Application: crea il grafo delle dipendenze e collega il blocco al ciclo di vita dell'app. */
class FinanzeApp : Application() {

    lateinit var container: AppContainer
        private set

    /** Scope dell'intera app, per lavori che non devono morire con una schermata (es. sync). */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)

        ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) = container.lock.onBackground()
            override fun onStart(owner: LifecycleOwner) = container.lock.onForeground()
        })

        // Quando l'app si blocca, il database si chiude e il token esce dalla memoria
        appScope.launch {
            container.lock.locked.collect { locked -> if (locked) container.onLocked() }
        }
    }
}
