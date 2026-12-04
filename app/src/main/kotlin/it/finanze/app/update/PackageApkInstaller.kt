package it.finanze.app.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.io.File

/**
 * Installa l'APK scaricato con PackageInstaller. La prima volta Android deve permettere a Moneta di
 * installare app: si apre l'impostazione giusta e, tornati nell'app, si tocca di nuovo "Installa".
 */
class PackageApkInstaller(private val context: Context) : ApkInstall {

    /** Moneta ha già il permesso di installare app. */
    fun canInstall(): Boolean = context.packageManager.canRequestPackageInstalls()

    override fun install(apk: File) {
        if (!canInstall()) {
            val impostazione = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(impostazione)
            return
        }
        val installer = context.packageManager.packageInstaller
        val parametri = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
        }
        val id = installer.createSession(parametri)
        installer.openSession(id).use { sessione ->
            try {
            apk.inputStream().use { input ->
                sessione.openWrite("moneta.apk", 0, apk.length()).use { out ->
                    input.copyTo(out)
                    sessione.fsync(out)
                }
            }
            val esito = Intent(context, InstallResultReceiver::class.java)
            // Mutabile: il sistema aggiunge stato e richiesta di conferma; l'intent è esplicito
            val pending = PendingIntent.getBroadcast(context, id, esito, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
            sessione.commit(pending.intentSender)
            } catch (e: Exception) {
                // Niente sessioni orfane: chi chiama mostra l'errore
                sessione.abandon()
                throw e
            }
        }
    }
}

/** Riceve l'esito dell'installazione: mostra la conferma di Android o un errore. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val conferma = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                context.startActivity(conferma.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, "Installazione non riuscita", Toast.LENGTH_LONG).show()
        }
    }
}
