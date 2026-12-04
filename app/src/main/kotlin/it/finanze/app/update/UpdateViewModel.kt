package it.finanze.app.update

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.AppContainer
import it.finanze.app.BuildConfig
import it.finanze.app.prefs.UserPrefs
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

sealed interface UpdateStatus {
    /** Build senza token di GitHub. */
    data object NotConfigured : UpdateStatus
    data object Checking : UpdateStatus
    data object UpToDate : UpdateStatus
    data class Available(val release: AppRelease) : UpdateStatus
    data class Downloading(val release: AppRelease, val progress: Float) : UpdateStatus
    data class Ready(val release: AppRelease, val apk: File) : UpdateStatus
    /** [retry]: la release da riscaricare o reinstallare con "Riprova", se l'errore viene da lì. */
    data class Error(val message: String, val retry: AppRelease? = null) : UpdateStatus
}

data class UpdateUi(
    val installed: SemVer,
    val releases: List<AppRelease>,
    val status: UpdateStatus,
    /** Ultimo controllo riuscito (secondi epoch), null se mai. */
    val lastCheck: Long?,
    val tokenExpiry: LocalDate?,
    /** Mancano 30 giorni o meno alla scadenza del token. */
    val expiryWarning: Boolean,
    /** False nella build di debug: installerebbe l'app di release accanto. */
    val canInstall: Boolean,
)

/** Chi installa l'APK scaricato (PackageInstaller sul telefono, un finto nei test). */
fun interface ApkInstall {
    fun install(apk: File)
}

/** La versione di questa build. */
fun installedVersion(): SemVer = SemVer.parse(BuildConfig.VERSION_NAME) ?: SemVer(0, 0, 0)

/** Pallino "nuova" nel menu: c'è una versione più nuova e questa build la può installare (non la debug). */
fun hasInstallableUpdate(prefs: UserPrefs, installed: SemVer, installable: Boolean): Boolean =
    installable && cachedUpdate(prefs, installed) != null

/** La versione più nuova di [installed] nell'ultima risposta salvata, o null (anche se la cache non si legge). */
fun cachedUpdate(prefs: UserPrefs, installed: SemVer): AppRelease? =
    prefs.releasesCache?.let { runCatching { newerThan(installed, parseReleases(it)) }.getOrNull() }

