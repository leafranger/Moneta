package it.finanze.app.update

import it.finanze.app.BuildConfig
import it.finanze.app.prefs.UserPrefs
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Un controllo automatico al massimo ogni ora: all'apertura dell'app, senza tempestare GitHub. */
fun shouldAutoCheck(now: Long, lastCheck: Long): Boolean = now - lastCheck >= 3600

/** La versione da annunciare con l'avviso, o null: una volta per versione, mai con la pagina Aggiornamenti aperta. */
fun toastFor(available: SemVer?, alreadyShown: SemVer?, pageOpen: Boolean): SemVer? =
    available?.takeIf { !pageOpen && it != alreadyShown }

/** Legge le release e salva risposta, ora del controllo e scadenza del token per la pagina, il menu e l'avviso. */
class UpdateChecker(private val source: ReleaseSource, private val prefs: UserPrefs, private val clock: () -> Long) {

    suspend fun refresh(): FetchResult {
        val esito = source.fetch()
        if (esito is FetchResult.Ok) {
            prefs.releasesCache = esito.rawJson
            prefs.lastUpdateCheck = clock()
            esito.tokenExpiry?.let { prefs.githubTokenExpiry = it.toString() }
        }
        return esito
    }

    companion object {
        /** Un client per tutto il processo: niente pool di connessioni nuovo a ogni apertura della pagina. */
        private val http by lazy { OkHttpClient() }

        /** Le release di questa build, o null se la build non ha il token di GitHub. */
        fun buildSource(): ReleaseSource? = BuildConfig.GITHUB_TOKEN.takeIf { it.isNotBlank() }?.let {
            GitHubReleases(http, "https://api.github.com/".toHttpUrl(), BuildConfig.GITHUB_OWNER, BuildConfig.GITHUB_REPO, it)
        }
    }
}
