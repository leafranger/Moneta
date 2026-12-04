package it.finanze.app

import android.security.keystore.UserNotAuthenticatedException
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.security.SecretCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.session.LoginFailure
import it.finanze.app.session.LoginStep
import it.finanze.app.session.SESSION_DAYS
import it.finanze.app.session.SessionApi
import it.finanze.app.session.SessionData
import it.finanze.app.session.SessionManager
import it.finanze.app.session.SessionStatus
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.TokenRefreshDto
import it.finanze.ezb.dto.UserInfoDto
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException

// Login con 2FA, rinnovo, revoca e uscita; il server e il Keystore sono finti
@RunWith(AndroidJUnit4::class)
class SessionManagerTest {

    @get:Rule val tmp = TemporaryFolder()

    private val day = 86_400L
    private var now = 1_000_000_000L

    private class SwitchCipher : SecretCipher {
        var locked = false
        override fun encrypt(plain: ByteArray): ByteArray {
            if (locked) throw UserNotAuthenticatedException()
            return ByteArray(plain.size) { (plain[it].toInt() xor 0x5A).toByte() }
        }
        override fun decrypt(blob: ByteArray) = ByteArray(blob.size) { (blob[it].toInt() xor 0x5A).toByte() }
    }

    private class FakeApi : SessionApi {
        val calls = mutableListOf<String>()
        var loginResult: () -> AuthResponseDto = { AuthResponseDto("tok1", false, UserInfoDto("mirko", "Mirko")) }
        var codeResult: () -> AuthResponseDto = { AuthResponseDto("tok2", false, UserInfoDto("mirko", "Mirko")) }
        var refreshResult: () -> TokenRefreshDto = { TokenRefreshDto() }
        var revokeError: Exception? = null
        var onRefresh: suspend () -> Unit = {}

        override suspend fun login(loginName: String, password: String): AuthResponseDto {
            calls += "login"; return loginResult()
        }
        override suspend fun twoFactor(tempToken: String, passcode: String): AuthResponseDto {
            calls += "twoFactor:$tempToken:$passcode"; return codeResult()
        }
        override suspend fun recovery(tempToken: String, recoveryCode: String): AuthResponseDto {
            calls += "recovery:$tempToken:$recoveryCode"; return codeResult()
        }
        override suspend fun refresh(token: String): TokenRefreshDto {
            calls += "refresh:$token"; onRefresh(); return refreshResult()
        }
        override suspend fun revoke(token: String, tokenId: String) {
            calls += "revoke:$token:$tokenId"; revokeError?.let { throw it }
        }
        override suspend fun logout(token: String) {
            calls += "logout:$token"
        }
    }

    private val cipher = SwitchCipher()
    private val api = FakeApi()
    private val store get() = SecretStore(tmp.root, cipher)
    private var expected: String? = null

    private fun manager() = SessionManager(store, api, { now }) { expected }

    private fun salvata(token: String, issuedAt: Long = now) =
        store.saveSession(Json.encodeToString(SessionData.serializer(), SessionData(token, issuedAt, "mirko", "Mirko")))

    private fun tokenSalvato() = store.loadSession()?.let { Json.decodeFromString(SessionData.serializer(), it).token }

    @Test
    fun loginSenzaDueFattori() = runTest {
        val m = manager()
        assertEquals(LoginStep.Done, m.login("mirko", "pw".toCharArray()))
        assertEquals(SessionStatus.Valid("mirko", "Mirko", now + SESSION_DAYS * day), m.status.value)
        assertEquals("tok1", tokenSalvato())
        assertEquals("tok1", m.token())
    }

    @Test
    fun loginConDueFattori() = runTest {
        api.loginResult = { AuthResponseDto("sgreto", true) }
        val m = manager()
        val step = m.login("mirko", "pw".toCharArray())
        assertEquals(LoginStep.NeedsCode("sgreto"), step)
        assertFalse(step.toString().contains("sgreto"))
        assertNull(store.loadSession())
        assertEquals(SessionStatus.None, m.status.value)
        assertEquals(LoginStep.Done, m.submitCode("sgreto", "123456", recovery = false))
        assertEquals("tok2", tokenSalvato())
        assertTrue(api.calls.contains("twoFactor:sgreto:123456"))
        assertEquals(LoginStep.Done, m.submitCode("sgreto", "ABCDE-FGHIJ", recovery = true))
        assertTrue(api.calls.contains("recovery:sgreto:ABCDE-FGHIJ"))
    }

