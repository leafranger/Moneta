package it.finanze.app

import it.finanze.app.draft.engine.ModelStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

// Modello sul telefono: si installa solo se l'hash torna, e un download interrotto riprende da dove era arrivato
class ModelStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val bytes = ByteArray(64 * 1024) { (it * 31 % 251).toByte() }
    private val sha = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    private lateinit var store: ModelStore
    private val server = MockWebServer()

    @Before fun apri() {
        store = ModelStore(tmp.newFolder("modello"), OkHttpClient())
    }

    @After fun chiudi() = server.shutdown()

    @Test
    fun hashSbagliatoRifiutato() = runBlocking {
        val r = store.import(bytes.inputStream(), "0".repeat(64))
        assertTrue(r.isFailure)
        assertNull(store.installed())
    }

    @Test
    fun importPoiDelete() = runBlocking {
        val info = store.import(bytes.inputStream(), sha.uppercase()).getOrThrow()
        assertEquals(bytes.size.toLong(), info.sizeBytes)
        assertEquals(sha, info.sha256)
        assertArrayEquals(bytes, info.file.readBytes())
        assertEquals(info, store.installed())
        store.delete()
        assertNull(store.installed())
    }

    @Test
    fun downloadRipreso() = runBlocking {
        val ranges = mutableListOf<String?>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val range = request.getHeader("Range")
                ranges += range
                if (range == null) {
                    // Primo tentativo: la connessione cade a metà del corpo
                    return MockResponse().setBody(Buffer().write(bytes)).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY)
                }
                val from = range.removePrefix("bytes=").removeSuffix("-").toInt()
                return MockResponse().setResponseCode(206)
                    .setHeader("Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
                    .setBody(Buffer().write(bytes, from, bytes.size - from))
            }
        }
        server.start()
        val url = server.url("/modello.litertlm").toString()

        assertTrue(store.download(url, sha) { _, _ -> }.isFailure)
        assertNull(store.installed())

        val progress = mutableListOf<Pair<Long, Long>>()
        val info = store.download(url, sha) { done, total -> progress += done to total }.getOrThrow()

        assertEquals(2, ranges.size)
        assertNull(ranges[0])
        val from = ranges[1]!!.removePrefix("bytes=").removeSuffix("-").toLong()
        assertTrue("riprende da un punto intermedio: $from", from > 0 && from < bytes.size)
        assertArrayEquals(bytes, info.file.readBytes())
        assertEquals(bytes.size.toLong() to bytes.size.toLong(), progress.last())
        assertNotNull(store.installed())
    }
}
