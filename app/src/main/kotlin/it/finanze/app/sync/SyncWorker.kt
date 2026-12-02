package it.finanze.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import it.finanze.app.FinanzeApp
import java.util.concurrent.TimeUnit

/**
 * Sync periodica opportunistica (ogni 6 ore, solo su Wi-Fi): invio della coda e download se i dati
 * sono vecchi. Funziona solo se l'app è sbloccata: la chiave del database richiede impronta o PIN,
 * quindi da bloccata non fa nulla.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as FinanzeApp).container
        container.syncRunner()?.run(force = false)
        return Result.success()
    }

    companion object {
        const val NAME = "finanze_sync"

        /** Nome del lavoro delle versioni precedenti, che faceva solo il download. */
        private const val OLD_NAME = "finanze_pull"

        fun schedule(context: Context) {
            val work = WorkManager.getInstance(context)
            work.cancelUniqueWork(OLD_NAME)
            val request = PeriodicWorkRequestBuilder<SyncWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            work.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
