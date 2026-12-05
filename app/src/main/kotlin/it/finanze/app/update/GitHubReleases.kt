package it.finanze.app.update

import java.io.File
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Esito della lettura dell'elenco delle release. */
sealed interface FetchResult {
    data class Ok(val releases: List<AppRelease>, val rawJson: String, val tokenExpiry: LocalDate?) : FetchResult
    /** 401: token scaduto o revocato. */
    data object Unauthorized : FetchResult
    /** 403 o 404: il token non può leggere la repo, o la repo non è quella. */
    data object NotFound : FetchResult
    data object Offline : FetchResult
    data class Failed(val code: Int) : FetchResult
}

sealed interface DownloadResult {
    data class Ok(val file: File) : DownloadResult
    data class Failed(val reason: String) : DownloadResult
}

/** Da dove arrivano le release; nei test si sostituisce con un finto. */
interface ReleaseSource {
    suspend fun fetch(): FetchResult
    suspend fun download(asset: ApkAsset, dest: File, onProgress: (Float) -> Unit): DownloadResult
}

/**
 * Release della repo privata su GitHub, lette con un token di sola lettura. Il token va solo
 * nell'header: OkHttp lo toglie da solo quando il download viene rediretto su un altro host.
 */
class GitHubReleases(
    private val client: OkHttpClient,
    private val apiBase: HttpUrl,
    private val owner: String,
    private val repo: String,
    private val token: String,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ReleaseSource {

    private fun richiesta(path: String, accept: String): Request.Builder {
        val url = apiBase.newBuilder().addPathSegments("repos/$owner/$repo/$path").build()
        return Request.Builder().url(url)
            .header("Authorization", "Bearer $token")
            .header("Accept", accept)
            .header("X-GitHub-Api-Version", "2022-11-28")
    }

    override suspend fun fetch(): FetchResult = withContext(io) {
        val request = richiesta("releases", "application/vnd.github+json")
            .url(apiBase.newBuilder().addPathSegments("repos/$owner/$repo/releases").addQueryParameter("per_page", "30").build())
            .build()
        try {
            client.newCall(request).execute().use { risposta ->
                when (risposta.code) {
                    in 200..299 -> {
                        val testo = risposta.body?.string().orEmpty()
                        val elenco = try {
                            parseReleases(testo)
                        } catch (e: SerializationException) {
                            return@use FetchResult.Failed(risposta.code)
                        } catch (e: IllegalArgumentException) {
                            return@use FetchResult.Failed(risposta.code)
                        }
                        FetchResult.Ok(elenco, testo, scadenza(risposta.header(EXPIRY_HEADER)))
                    }
                    401 -> FetchResult.Unauthorized
                    403, 404 -> FetchResult.NotFound
                    else -> FetchResult.Failed(risposta.code)
                }
            }
        } catch (e: IOException) {
            FetchResult.Offline
        }
    }

    override suspend fun download(asset: ApkAsset, dest: File, onProgress: (Float) -> Unit): DownloadResult = withContext(io) {
        val request = richiesta("releases/assets/${asset.id}", "application/octet-stream").build()
        val esito = try {
            client.newCall(request).execute().use { risposta ->
                if (!risposta.isSuccessful) return@use DownloadResult.Failed("HTTP ${risposta.code}")
                val sorgente = risposta.body?.byteStream() ?: return@use DownloadResult.Failed("Risposta vuota")
                dest.parentFile?.mkdirs()
                var letti = 0L
                dest.outputStream().use { out ->
                    val blocco = ByteArray(64 * 1024)
                    while (true) {
                        val n = sorgente.read(blocco)
                        if (n < 0) break
                        out.write(blocco, 0, n)
                        letti += n
                        if (asset.size > 0) onProgress((letti.toFloat() / asset.size).coerceAtMost(1f))
                    }
                }
                if (letti != asset.size) DownloadResult.Failed("Scaricati $letti byte su ${asset.size}") else DownloadResult.Ok(dest)
            }
        } catch (e: IOException) {
            DownloadResult.Failed(e.message ?: "Errore di rete")
        }
        if (esito is DownloadResult.Failed) dest.delete()
        esito
    }

    private companion object {
        const val EXPIRY_HEADER = "github-authentication-token-expiration"

        /** "2027-12-04 10:00:00 UTC" → 2027-12-04; null se manca o non si legge. */
        fun scadenza(valore: String?): LocalDate? = valore?.let { runCatching { LocalDate.parse(it.trim().take(10)) }.getOrNull() }
    }
}
