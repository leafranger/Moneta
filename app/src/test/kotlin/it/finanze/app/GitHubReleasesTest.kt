package it.finanze.app

import it.finanze.app.update.ApkAsset
import it.finanze.app.update.DownloadResult
import it.finanze.app.update.FetchResult
import it.finanze.app.update.GitHubReleases
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class GitHubReleasesTest {

    private val api = MockWebServer()
    private val cdn = MockWebServer()
    private lateinit var dir: File

    @Before fun avvia() {
        api.start()
        cdn.start()
        dir = Files.createTempDirectory("updates").toFile()
    }

    @After fun ferma() {
        runCatching { api.shutdown() }
        runCatching { cdn.shutdown() }
        dir.deleteRecursively()
    }

    private fun client() = GitHubReleases(OkHttpClient(), api.url("/"), "leafranger", "Moneta", "tkn", Dispatchers.Unconfined)

    @Test fun elencoConScadenza() = runBlocking {
        api.enqueue(MockResponse().setBody(RELEASES_JSON).addHeader("github-authentication-token-expiration", "2027-12-04 10:00:00 UTC"))
        val esito = client().fetch() as FetchResult.Ok
        assertEquals(2, esito.releases.size)
        assertEquals(RELEASES_JSON, esito.rawJson)
        assertEquals(LocalDate.of(2027, 12, 4), esito.tokenExpiry)
        val richiesta = api.takeRequest()
        assertEquals("/repos/leafranger/Moneta/releases?per_page=30", richiesta.path)
        assertEquals("Bearer tkn", richiesta.getHeader("Authorization"))
        assertEquals("2022-11-28", richiesta.getHeader("X-GitHub-Api-Version"))
    }

    @Test fun senzaHeaderNienteScadenza() = runBlocking {
        api.enqueue(MockResponse().setBody(RELEASES_JSON))
        assertNull((client().fetch() as FetchResult.Ok).tokenExpiry)
    }

    @Test fun headerIlleggibileNienteScadenza() = runBlocking {
        api.enqueue(MockResponse().setBody(RELEASES_JSON).addHeader("github-authentication-token-expiration", "mai"))
        assertNull((client().fetch() as FetchResult.Ok).tokenExpiry)
    }

    @Test fun erroriDelServer() = runBlocking {
        api.enqueue(MockResponse().setResponseCode(401))
        assertEquals(FetchResult.Unauthorized, client().fetch())
        api.enqueue(MockResponse().setResponseCode(404))
        assertEquals(FetchResult.NotFound, client().fetch())
        api.enqueue(MockResponse().setResponseCode(403))
        assertEquals(FetchResult.NotFound, client().fetch())
        api.enqueue(MockResponse().setResponseCode(500))
        assertEquals(FetchResult.Failed(500), client().fetch())
    }

    @Test fun jsonIlleggibileEUnErrore() = runBlocking {
        api.enqueue(MockResponse().setBody("<html>"))
        assertEquals(FetchResult.Failed(200), client().fetch())
    }

    @Test fun offline() = runBlocking {
        val c = client()
        api.shutdown()
        assertEquals(FetchResult.Offline, c.fetch())
    }

    @Test fun downloadSegueIlRedirectSenzaToken() = runBlocking {
        api.enqueue(MockResponse().setResponseCode(302).addHeader("Location", cdn.url("/file.apk")))
        cdn.enqueue(MockResponse().setBody(Buffer().write(ByteArray(10) { it.toByte() })))
        val dest = File(dir, "moneta-0.3.1.apk")
        val avanzamento = mutableListOf<Float>()
        val esito = client().download(ApkAsset(11, "moneta-0.3.1.apk", 10), dest) { avanzamento += it }
        assertEquals(DownloadResult.Ok(dest), esito)
        assertEquals(10L, dest.length())
        assertEquals(1f, avanzamento.last())
        val aApi = api.takeRequest()
        assertEquals("/repos/leafranger/Moneta/releases/assets/11", aApi.path)
        assertEquals("application/octet-stream", aApi.getHeader("Accept"))
        assertEquals("Bearer tkn", aApi.getHeader("Authorization"))
        assertNull(cdn.takeRequest().getHeader("Authorization"))
    }

    @Test fun downloadCortoVieneScartato() = runBlocking {
        api.enqueue(MockResponse().setBody(Buffer().write(ByteArray(8))))
        val dest = File(dir, "moneta-0.3.1.apk")
        val esito = client().download(ApkAsset(11, "moneta-0.3.1.apk", 10), dest) {}
        assertTrue(esito is DownloadResult.Failed)
        assertFalse(dest.exists())
    }

    @Test fun downloadConErroreHttp() = runBlocking {
        api.enqueue(MockResponse().setResponseCode(404))
        val dest = File(dir, "moneta-0.3.1.apk")
        assertTrue(client().download(ApkAsset(11, "x.apk", 10), dest) {} is DownloadResult.Failed)
        assertFalse(dest.exists())
    }
}
