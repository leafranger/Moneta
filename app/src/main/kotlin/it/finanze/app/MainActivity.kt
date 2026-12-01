package it.finanze.app

import android.os.Bundle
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
import androidx.lifecycle.viewmodel.compose.viewModel
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.security.SecretError
import it.finanze.app.sync.PullWorker
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.accounts.AccountsScreen
import it.finanze.app.ui.lock.KeyInvalidatedScreen
import it.finanze.app.ui.lock.LockScreen
import it.finanze.app.ui.lock.NoSecureLockScreen
import it.finanze.app.ui.setup.SetupScreen
import it.finanze.app.ui.setup.SetupViewModel
import it.finanze.app.ui.status.StatusScreen
import it.finanze.app.ui.transactions.TransactionsScreen
import kotlinx.coroutines.launch

/** Unica activity. Estende FragmentActivity perché BiometricPrompt lo richiede. */
class MainActivity : FragmentActivity() {

    private val app get() = application as FinanzeApp
    private val container get() = app.container

    /** Impronte cambiate: la chiave non apre più i dati. */
    private val keyInvalidated = mutableStateOf(false)

    /** Mostra la schermata del token anche se ce n'è già uno (azione "Sostituisci token"). */
    private val replacingToken = mutableStateOf(false)

    /** Cambia a ogni sblocco o reset per far ricalcolare la schermata. */
    private val refresh = mutableIntStateOf(0)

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

    override fun onStart() {
        super.onStart()
        // Ritorno in primo piano: aggiorna se i dati hanno più di 5 minuti
        app.appScope.launch { container.pullIfStale() }
    }

    @Composable
    private fun Root() {
        val locked by container.lock.locked.collectAsState()
        refresh.intValue // letto per ricomporre dopo sblocco, reset o nuovo token
        val db = container.database()
        when {
            keyInvalidated.value -> KeyInvalidatedScreen(onReset = ::reset)
            !container.deviceIsSecure() -> NoSecureLockScreen(onRetry = { refresh.intValue++ })
            locked || db == null -> LockScreen(onUnlock = ::authenticate)
            !container.hasToken() || replacingToken.value -> Setup()
            else -> Home(db)
        }
    }

    @Composable
    private fun Setup() {
        val vm = viewModel {
            SetupViewModel(
                saveToken = container::saveToken,
                firstPull = { container.pullSync()?.pull() ?: SyncState.Error("App bloccata") },
            )
        }
        SetupScreen(vm, onDone = {
            replacingToken.value = false
            PullWorker.schedule(this)
            refresh.intValue++
        })
    }

    @Composable
    private fun Home(db: FinanzeDatabase) {
        var tab by rememberSaveable { mutableIntStateOf(0) }

        LaunchedEffect(Unit) {
            PullWorker.schedule(this@MainActivity)
            app.appScope.launch { container.pullIfStale() }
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
                    0 -> TransactionsScreen(db)
                    1 -> AccountsScreen(db)
                    else -> StatusScreen(
                        db = db,
                        syncState = container.pullSync()?.state,
                        tokenFingerprint = container.tokenFingerprint(),
                        onSyncNow = { app.appScope.launch { container.pullIfStale(force = true) } },
                        onReplaceToken = { replacingToken.value = true },
                        onWipe = ::reset,
                    )
                }
            }
        }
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
                    refresh.intValue++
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
        replacingToken.value = false
        refresh.intValue++
    }

    private companion object {
        val TABS = listOf(
            "Movimenti" to android.R.drawable.ic_menu_agenda,
            "Conti" to android.R.drawable.ic_menu_myplaces,
            "Stato" to android.R.drawable.ic_menu_info_details,
        )
    }
}