    @Test
    fun codiciErrore() = runTest {
        val m = manager()
        suspend fun login(e: Exception): LoginStep {
            api.loginResult = { throw e }
            return m.login("mirko", "pw".toCharArray())
        }
        suspend fun code(e: Exception): LoginStep {
            api.codeResult = { throw e }
            return m.submitCode("sgreto", "123456", false)
        }
        assertEquals(LoginStep.Failed(LoginFailure.WRONG_CREDENTIALS), login(EzbException.Unauthorized(201002)))
        assertEquals(LoginStep.Failed(LoginFailure.WRONG_CODE), code(EzbException.Unauthorized(203000)))
        assertEquals(LoginStep.Failed(LoginFailure.CODE_EXPIRED), code(EzbException.Unauthorized(202003)))
        assertEquals(LoginStep.Failed(LoginFailure.TOO_MANY_ATTEMPTS), login(EzbException.Api(200018, "x", 400)))
        assertEquals(LoginStep.Failed(LoginFailure.OFFLINE), login(EzbException.Network(IOException("x"))))
        assertEquals(LoginStep.Failed(LoginFailure.UNKNOWN), login(IllegalStateException("x")))
        assertEquals(SessionStatus.None, m.status.value)
    }

    @Test
    fun chiaveScadutaAlSalvataggioRevocaLaSessione() = runTest {
        cipher.locked = true
        val m = manager()
        assertEquals(LoginStep.Failed(LoginFailure.NEEDS_UNLOCK), m.login("mirko", "pw".toCharArray()))
        assertTrue(api.calls.contains("logout:tok1"))
        assertNull(m.token())
        assertEquals(SessionStatus.None, m.status.value)
    }

    @Test
    fun altroAccountRifiutato() = runTest {
        expected = "mirko"
        api.loginResult = { AuthResponseDto("tokAltro", false, UserInfoDto("altro", "Altro")) }
        val m = manager()
        assertEquals(LoginStep.Failed(LoginFailure.OTHER_ACCOUNT), m.login("altro", "pw".toCharArray()))
        assertTrue(api.calls.contains("logout:tokAltro"))
        assertNull(store.loadSession())
        assertEquals(SessionStatus.None, m.status.value)
        expected = null
        assertEquals(LoginStep.Done, m.login("altro", "pw".toCharArray()))
    }

    @Test
    fun passwordAzzerata() = runTest {
        val pw = "segreta".toCharArray()
        manager().login("mirko", pw)
        assertTrue(pw.all { it == 0.toChar() })
        val pw2 = "segreta".toCharArray()
        api.loginResult = { throw EzbException.Unauthorized(201002) }
        manager().login("mirko", pw2)
        assertTrue(pw2.all { it == 0.toChar() })
    }

    @Test
    fun scadenzaLocale() = runTest {
        salvata("vecchio", issuedAt = now - 31 * day)
        val m = manager()
        m.onUnlocked()
        assertEquals(SessionStatus.Expired, m.status.value)
        assertNull(m.token())
    }

    @Test
    fun sessioneSalvataSiRiprendeEBloccoLaNascondeSenzaCambiareStato() = runTest {
        salvata("tokS")
        val m = manager()
        assertEquals(SessionStatus.None, m.status.value)
        m.onUnlocked()
        assertEquals("tokS", m.token())
        m.onLocked()
        assertNull(m.token())
        assertTrue(m.status.value is SessionStatus.Valid)
    }

    @Test
    fun rinnovoConTokenNuovo() = runTest {
        salvata("vecchio", issuedAt = now - 2 * day)
        val m = manager()
        m.onUnlocked()
        api.refreshResult = { TokenRefreshDto("nuovo", "id-vecchio", UserInfoDto("mirko", "Mirko M")) }
        api.revokeError = EzbException.Network(IOException("x"))
        m.refresh()
        assertEquals("nuovo", tokenSalvato())
        assertEquals(listOf("refresh:vecchio", "revoke:nuovo:id-vecchio"), api.calls)
        assertEquals(SessionStatus.Valid("mirko", "Mirko M", now + SESSION_DAYS * day), m.status.value)
        assertEquals("nuovo", m.token())
    }

