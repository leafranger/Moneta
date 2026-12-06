package it.finanze.app

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.data.local.CachedImageEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.data.local.PictureRef
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.images.ImageCrypto
import it.finanze.app.images.ImageRemote
import it.finanze.app.images.ImageRound
import it.finanze.app.images.ImageStore
import it.finanze.app.images.ImageSync
import it.finanze.app.security.SecretCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.session.SessionApi
import it.finanze.app.session.SessionData
import it.finanze.app.session.SessionManager
import it.finanze.app.session.SessionStatus
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.CustomIconDto
import it.finanze.ezb.dto.CustomIconListDto
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TokenRefreshDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException

// Giro delle immagini: icone e foto scaricate una alla volta, token derivati solo in memoria, pulizia
@RunWith(AndroidJUnit4::class)
class ImageSyncTest {

    @get:Rule val tmp = TemporaryFolder()

    private val ora = 1_796_047_500L
    private val giorno = 86_400L

    private lateinit var db: FinanzeDatabase
    private lateinit var dir: File
    private lateinit var store: ImageStore
    private val remote = FakeRemote()

    private object XorCipher : SecretCipher {
        override fun encrypt(plain: ByteArray) = ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        override fun decrypt(blob: ByteArray) = encrypt(blob)
    }

    private object NoApi : SessionApi {
        override suspend fun login(loginName: String, password: String): AuthResponseDto = error("non usato")
        override suspend fun twoFactor(tempToken: String, passcode: String): AuthResponseDto = error("non usato")
        override suspend fun recovery(tempToken: String, recoveryCode: String): AuthResponseDto = error("non usato")
        override suspend fun refresh(token: String): TokenRefreshDto = error("non usato")
        override suspend fun revoke(token: String, tokenId: String) = error("non usato")
        override suspend fun logout(token: String) = error("non usato")
    }

    private class FakeRemote : ImageRemote {
        val calls = mutableListOf<String>()
        var icons = listOf<CustomIconDto>()
        var iconsError: Exception? = null
        var onIcons: () -> Unit = {}
        var transactionError: Exception? = null
        val downloadErrors = ArrayDeque<Exception>()
        var onDownload: suspend (Int) -> Unit = {}
        private var emessi = 0

        override suspend fun customIcons(token: String): CustomIconListDto {
            calls += "icons:$token"
            onIcons()
            iconsError?.let { throw it }
            return CustomIconListDto(icons, expiresAt = 0)
        }

        // Ogni risposta porta un token .p nuovo nell'URL firmato della prima foto
        override suspend fun transaction(token: String, remoteId: String): TransactionDto {
            calls += "tx:$token:$remoteId"
            transactionError?.let { throw it }
            emessi++
            return TransactionDto(
                id = remoteId, type = TxType.EXPENSE, time = 1, sourceAccountId = "1", sourceAmount = 1,
                pictures = listOf(PictureDto("99", "https://altro/pictures/99.jpg?token=p$emessi")),
            )
        }

        override suspend fun download(path: String, signedToken: String): ByteArray {
            calls += "dl:$path:$signedToken"
            onDownload(calls.count { it.startsWith("dl:") })
            downloadErrors.removeFirstOrNull()?.let { throw it }
            return "img:$path".toByteArray()
        }

        fun count(prefix: String) = calls.count { it.startsWith(prefix) }
    }

    @Before
    fun apri() {
        db = FinanzeDatabase.create(ApplicationProvider.getApplicationContext(), passphrase = null)
        dir = File(tmp.root, "immagini")
        store = ImageStore(dir).apply { open(ImageCrypto(ByteArray(32) { 3 })) }
    }

    @After
    fun chiudi() = db.close()

    private fun sessioni(conSessione: Boolean = true): SessionManager {
        val secrets = SecretStore(tmp.newFolder(), XorCipher)
        if (conSessione) {
            secrets.saveSession(Json.encodeToString(SessionData.serializer(), SessionData("sess", ora, "mirko", "Mirko")))
        }
        return SessionManager(secrets, NoApi, { ora }) { null }.apply { onUnlocked() }
    }

    private fun sync(sessions: SessionManager = sessioni()) =
        ImageSync({ db }, store, remote, sessions, { ora }, { 60 })

