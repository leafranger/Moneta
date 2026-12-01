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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewmodel.compose.viewModel
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.security.SecretError
import it.finanze.app.sync.PullWorker
import it.finanze.app.ui.accounts.AccountsScreen
import it.finanze.app.ui.lock.KeyInvalidatedScreen
import it.finanze.app.ui.lock.LockScreen
import it.finanze.app.ui.lock.NoSecureLockScreen
import it.finanze.app.ui.setup.SetupScreen
import it.finanze.app.ui.setup.SetupViewModel
import it.finanze.app.ui.status.StatusScreen
import it.finanze.app.ui.transactions.TransactionsScreen
import it.finanze.app.ui.transactions.TransactionsViewModel
import kotlinx.coroutines.launch

/** Unica activity. Estende FragmentActivity perché BiometricPrompt lo richiede. */
class MainActivity : FragmentActivity() {

    private val app get() = application as FinanzeApp
    private val container get() = app.container

    /** Chiave non più valida o segreti illeggibili: si può solo reimpostare. */
    private val keyInvalidated = mutableStateOf(false)

    /** Mostra la schermata del token anche se ce n'è già uno (azione "Sostituisci token"). */
    private val replacingToken = mutableStateOf(false)

    /** Cambia a ogni sblocco o reset per far ricalcolare la schermata. */
    private val refresh = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Niente anteprima nelle app recenti e niente screenshot: i saldi non si vedono senza sblocco
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.safeDrawingPadding()) { Root() }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Prima si controlla il blocco, poi (se ancora sbloccata) si aggiorna se i dati sono vecchi
        container.lock.onForeground()
        container.requestPull()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) container.lock.onBackground()
    }

    @Composable
    private fun Root() {
        val locked by container.lock.locked.collectAsState()
        refresh.intValue // letto per ricomporre dopo sblocco, reset o nuovo token
        val db = container.database()
        when {
            keyInvalidated.value -> KeyInvalidatedScreen(onReset = ::reset)
            !container.deviceIsSecure() -> NoSecureLockScreen(onRetry = { refresh.intValue++ })
            locked || db == null -> LockScreen(onUnlock = { authenticate() })
            !container.hasToken() || replacingToken.value -> Setup()
            else -> Home(db)
        }
    }

    @Composable
    private fun Setup() {
        val vm = viewModel { SetupViewModel(saveToken = container::saveToken, tryPull = container::tryToken) }
        SetupScreen(
            vm,
            onDone = {
                vm.consumeDone()
                replacingToken.value = false
                PullWorker.schedule(this)
                refresh.intValue++
            },
            onNeedsAuth = { authenticate(onSuccess = vm::retryAfterAuth) },
            onKeyInvalidated = { keyInvalidated.value = true },
            onCancel = if (container.hasToken()) ({ replacingToken.value = false }) else null,
        )
    }

    @Composable
    private fun Home(db: FinanzeDatabase) {
        var tab by rememberSaveable { mutableIntStateOf(0) }

        LaunchedEffect(Unit) {
            PullWorker.schedule(this@MainActivity)
            container.requestPull()
        }

        Scaffold(
            bottomBar = {
                NavigationBar {
                    TABS.forEachIndexed { i, (label, icon) ->
                        NavigationBarItem(
                            selected = tab == i,
                            onClick = { tab = i },
                            icon = { Icon(painterResource(icon), contentDescription = null) },
                            label = { Text(label) },
                        )
                    }
                }
            },
        ) { padding ->
            Box(Modifier.padding(padding)) {
                when (tab) {
                    0 -> TransactionsScreen(
                        // Chiave sul database: dopo un nuovo sblocco il ViewModel riparte con quello aperto
                        viewModel(
                            key = "movimenti-${System.identityHashCode(db)}",
                            factory = TransactionsViewModel.factory(db, container.writer),
                        ),
                    )
                    1 -> AccountsScreen(db)
                    else -> StatusScreen(
                        db = db,
                        syncState = container.pullSync()?.state,
                        tokenFingerprint = container.tokenFingerprint(),
                        onSyncNow = { container.requestPull(force = true) },
                        onReplaceToken = { replacingToken.value = true },
                        onWipe = ::reset,
                    )
                }
            }
        }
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

    private companion object {
        val TABS = listOf(
            "Movimenti" to android.R.drawable.ic_menu_agenda,
            "Conti" to android.R.drawable.ic_menu_myplaces,
            "Stato" to android.R.drawable.ic_menu_info_details,
        )
    }
}
