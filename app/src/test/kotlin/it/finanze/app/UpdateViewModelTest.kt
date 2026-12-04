package it.finanze.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.update.ApkAsset
import it.finanze.app.update.DownloadResult
import it.finanze.app.update.FetchResult
import it.finanze.app.update.ReleaseSource
import it.finanze.app.update.SemVer
import it.finanze.app.update.UpdateStatus
import it.finanze.app.update.UpdateViewModel
import it.finanze.app.update.cachedUpdate
import it.finanze.app.update.UpdateChecker
import it.finanze.app.update.hasInstallableUpdate
import it.finanze.app.update.parseReleases
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

// Pagina Aggiornamenti: controllo, cache per l'offline, download e installazione
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class UpdateViewModelTest {

    private class FakeSource : ReleaseSource {
        var fetchResult: FetchResult = FetchResult.Offline
        var downloadOk = true
        var chiamateFetch = 0
        override suspend fun fetch(): FetchResult { chiamateFetch++; return fetchResult }
        override suspend fun download(asset: ApkAsset, dest: File, onProgress: (Float) -> Unit): DownloadResult {
            if (!downloadOk) return DownloadResult.Failed("rete")
            dest.parentFile?.mkdirs()
            dest.writeBytes(ByteArray(4))
            onProgress(1f)
            return DownloadResult.Ok(dest)
        }
    }

    private val adesso = 1_796_047_500L
    private var oggi = LocalDate.of(2026, 12, 2)
    private lateinit var prefs: UserPrefs
    private lateinit var cache: File
    private val source = FakeSource()
    private val installati = mutableListOf<File>()
    private var installaErrore: Exception? = null

    @Before fun apri() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sp = context.getSharedPreferences("test_aggiornamenti", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = UserPrefs(sp)
        cache = File(context.cacheDir, "test_aggiornamenti").also { it.deleteRecursively() }
    }

    @After fun chiudi() {
        Dispatchers.resetMain()
        cache.deleteRecursively()
    }

    private fun ok(expiry: LocalDate? = null) = FetchResult.Ok(parseReleases(RELEASES_JSON), RELEASES_JSON, expiry)

    private fun vm(installed: String = "0.3.0", src: ReleaseSource? = source, installable: Boolean = true) = UpdateViewModel(
        source = src, prefs = prefs, installed = SemVer.parse(installed)!!, cacheDir = cache, installable = installable,
        installer = { f -> installaErrore?.let { throw it }; installati += f }, clock = { adesso }, today = { oggi }, io = Dispatchers.Unconfined,
    )

    @Test fun senzaTokenNonConfigurato() {
        prefs.releasesCache = RELEASES_JSON
        val ui = vm(src = null).ui.value
        assertEquals(UpdateStatus.NotConfigured, ui.status)
        assertEquals(2, ui.releases.size)
    }

    @Test fun trovaLaVersioneNuova() {
        source.fetchResult = ok()
        val ui = vm().ui.value
        assertEquals(SemVer(0, 3, 1), (ui.status as UpdateStatus.Available).release.version)
        assertEquals(RELEASES_JSON, prefs.releasesCache)
        assertEquals(adesso, prefs.lastUpdateCheck)
        assertEquals(adesso, ui.lastCheck)
        assertEquals(2, ui.releases.size)
    }

    @Test fun aggiornata() {
        source.fetchResult = ok()
        assertEquals(UpdateStatus.UpToDate, vm(installed = "0.3.1").ui.value.status)
    }

    @Test fun offlineTieneIlChangelog() {
        prefs.releasesCache = RELEASES_JSON
        source.fetchResult = FetchResult.Offline
        val ui = vm().ui.value
        assertEquals(UpdateStatus.Error("Sei offline: riprova quando sei connesso"), ui.status)
        assertEquals(2, ui.releases.size)
        assertNull(ui.lastCheck)
    }

    @Test fun tokenScadutoONonValido() {
        source.fetchResult = FetchResult.Unauthorized
        assertEquals(
            UpdateStatus.Error("Il token di GitHub è scaduto o revocato: serve una versione nuova con un token valido"),
            vm().ui.value.status,
        )
        source.fetchResult = FetchResult.NotFound
        assertEquals(UpdateStatus.Error("Il token non può leggere la repo Moneta"), vm().ui.value.status)
        source.fetchResult = FetchResult.Failed(502)
        assertEquals(UpdateStatus.Error("GitHub non risponde (errore 502)"), vm().ui.value.status)
    }

    @Test fun avvisoScadenza() {
        source.fetchResult = ok(expiry = LocalDate.of(2027, 1, 1))
        var ui = vm().ui.value
        assertEquals(LocalDate.of(2027, 1, 1), ui.tokenExpiry)
        assertTrue(ui.expiryWarning)
        oggi = LocalDate.of(2026, 12, 1)
        assertFalse(vm().ui.value.expiryWarning)
    }

    @Test fun senzaScadenzaNessunAvviso() {
        source.fetchResult = ok(expiry = null)
        val ui = vm().ui.value
        assertNull(ui.tokenExpiry)
        assertFalse(ui.expiryWarning)
    }

    @Test fun laScadenzaResta() {
        source.fetchResult = ok(expiry = LocalDate.of(2027, 1, 1))
        vm()
        source.fetchResult = FetchResult.Offline
        assertEquals(LocalDate.of(2027, 1, 1), vm().ui.value.tokenExpiry)
    }

    @Test fun downloadPoiInstalla() {
        source.fetchResult = ok()
        val vm = vm()
        vm.download()
        val pronto = vm.ui.value.status as UpdateStatus.Ready
        assertEquals("moneta-0.3.1.apk", pronto.apk.name)
        assertTrue(pronto.apk.exists())
        vm.install()
        assertEquals(listOf(pronto.apk), installati)
    }

    @Test fun downloadCancellaIVecchi() {
        source.fetchResult = ok()
        val vecchio = File(cache, "updates/moneta-0.2.0.apk").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        vm().download()
        assertFalse(vecchio.exists())
    }

    @Test fun downloadFallito() {
        source.fetchResult = ok()
        source.downloadOk = false
        val vm = vm()
        vm.download()
        assertEquals("Download interrotto: riprova", (vm.ui.value.status as UpdateStatus.Error).message)
        vm.install()
        assertTrue(installati.isEmpty())
    }

    @Test fun installazioneFallitaNonChiudeLApp() {
        source.fetchResult = ok()
        val vm = vm()
        vm.download()
        installaErrore = java.io.IOException("disco pieno")
        vm.install()
        assertEquals(UpdateStatus.Error("Installazione non riuscita: riprova", nuovaRelease()), vm.ui.value.status)
    }

    @Test fun riprovaDopoDownloadFallito() {
        source.fetchResult = ok()
        source.downloadOk = false
        val vm = vm()
        vm.download()
        assertEquals(SemVer(0, 3, 1), (vm.ui.value.status as UpdateStatus.Error).retry?.version)
        source.downloadOk = true
        vm.download()
        assertTrue(vm.ui.value.status is UpdateStatus.Ready)
    }

    @Test fun ilControlloCancellaGliApkVecchi() {
        val vecchio = File(cache, "updates/moneta-0.3.0.apk").also { it.parentFile!!.mkdirs(); it.writeText("x") }
        source.fetchResult = ok()
        vm(installed = "0.3.1")
        assertFalse(vecchio.exists())
    }

    @Test fun debugNonInstalla() {
        source.fetchResult = ok()
        val vm = vm(installable = false)
        assertFalse(vm.ui.value.canInstall)
        vm.download()
        vm.install()
        assertTrue(installati.isEmpty())
    }

    @Test fun controllaAncheDopoUnControlloPassato() {
        prefs.lastUpdateCheck = adesso - 3600
        source.fetchResult = ok()
        assertTrue(vm().ui.value.status is UpdateStatus.Available)
    }

    @Test fun ricontrolla() {
        source.fetchResult = FetchResult.Offline
        val vm = vm()
        source.fetchResult = ok()
        vm.check()
        assertTrue(vm.ui.value.status is UpdateStatus.Available)
        assertEquals(2, source.chiamateFetch)
    }

    private fun nuovaRelease() = parseReleases(RELEASES_JSON).first()

    @Test fun ilControlloInBackgroundSalvaLaCache() = kotlinx.coroutines.runBlocking {
        source.fetchResult = ok(expiry = LocalDate.of(2027, 1, 1))
        val esito = UpdateChecker(source, prefs) { adesso }.refresh()
        assertTrue(esito is FetchResult.Ok)
        assertEquals(RELEASES_JSON, prefs.releasesCache)
        assertEquals(adesso, prefs.lastUpdateCheck)
        assertEquals("2027-01-01", prefs.githubTokenExpiry)
        source.fetchResult = FetchResult.Offline
        UpdateChecker(source, prefs) { adesso + 10 }.refresh()
        assertEquals(adesso, prefs.lastUpdateCheck)
    }

    @Test fun pallinoSoloDoveSiInstalla() {
        prefs.releasesCache = RELEASES_JSON
        assertTrue(hasInstallableUpdate(prefs, SemVer(0, 3, 0), installable = true))
        assertFalse(hasInstallableUpdate(prefs, SemVer(0, 3, 0), installable = false))
        assertFalse(hasInstallableUpdate(prefs, SemVer(0, 3, 1), installable = true))
    }

    @Test fun aggiornamentoInCache() {
        assertNull(cachedUpdate(prefs, SemVer(0, 3, 0)))
        prefs.releasesCache = RELEASES_JSON
        assertEquals(SemVer(0, 3, 1), cachedUpdate(prefs, SemVer(0, 3, 0))?.version)
        assertNull(cachedUpdate(prefs, SemVer(0, 3, 1)))
        prefs.releasesCache = "non json"
        assertNull(cachedUpdate(prefs, SemVer(0, 3, 0)))
    }
}
