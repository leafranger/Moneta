package it.finanze.app

import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.security.SecretCipher
import it.finanze.app.security.SecretStore
import it.finanze.app.session.SessionApi
import it.finanze.app.session.SessionManager
import it.finanze.app.ui.login.LoginUiStep
import it.finanze.app.ui.login.LoginViewModel
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AuthResponseDto
import it.finanze.ezb.dto.TokenRefreshDto
import it.finanze.ezb.dto.UserInfoDto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.IOException

// Messaggi di errore esatti e passi del login; server e Keystore sono finti
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LoginViewModelTest {

    @get:Rule val tmp = TemporaryFolder()

    private class Cifrario : SecretCipher {
        override fun encrypt(plain: ByteArray) = plain.copyOf()
        override fun decrypt(blob: ByteArray) = blob.copyOf()
    }

    private class Api : SessionApi {
        var login: () -> AuthResponseDto = { AuthResponseDto("t1", false, UserInfoDto("mirko", "Mirko")) }
        var codice: () -> AuthResponseDto = { AuthResponseDto("t2", false, UserInfoDto("mirko", "Mirko")) }
        override suspend fun login(loginName: String, password: String) = login()
        override suspend fun twoFactor(tempToken: String, passcode: String) = codice()
        override suspend fun recovery(tempToken: String, recoveryCode: String) = codice()
        override suspend fun refresh(token: String) = TokenRefreshDto()
        override suspend fun revoke(token: String, tokenId: String) = Unit
        override suspend fun logout(token: String) = Unit
    }

    private val api = Api()
    private var fatti = 0

    @Before
    fun main() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun reset() = Dispatchers.resetMain()

    private fun vm() = LoginViewModel(
        SessionManager(SecretStore(tmp.root, Cifrario()), api, { 1_000_000_000L }) { null },
    ) { fatti++ }

    private fun provaErrore(errore: Exception, atteso: String, offline: Boolean = false) {
        api.login = { throw errore }
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        assertEquals(atteso, vm.state.value.error)
        assertFalse(vm.state.value.busy)
        assertEquals(offline, vm.state.value.offline)
        assertEquals(0, fatti)
    }

    @Test
    fun credenzialiSbagliate() = provaErrore(EzbException.Unauthorized(201002), "Nome utente o password sbagliati")

    @Test
    fun troppiTentativi() = provaErrore(EzbException.Api(200018, "x", 400), "Troppi tentativi, riprova tra un minuto")

    @Test
    fun offline() = provaErrore(EzbException.Network(IOException("x")), "Il login funziona solo da casa", offline = true)

    @Test
    fun erroreSconosciuto() = provaErrore(IllegalStateException("x"), "Login non riuscito")

    @Test
    fun altroAccount() {
        api.login = { AuthResponseDto("t1", false, UserInfoDto("altro", "Altro")) }
        val vm = LoginViewModel(
            SessionManager(SecretStore(tmp.root, Cifrario()), api, { 1_000_000_000L }) { "mirko" },
        ) { fatti++ }
        vm.submitCredentials("altro", "pw".toCharArray())
        assertEquals("Questo non è l'account del token API", vm.state.value.error)
    }

    @Test
    fun codiceSbagliatoRestaSulPassoDelCodice() {
        api.login = { AuthResponseDto("sgreto", true) }
        api.codice = { throw EzbException.Unauthorized(203000) }
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        assertEquals(LoginUiStep.CODE, vm.state.value.step)
        vm.submitCode("123456")
        assertEquals("Codice sbagliato", vm.state.value.error)
        assertEquals(LoginUiStep.CODE, vm.state.value.step)
    }

    @Test
    fun codiceScadutoTornaAlleCredenziali() {
        api.login = { AuthResponseDto("sgreto", true) }
        api.codice = { throw EzbException.Unauthorized(202003) }
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        vm.submitCode("123456")
        assertEquals("Il codice è scaduto, accedi di nuovo", vm.state.value.error)
        assertEquals(LoginUiStep.CREDENTIALS, vm.state.value.step)
    }

    @Test
    fun conDueFattoriPoiFatto() {
        api.login = { AuthResponseDto("sgreto", true) }
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        assertEquals(LoginUiStep.CODE, vm.state.value.step)
        assertNull(vm.state.value.error)
        vm.toggleRecovery()
        assertEquals(true, vm.state.value.recovery)
        vm.submitCode("ABCDEFGHIJK")
        assertEquals(1, fatti)
    }

    @Test
    fun indietroTornaAlleCredenziali() {
        api.login = { AuthResponseDto("sgreto", true) }
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        vm.backToCredentials()
        assertEquals(LoginUiStep.CREDENTIALS, vm.state.value.step)
        assertFalse(vm.state.value.recovery)
    }

    @Test
    fun accessoRiuscitoChiamaUnaVolta() {
        val vm = vm()
        vm.submitCredentials("mirko", "pw".toCharArray())
        assertEquals(1, fatti)
    }

    @Test
    fun lostatoNonContieneLaPassword() {
        api.login = { throw EzbException.Unauthorized(201002) }
        val vm = vm()
        vm.submitCredentials("mirko", "segretissima".toCharArray())
        assertFalse(vm.state.value.toString().contains("segretissima"))
    }
}