    @Test
    fun rinnovoSenzaTokenNuovoNonFaNulla() = runTest {
        salvata("tokS")
        val m = manager()
        m.onUnlocked()
        m.refresh()
        assertEquals(listOf("refresh:tokS"), api.calls)
        assertEquals("tokS", tokenSalvato())
    }

    @Test
    fun rinnovoNonSalvabile() = runTest {
        salvata("vecchio", issuedAt = now - 2 * day)
        val m = manager()
        m.onUnlocked()
        cipher.locked = true
        api.refreshResult = { TokenRefreshDto("nuovo", "id-vecchio", UserInfoDto("mirko", "Mirko")) }
        m.refresh()
        assertEquals(listOf("refresh:vecchio", "logout:nuovo"), api.calls)
        assertEquals("vecchio", m.token())
        assertEquals("vecchio", tokenSalvato())

        cipher.locked = false
        m.onLocked()
        m.onUnlocked()
        api.refreshResult = { TokenRefreshDto("nuovo2", "id-vecchio", UserInfoDto("mirko", "Mirko")) }
        m.refresh()
        assertEquals("nuovo2", tokenSalvato())
        assertEquals(
            listOf("refresh:vecchio", "logout:nuovo", "refresh:vecchio", "revoke:nuovo2:id-vecchio"),
            api.calls,
        )
    }

    @Test
    fun rinnovoRifiutato() = runTest {
        salvata("vecchio")
        val m = manager()
        m.onUnlocked()
        api.refreshResult = { throw EzbException.Network(IOException("x")) }
        m.refresh()
        assertTrue(m.status.value is SessionStatus.Valid)
        assertEquals("vecchio", tokenSalvato())

        api.refreshResult = { throw EzbException.Unauthorized(202002) }
        m.refresh()
        assertEquals(SessionStatus.Expired, m.status.value)
        assertNull(m.token())
        assertFalse(tmp.root.resolve("session.bin").exists())
    }

    @Test
    fun markExpiredAgisceSoloSulTokenInUso() = runTest {
        salvata("attuale")
        val m = manager()
        m.onUnlocked()
        m.markExpired("vecchio")
        assertTrue(m.status.value is SessionStatus.Valid)
        assertEquals("attuale", m.token())
        assertEquals("attuale", tokenSalvato())

        m.markExpired("attuale")
        assertEquals(SessionStatus.Expired, m.status.value)
        assertNull(m.token())
        assertFalse(tmp.root.resolve("session.bin").exists())
    }

    @Test
    fun logoutAspettaUnRinnovoInCorso() = runBlocking {
        salvata("vecchio", issuedAt = now - 2 * day)
        val m = manager()
        m.onUnlocked()
        val dentro = CompletableDeferred<Unit>()
        val via = CompletableDeferred<Unit>()
        api.refreshResult = { TokenRefreshDto("nuovo", "id-vecchio", UserInfoDto("mirko", "Mirko")) }
        api.onRefresh = { dentro.complete(Unit); via.await() }
        val rinnovo = launch(Dispatchers.Default) { m.refresh() }
        dentro.await()
        val uscita = launch(Dispatchers.Default) { m.logout() }
        // Il logout aspetta: finché il rinnovo non è finito non ha chiamato il server
        delay(100)
        assertFalse(api.calls.any { it.startsWith("logout:") })
        via.complete(Unit)
        rinnovo.join()
        uscita.join()
        // Il logout chiude il token nuovo e la sessione non rivive
        assertTrue("logout:nuovo" in api.calls)
        assertEquals(SessionStatus.None, m.status.value)
        assertNull(m.token())
        assertFalse(tmp.root.resolve("session.bin").exists())
    }

    @Test
    fun logout() = runTest {
        salvata("tokS")
        val m = manager()
        m.onUnlocked()
        m.logout()
        assertEquals(listOf("logout:tokS"), api.calls)
        assertFalse(tmp.root.resolve("session.bin").exists())
        assertEquals(SessionStatus.None, m.status.value)
        assertNull(m.token())
    }

    @Test
    fun datiDiSessioneSenzaTokenNelToString() {
        assertFalse(SessionData("segretissimo", 1, "mirko", "M").toString().contains("segretissimo"))
    }
}
