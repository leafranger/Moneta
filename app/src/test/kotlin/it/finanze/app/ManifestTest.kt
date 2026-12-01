package it.finanze.app

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

// I dati finanziari non devono mai finire nel backup Android
@RunWith(AndroidJUnit4::class)
class ManifestTest {

    private val app = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun backupDisattivato() {
        assertTrue(app.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP == 0)
    }

    @Test
    fun nomeMoneta() {
        assertEquals("Moneta", app.applicationInfo.loadLabel(app.packageManager).toString())
    }

    @Test
    fun iconaPresente() {
        assertTrue(app.applicationInfo.icon != 0)
    }

    @Test
    fun pacchettoGiusto() {
        assertEquals("it.finanze.app", app.packageName)
    }
}
