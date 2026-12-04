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

    @Test
    fun versione() {
        assertEquals("0.3.0", BuildConfig.VERSION_NAME)
        assertEquals(2, BuildConfig.VERSION_CODE)
    }

    @Test
    fun ilDebugNonInstalla() {
        assertFalse(BuildConfig.UPDATES_INSTALLABLE)
    }
}
