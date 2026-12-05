package it.finanze.app

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import androidx.lifecycle.viewmodel.compose.viewModel
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.security.AutoUnlock
import it.finanze.app.security.SecretError
import it.finanze.app.sync.SyncWorker
import it.finanze.app.ui.lock.KeyInvalidatedScreen
import it.finanze.app.ui.lock.LockScreen
import it.finanze.app.ui.lock.NoSecureLockScreen
import it.finanze.app.ui.lock.lockReason
import it.finanze.app.session.LoginGate
import it.finanze.app.ui.login.LoginScreen
import it.finanze.app.ui.login.LoginViewModel
import it.finanze.app.ui.setup.SetupScreen
import it.finanze.app.ui.setup.SetupViewModel
import it.finanze.app.ui.shell.AppShell
import it.finanze.app.ui.shell.ShellState
import it.finanze.app.ui.theme.MonetaTheme
import kotlinx.coroutines.launch

/** Unica activity. Estende FragmentActivity perché BiometricPrompt lo richiede. */
class MainActivity : FragmentActivity() {

    private val app get() = application as FinanzeApp
    private val container get() = app.container

    /** Chiave non più valida o segreti illeggibili: si può solo reimpostare. */
    private val keyInvalidated = mutableStateOf(false)

    /** Mostra la schermata del token anche se ce n'è già uno (azione "Sostituisci token"). */
    private val replacingToken = mutableStateOf(false)

    /** Vive nell'Activity, non nella composizione: l'impronta parte una sola volta per blocco. */
    private val autoUnlock = AutoUnlock()

    /** Cambia a ogni sblocco o reset per far ricalcolare la schermata. */
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Niente anteprima nelle app recenti e niente screenshot: i saldi non si vedono senza sblocco
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            // Rilette a ogni modifica delle preferenze ("Animazioni ridotte" vale subito)
            val versionePrefs by container.prefs.changes.collectAsState()
            val ridotte = remember(versionePrefs) { container.prefs.reducedMotion }
            MonetaTheme(reducedMotion = ridotte) {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Root() }
            }
        }
    }

    /** Ogni tocco fa ripartire il tempo di inattività prima del blocco. */
    override fun onUserInteraction() {
        super.onUserInteraction()
        container.lock.onUserActivity()
    }

    override fun onStart() {
        super.onStart()
        // Prima si controlla il blocco, poi (se ancora sbloccata) si invia la coda e si aggiorna se i dati sono vecchi
        container.lock.onForeground()
        container.requestSync()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) container.lock.onBackground()
    }

    @Composable
    private fun Root() {
        val locked by container.lock.locked.collectAsState()
        val perInattivita by container.lock.lockedByInactivity.collectAsState()
        val lockEpoch by container.lock.lockEpoch.collectAsState()
        refresh.intValue // letto per ricomporre dopo sblocco, reset o nuovo token
        val db = container.database()
        when {
            keyInvalidated.value -> Safe { KeyInvalidatedScreen(onReset = ::reset) }
            !container.deviceIsSecure() -> Safe { NoSecureLockScreen(onRetry = { refresh.intValue++ }) }
            locked || db == null -> Safe {
                // All'apertura del blocco parte da sola la richiesta di impronta o PIN (una volta per blocco)
                LaunchedEffect(lockEpoch) {
                    if (autoUnlock.shouldPrompt(lockEpoch)) {
                        // Il prompt biometrico richiede l'Activity in primo piano: si aspetta RESUMED
                        lifecycle.withResumed {
                            autoUnlock.onPrompted(lockEpoch)
                            authenticate()
                        }
                    }
                }
                LockScreen(
                    reason = lockReason(perInattivita, container.prefs.lockTimeoutSeconds),
                    onUnlock = { authenticate() },
                )
            }
            !container.hasToken() || replacingToken.value -> Safe { Setup() }
            // La shell gestisce da sé le barre di sistema (barra di navigazione fino al bordo)
            else -> {
                val sessione by container.sessions.status.collectAsState()
                val saltato by container.loginSkip.epoch.collectAsState()
                val shell: ShellState = viewModel { ShellState(container.session) }
                if (LoginGate.mustShow(sessione, saltato, lockEpoch, shell.atSafePoint)) {
                    Safe { Login(lockEpoch) }
                } else {
                    Home(db)
                }
            }
        }
    }

    /** Schermate di blocco e setup: tutto il contenuto fuori da barre di sistema, notch e tastiera. */
    @Composable
    private fun Safe(content: @Composable () -> Unit) {
        Box(Modifier.safeDrawingPadding()) { content() }
    }

    @Composable
    private fun Setup() {
        val vm = viewModel { SetupViewModel(saveToken = container::saveToken, tryPull = container::tryToken) }
        SetupScreen(
            vm,
            onDone = {
                vm.consumeDone()
                replacingToken.value = false
                SyncWorker.schedule(this)
                refresh.intValue++
            },
            onNeedsAuth = { authenticate(onSuccess = vm::retryAfterAuth) },
            onKeyInvalidated = { keyInvalidated.value = true },
            onCancel = if (container.hasToken()) ({ replacingToken.value = false }) else null,
        )
    }

    @Composable
    private fun Login(lockEpoch: Int) {
        // Un ViewModel per blocco: dopo uno sblocco la schermata riparte dal passo delle credenziali
        val vm = viewModel(key = "login-$lockEpoch") { LoginViewModel(container.sessions) { container.requestImages() } }
        LoginScreen(vm, onSkip = { container.loginSkip.skip(lockEpoch) })
    }

    @Composable
    private fun Home(db: FinanzeDatabase) {
        LaunchedEffect(Unit) {
            SyncWorker.schedule(this@MainActivity)
            container.requestSync()
        }
        AppShell(
            container = container,
            db = db,
            onReplaceToken = { replacingToken.value = true },
            onWipe = ::reset,
            onLogin = { container.loginSkip.clear() },
            onLoggedOut = { container.loginSkip.skip(container.lock.lockEpoch.value) },
        )
    }

    /** Chiede impronta o PIN; al successo apre i dati e poi esegue [onSuccess]. */
    private fun authenticate(onSuccess: () -> Unit = {}) {
        val prompt = BiometricPrompt(
            this,
            ContextCompat.getMainExecutor(this),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    try {
                        container.onUnlocked()
                        onSuccess()
                    } catch (e: SecretError.NeedsUnlock) {
                        Log.w("Finanze", "Sblocco riuscito ma chiave non ancora utilizzabile")
                    } catch (e: Exception) {
                        // Chiave invalidata, segreti illeggibili o errore di apertura: solo il reset rimedia
                        Log.e("Finanze", "Apertura dati fallita: ${e.javaClass.simpleName}")
                        keyInvalidated.value = true
                    }
                    refresh.intValue++
                }
            },
        )
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle("Sblocca Moneta")
                .setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
                .build(),
        )
    }

    private fun reset() {
        lifecycleScope.launch {
            container.resetAll()
            keyInvalidated.value = false
            replacingToken.value = false
            refresh.intValue++
        }
    }
}
