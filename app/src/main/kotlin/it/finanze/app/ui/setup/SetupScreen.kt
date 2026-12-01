package it.finanze.app.ui.setup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.status.statusUi

/** Inserimento del token API generato in ezBookkeeping (Settings > Security). */
@Composable
fun SetupScreen(
    vm: SetupViewModel,
    onDone: () -> Unit,
    onNeedsAuth: () -> Unit,
    onKeyInvalidated: () -> Unit,
    onCancel: (() -> Unit)?,
) {
    val state by vm.state.collectAsState()
    var token by remember { mutableStateOf("") }

    LaunchedEffect(state) {
        when (state) {
            SetupState.Done -> onDone()
            SetupState.KeyInvalidated -> onKeyInvalidated()
            else -> Unit
        }
    }

    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("Collega Moneta a ezBookkeeping", style = MaterialTheme.typography.headlineSmall)
        Text(
            "In ezBookkeeping, dal computer: Settings > Security > Generate token. " +
                "Copia il token e incollalo qui. Serve essere a casa, sul Wi-Fi.",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it },
            label = { Text("Token API") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth(),
        )
        Button(
            onClick = { vm.submit(token) },
            enabled = state != SetupState.Saving,
            shape = RoundedCornerShape(18.dp),
            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
            modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
        ) { Text("Salva e scarica i dati") }
        onCancel?.let {
            OutlinedButton(onClick = it, shape = RoundedCornerShape(18.dp), modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Annulla")
            }
        }
        when (val s = state) {
            SetupState.Saving -> CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            SetupState.Invalid -> Avviso("Token non valido: controlla di averlo copiato tutto, senza spazi.")
            SetupState.NeedsAuth -> {
                Text("Il server ha accettato il token. Per salvarlo in modo sicuro conferma con impronta o PIN.")
                Button(onClick = onNeedsAuth, modifier = Modifier.heightIn(min = 48.dp)) { Text("Conferma") }
            }
            is SetupState.Failed -> Avviso(failureText(s.reason))
            else -> Unit
        }
    }
}

/** Errore di inserimento: arancio come gli altri avvisi (mai rosso). */
@Composable
private fun Avviso(testo: String) = Text(testo, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.tertiary)

private fun failureText(reason: SyncState) = when (reason) {
    is SyncState.TokenInvalid -> "Il server non accetta questo token: generane uno nuovo." +
        (if (reason.detail.isNotEmpty()) " (${reason.detail})" else "")
    else -> "Token non salvato: il download di prova non è riuscito. " + statusUi(reason, null).message
}