    private suspend fun conFoto(id: String, giorni: Int, vararg foto: String) {
        db.transactionDao().insertLocal(
            TransactionEntity(
                localId = "L$id", remoteId = id, type = 3, categoryId = "1", time = ora - giorni * giorno, utcOffset = 60,
                sourceAccountId = "1", destinationAccountId = null, sourceAmount = 100, destinationAmount = null,
                hideAmount = false, tagIds = "", comment = "", syncStatus = SyncStatus.SYNCED, baseHash = null,
                localUpdatedAt = 0,
                pictures = Json.encodeToString(
                    ListSerializer(PictureDto.serializer()),
                    foto.map { PictureDto(it, "http://server/pictures/$it.jpg") },
                ),
            ),
        )
    }

    private fun icona(id: String) = CustomIconDto(id, 0, "https://server/icons/$id.png?token=i$id")

    private fun file() = dir.walkTopDown().filter { it.isFile }.map { it.relativeTo(dir).invariantSeparatorsPath }.toSet()

    private suspend fun righe() =
        (db.cachedImageDao().all(ImageKind.PICTURE) + db.cachedImageDao().all(ImageKind.ICON)).map { it.path }.toSet()

    @Test
    fun senzaSessione() = runBlocking {
        conFoto("1", 1, "a")
        assertEquals(ImageRound.NoSession, sync(sessioni(conSessione = false)).run())
        assertEquals(emptyList<String>(), remote.calls)
    }

    @Test
    fun scaricaIconeEFotoNellaFinestra() = runBlocking {
        remote.icons = listOf(icona("1"), icona("2"))
        conFoto("10", 5, "a", "b")
        conFoto("11", 30, "c")
        conFoto("12", 100, "vecchia")

        assertEquals(ImageRound.Done(downloaded = 5, removed = 0), sync().run())

        val attesi = setOf("icons/1.png", "icons/2.png", "pictures/a.jpg", "pictures/b.jpg", "pictures/c.jpg")
        assertEquals(attesi, file())
        assertEquals(attesi, righe())
        assertArrayEquals("img:pictures/a.jpg".toByteArray(), store.read("pictures/a.jpg"))
        assertTrue("dl:icons/1.png:i1" in remote.calls)
        // Un solo token .p per tutto il giro
        assertEquals(1, remote.count("tx:"))
        assertEquals(3, remote.calls.count { it.startsWith("dl:pictures/") && it.endsWith(":p1") })
        val riga = db.cachedImageDao().all(ImageKind.PICTURE).single { it.path == "pictures/c.jpg" }
        assertEquals(CachedImageEntity("pictures/c.jpg", ImageKind.PICTURE, "11", ora - 30 * giorno, 18, ora), riga)

        // Il giro dopo non riscarica nulla
        remote.calls.clear()
        assertEquals(ImageRound.Done(0, 0), sync().run())
        assertEquals(listOf("icons:sess"), remote.calls)
    }

    @Test
    fun tokenFotoScaduto() = runBlocking {
        conFoto("10", 5, "a")
        remote.downloadErrors += EzbException.Unauthorized(202003)
        val sessions = sessioni()

        assertEquals(ImageRound.Done(1, 0), sync(sessions).run())

        assertEquals(2, remote.count("tx:"))
        assertTrue("dl:pictures/a.jpg:p2" in remote.calls)
        assertEquals(setOf("pictures/a.jpg"), file())
        assertTrue(sessions.status.value is SessionStatus.Valid)
    }

    @Test
    fun sessioneRifiutata() = runBlocking {
        conFoto("10", 5, "a")
        remote.iconsError = EzbException.Unauthorized(202002)
        val sessions = sessioni()

        assertEquals(ImageRound.SessionExpired, sync(sessions).run())

        assertEquals(SessionStatus.Expired, sessions.status.value)
        assertEquals(0, remote.count("dl:"))
    }

    @Test
    fun rifiutoDiUnTokenGiaSostituitoNonChiudeLaSessione() = runBlocking {
        val secrets = SecretStore(tmp.newFolder(), XorCipher)
        fun salva(token: String) =
            secrets.saveSession(Json.encodeToString(SessionData.serializer(), SessionData(token, ora, "mirko", "Mirko")))
        salva("vecchio")
        val sessions = SessionManager(secrets, NoApi, { ora }) { null }.apply { onUnlocked() }
        // Mentre il giro è in corso un rinnovo concorrente mette un token nuovo; il server rifiuta quello vecchio
        remote.iconsError = EzbException.Unauthorized(202002)
        remote.onIcons = { salva("nuovo"); sessions.onUnlocked() }

        assertEquals(ImageRound.SessionExpired, sync(sessions).run())

        assertTrue(sessions.status.value is SessionStatus.Valid)
        assertEquals("nuovo", sessions.token())
    }

