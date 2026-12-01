package it.finanze.app

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import it.finanze.app.security.SecretError
import it.finanze.app.ui.lock.KeyInvalidatedScreen
import it.finanze.app.ui.lock.LockScreen
import it.finanze.app.ui.lock.NoSecureLockScreen

/** Unica activity. Estende FragmentActivity perché BiometricPrompt lo richiede. */
class MainActivity : FragmentActivity() {

    private val container get() = (application as FinanzeApp).container

    /** Errore della chiave che impedisce di aprire i dati (impronte cambiate). */
    private val keyInvalidated = mutableStateOf(false)

    /** Cambia a ogni sblocco/blocco/reset per far ricalcolare la schermata. */
    private val refresh = mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) { Root() }
                }
            }
        }
    }

    @Composable
    private fun Root() {
        val locked by container.lock.locked.collectAsState()
        refresh.value // letto per ricomporre dopo reset o nuovo token
        when {
            keyInvalidated.value -> KeyInvalidatedScreen(onReset = ::reset)
            !container.deviceIsSecure() -> NoSecureLockScreen(onRetry = { refresh.value++ })
            locked -> LockScreen(onUnlock = ::authenticate)
            else -> UnlockedContent()
        }
    }

    /** Contenuto da sbloccata: sostituito dalla navigazione completa nel Task 8. */
    @Composable
    private fun UnlockedContent() {
        Text("Sbloccata")
    }

    private fun authenticate() {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    try {
                        container.onUnlocked()
                    } catch (e: SecretError.KeyInvalidated) {
                        keyInvalidated.value = true
                    }
                    refresh.value++
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Sblocca Finanze")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build(),
        )
    }

    private fun reset() {
        container.resetAll()
        keyInvalidated.value = false
        refresh.value++
    }
}
