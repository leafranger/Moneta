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
    fun importSenzaHashLoCalcola() = runBlocking {
        val info = store.import(bytes.inputStream(), null).getOrThrow()
        assertEquals(sha, info.sha256)
        assertEquals(info, store.installed())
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
    fun spostamentoFallitoTieneIlModelloDiPrima() = runBlocking {
        store.import(bytes.inputStream(), sha).getOrThrow()
        val other = ByteArray(100) { 7 }
        val otherSha = MessageDigest.getInstance("SHA-256").digest(other).joinToString("") { "%02x".format(it) }
        val failing = ModelStore(store.dirForTest(), OkHttpClient(), move = { from, to -> from.name != "import.part" && from.renameTo(to) })
        assertTrue(failing.import(other.inputStream(), otherSha).isFailure)
        val info = failing.installed()!!
        assertEquals(sha, info.sha256)
        assertArrayEquals(bytes, info.file.readBytes())
    }

    private fun ModelStore.dirForTest() = tmp.root.resolve("modello")

    private fun partFile() = tmp.root.resolve("modello/download.part")

    @Test
    fun parteGiaCompletaSiInstallaCon416() = runBlocking {
        partFile().writeBytes(bytes)
        server.enqueue(MockResponse().setResponseCode(416))
        server.start()
        val info = store.download(server.url("/m").toString(), sha) { _, _ -> }.getOrThrow()
        assertArrayEquals(bytes, info.file.readBytes())
        assertEquals("bytes=${bytes.size}-", server.takeRequest().getHeader("Range"))
    }

    @Test
    fun parteRovinataRipartedaZero() = runBlocking {
        partFile().writeBytes(ByteArray(bytes.size) { 1 })
        server.enqueue(MockResponse().setResponseCode(416))
        server.enqueue(MockResponse().setBody(Buffer().write(bytes)))
        server.start()
        val info = store.download(server.url("/m").toString(), sha) { _, _ -> }.getOrThrow()
        assertArrayEquals(bytes, info.file.readBytes())
        server.takeRequest()
        assertNull(server.takeRequest().getHeader("Range"))
    }

    @Test
    fun rangeDiversoDaQuelloChiestoRifiutato() = runBlocking {
        partFile().writeBytes(bytes.copyOf(1000))
        server.enqueue(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes 0-${bytes.size - 1}/${bytes.size}").setBody(Buffer().write(bytes)))
        server.start()
        assertTrue(store.download(server.url("/m").toString(), sha) { _, _ -> }.isFailure)
        assertTrue(!partFile().exists())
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