    @Test
    fun tokenFotoNonSiPerdeSeIlRinnovoFallisce() = runBlocking {
        conFoto("10", 5, "a", "b")
        // Il primo download è rifiutato (202003) e la richiesta del token nuovo fallisce: il token buono non si perde
        remote.downloadErrors += EzbException.Unauthorized(202003)
        remote.onDownload = { n -> if (n == 1) remote.transactionError = EzbException.Api(1, "x", 500) }

        sync().run()

        // Il secondo download usa ancora p1, non un token nullo
        assertTrue("dl:pictures/b.jpg:p1" in remote.calls)
    }

    @Test
    fun erroreLocaleDiventaUnEsito() = runBlocking {
        conFoto("10", 5, "a")
        store.close()

        assertEquals(ImageRound.LocalError, sync().run())
    }

    @Test
    fun senzaRete() = runBlocking {
        remote.icons = listOf(icona("1"))
        conFoto("10", 5, "a", "b")
        // L'icona si scarica, poi la rete cade: quello già scaricato resta
        remote.onDownload = { n -> if (n == 2) throw EzbException.Network(IOException("giù")) }

        assertEquals(ImageRound.Offline, sync().run())

        assertEquals(setOf("icons/1.png"), file())
        assertEquals(setOf("icons/1.png"), righe())
    }

    @Test
    fun pulizia() = runBlocking {
        remote.icons = listOf(icona("1"))
        conFoto("10", 5, "a")
        val dao = db.cachedImageDao()
        fun riga(path: String, kind: String) = CachedImageEntity(path, kind, null, null, 3, ora)
        store.write("pictures/a.jpg", byteArrayOf(1, 2, 3)); dao.upsert(riga("pictures/a.jpg", ImageKind.PICTURE))
        store.write("icons/1.png", byteArrayOf(1, 2, 3)); dao.upsert(riga("icons/1.png", ImageKind.ICON))
        // Foto non più in nessuna transazione, icona sparita dalla lista, file senza riga, riga senza file
        store.write("pictures/tolta.jpg", byteArrayOf(1)); dao.upsert(riga("pictures/tolta.jpg", ImageKind.PICTURE))
        store.write("icons/9.png", byteArrayOf(1)); dao.upsert(riga("icons/9.png", ImageKind.ICON))
        store.write("pictures/orfana.jpg", byteArrayOf(1))
        dao.upsert(riga("pictures/b.jpg", ImageKind.PICTURE))

        assertEquals(ImageRound.Done(downloaded = 0, removed = 3), sync().run())

        assertEquals(setOf("pictures/a.jpg", "icons/1.png"), file())
        assertEquals(setOf("pictures/a.jpg", "icons/1.png"), righe())
        assertEquals(0, remote.count("dl:"))
    }

    @Test
    fun iconeInAttesaNonSiCancellano() = runBlocking {
        remote.icons = listOf(icona("1"))
        // Icona scelta per una persona e non ancora caricata: non ha riga nell'indice
        store.write("icons/pending-a.png", byteArrayOf(1, 2, 3))

        sync().run()

        assertTrue("icons/pending-a.png" in file())
    }

    @Test
    fun interruzione() = runBlocking {
        conFoto("10", 5, "a", "b")
        conFoto("11", 6, "c")
        val secondo = CompletableDeferred<Unit>()
        remote.onDownload = { n ->
            if (n == 2) {
                secondo.complete(Unit)
                awaitCancellation()
            }
        }
        val sync = sync()

        val giro = launch(Dispatchers.IO) { sync.run() }
        secondo.await()
        giro.cancelAndJoin()

        assertEquals(setOf("pictures/a.jpg"), file())
        assertEquals(file(), righe())
    }

    @Test
    fun fotoFuoriDallaFinestra() = runBlocking {
        conFoto("12", 100, "vecchia")
        val sync = sync()
        val ref = PictureRef("pictures/vecchia.jpg", "12", ora - 100 * giorno)

        assertTrue(sync.fetchOne(ref))
        assertArrayEquals("img:pictures/vecchia.jpg".toByteArray(), store.read("pictures/vecchia.jpg"))
        assertEquals(setOf("pictures/vecchia.jpg"), righe())

        // Il giro dopo la cancella: è oltre il limite
        assertEquals(ImageRound.Done(0, 1), sync.run())
        assertEquals(emptySet<String>(), file())
        assertEquals(emptySet<String>(), righe())
        assertNull(store.read("pictures/vecchia.jpg"))
    }
}
