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
 * Sync periodica opportunistica (ogni 6 ore, solo su Wi-Fi). Funziona solo se l'app è sbloccata:
 * la chiave del database richiede impronta o PIN, quindi da bloccata non fa nulla.
 */
class PullWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as FinanzeApp).container
        container.pullSync()?.pull()
        return Result.success()
    }

    companion object {
        const val NAME = "finanze_pull"

        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<PullWorker>(6, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