/** Pagina Aggiornamenti: controlla all'apertura, scarica l'APK nella cache e lo passa all'installatore. */
class UpdateViewModel(
    private val source: ReleaseSource?,
    private val prefs: UserPrefs,
    installed: SemVer,
    cacheDir: File,
    installable: Boolean,
    private val installer: ApkInstall,
    private val clock: () -> Long,
    private val today: () -> LocalDate,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {

    private val dir = File(cacheDir, "updates")
    private var controllo: Job? = null

    private val _ui = MutableStateFlow(
        UpdateUi(
            installed = installed,
            releases = prefs.releasesCache?.let { runCatching { parseReleases(it) }.getOrNull() }.orEmpty(),
            status = if (source == null) UpdateStatus.NotConfigured else UpdateStatus.Checking,
            lastCheck = prefs.lastUpdateCheck.takeIf { it > 0 },
            tokenExpiry = null,
            expiryWarning = false,
            canInstall = installable,
        ).conScadenza(prefs.githubTokenExpiry?.let { runCatching { LocalDate.parse(it) }.getOrNull() }),
    )
    val ui: StateFlow<UpdateUi> = _ui.asStateFlow()

    init {
        check()
    }

    private fun UpdateUi.conScadenza(scadenza: LocalDate?): UpdateUi =
        copy(tokenExpiry = scadenza, expiryWarning = scadenza != null && !today().isBefore(scadenza.minusDays(30)))

    fun check() {
        val src = source ?: return
        // Un controllo alla volta, e mai durante un download
        val stato = _ui.value.status
        if (controllo?.isActive == true || stato is UpdateStatus.Downloading) return
        // L'APK di un aggiornamento già installato (o abbandonato) non serve più
        if (stato !is UpdateStatus.Ready) cancellaApk()
        _ui.update { it.copy(status = UpdateStatus.Checking) }
        controllo = viewModelScope.launch {
            when (val esito = src.fetch()) {
                is FetchResult.Ok -> {
                    val adesso = clock()
                    prefs.releasesCache = esito.rawJson
                    prefs.lastUpdateCheck = adesso
                    esito.tokenExpiry?.let { prefs.githubTokenExpiry = it.toString() }
                    _ui.update { ui ->
                        val nuova = newerThan(ui.installed, esito.releases)
                        ui.copy(
                            releases = esito.releases,
                            lastCheck = adesso,
                            status = nuova?.let { UpdateStatus.Available(it) } ?: UpdateStatus.UpToDate,
                        ).conScadenza(esito.tokenExpiry ?: ui.tokenExpiry)
                    }
                }
                else -> _ui.update { it.copy(status = UpdateStatus.Error(messaggio(esito))) }
            }
        }
    }

    fun download() {
        val src = source ?: return
        val release = when (val s = _ui.value.status) {
            is UpdateStatus.Available -> s.release
            is UpdateStatus.Error -> s.retry
            else -> null
        } ?: return
        val apk = release.apk ?: return
        if (!_ui.value.canInstall) return
        _ui.update { it.copy(status = UpdateStatus.Downloading(release, 0f)) }
        viewModelScope.launch {
            cancellaApk()
            val dest = File(dir, "moneta-${release.version}.apk")
            var ultimo = -1
            val esito = src.download(apk, dest) { p ->
                // Al massimo cento aggiornamenti dello stato
                val percento = (p * 100).toInt()
                if (percento != ultimo) {
                    ultimo = percento
                    _ui.update { it.copy(status = UpdateStatus.Downloading(release, p)) }
                }
            }
            _ui.update {
                it.copy(
                    status = when (esito) {
                        is DownloadResult.Ok -> UpdateStatus.Ready(release, esito.file)
                        is DownloadResult.Failed -> UpdateStatus.Error("Download interrotto: riprova", release)
                    },
                )
            }
        }
    }

    fun install() {
        val pronto = _ui.value.status as? UpdateStatus.Ready ?: return
        if (!_ui.value.canInstall) return
        // Copia dell'APK nella sessione: fuori dal thread principale, e un errore non chiude l'app
        viewModelScope.launch {
            val esito = withContext(io) { runCatching { installer.install(pronto.apk) } }
            if (esito.isFailure) _ui.update { it.copy(status = UpdateStatus.Error("Installazione non riuscita: riprova", pronto.release)) }
        }
    }

    private fun cancellaApk() {
        dir.listFiles { f -> f.name.startsWith("moneta-") && f.name.endsWith(".apk") }?.forEach { it.delete() }
    }

    private fun messaggio(esito: FetchResult): String = when (esito) {
        FetchResult.Offline -> "Sei offline: riprova quando sei connesso"
        FetchResult.Unauthorized -> "Il token di GitHub è scaduto o revocato: serve una versione nuova con un token valido"
        FetchResult.NotFound -> "Il token non può leggere la repo Moneta"
        is FetchResult.Failed -> "GitHub non risponde (errore ${esito.code})"
        is FetchResult.Ok -> ""
    }

    companion object {
        fun factory(container: AppContainer, cacheDir: File, installer: ApkInstall): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val token = BuildConfig.GITHUB_TOKEN
                UpdateViewModel(
                    source = token.takeIf { it.isNotBlank() }?.let {
                        GitHubReleases(OkHttpClient(), "https://api.github.com/".toHttpUrl(), BuildConfig.GITHUB_OWNER, BuildConfig.GITHUB_REPO, it)
                    },
                    prefs = container.prefs,
                    installed = installedVersion(),
                    cacheDir = cacheDir,
                    installable = BuildConfig.UPDATES_INSTALLABLE,
                    installer = installer,
                    clock = { System.currentTimeMillis() / 1000 },
                    today = { LocalDate.now() },
                )
            }
        }
    }
}
