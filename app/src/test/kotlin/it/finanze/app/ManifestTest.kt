package it.finanze.app

import android.app.Application
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import it.finanze.app.update.SemVer
import org.junit.runner.RunWith

// I dati finanziari non devono mai finire nel backup Android. I test girano sulla variante debug.
@RunWith(AndroidJUnit4::class)
class ManifestTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun backupDisattivato() {
        assertTrue(app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP == 0)
    }

    // La build di sviluppo è un'app separata da quella delle release
    @Test
    fun nomeMoneta() {
        assertEquals("Moneta Debug", app.applicationInfo.loadLabel(app.packageManager).toString())
    }

    @Test
    fun iconaPresente() {
        assertTrue(app.applicationInfo.icon != 0)
    }

    @Test
    fun pacchettoGiusto() {
        assertEquals("it.finanze.app.debug", app.packageName)
    }

    @Test
    fun puoChiedereDiInstallare() {
        val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue("android.permission.REQUEST_INSTALL_PACKAGES" in info.requestedPermissions!!)
    }

    // Formato e minimo, non il valore: il test non deve cambiare a ogni rilascio
    @Test
    fun versione() {
        assertTrue(SemVer.parse(BuildConfig.VERSION_NAME) != null)
        assertTrue(BuildConfig.VERSION_CODE >= 2)
    }

    // ML Kit porta con sé l'invio di statistiche a Google: senza il backend registrato non parte nulla
    @Test
    fun nessunInvioDiStatisticheAGoogle() {
        val service = android.content.ComponentName(app, "com.google.android.datatransport.runtime.backends.TransportBackendDiscovery")
        val meta = app.packageManager.getServiceInfo(service, PackageManager.GET_META_DATA).metaData
        assertTrue(meta == null || meta.keySet().none { it.startsWith("backend:") })
    }

    @Test
    fun ilDebugNonInstalla() {
        assertFalse(BuildConfig.UPDATES_INSTALLABLE)
    }
}
