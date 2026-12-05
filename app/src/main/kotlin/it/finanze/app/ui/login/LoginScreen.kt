package it.finanze.app.ui.login

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import it.finanze.app.R

/** Accesso a ezBookkeeping per foto e icone personalizzate; si può saltare. */
@Composable
fun LoginScreen(vm: LoginViewModel, onSkip: () -> Unit) {
    val state by vm.state.collectAsState()
    // Solo remember: la password non finisce mai in un Bundle salvato
    var name by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Image(
            painterResource(R.drawable.profilo_drago),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(96.dp).clip(CircleShape),
        )
        Text("Moneta", style = MaterialTheme.typography.headlineSmall)
        Text(
            "Accedi per vedere foto e icone",
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (state.step) {
            LoginUiStep.CREDENTIALS -> {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Nome utente o email") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("Password") },
                    singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = { TextButton(onClick = { show = !show }) { Text(if (show) "Nascondi" else "Mostra") } },
                    modifier = Modifier.fillMaxWidth(),
                )
                Pulsante("Accedi", enabled = !state.busy && name.isNotBlank() && password.isNotEmpty()) {
                    val chars = password.toCharArray()
                    password = ""
                    show = false
                    vm.submitCredentials(name, chars)
                }
            }
            LoginUiStep.CODE -> {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = if (state.recovery) it.take(11) else it.filter(Char::isDigit).take(6) },
                    label = { Text(if (state.recovery) "Codice di recupero" else "Codice a 6 cifre") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = if (state.recovery) KeyboardType.Password else KeyboardType.NumberPassword,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
                val completo = code.length == (if (state.recovery) 11 else 6)
                Pulsante("Accedi", enabled = !state.busy && completo) {
                    val c = code
                    code = ""
                    vm.submitCode(c)
                }
                TextButton(onClick = { code = ""; vm.toggleRecovery() }) {
                    Text(if (state.recovery) "Usa il codice a 6 cifre" else "Usa un codice di recupero")
                }
                OutlinedButton(
                    onClick = { code = ""; vm.backToCredentials() },
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text("Indietro") }
            }
        }
        if (state.busy) CircularProgressIndicator()
        state.error?.let {
            Text(it, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.tertiary)
        }
        // Con il server irraggiungibile (fuori casa) saltare è la scelta giusta: diventa il pulsante principale
        if (state.offline) {
            FilledTonalButton(
                onClick = onSkip,
                shape = RoundedCornerShape(18.dp),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
            ) { Text("Accedi senza login") }
        } else {
            TextButton(onClick = onSkip) { Text("Accedi senza login") }
        }
    }
}

@Composable
private fun Pulsante(testo: String, enabled: Boolean, onClick: () -> Unit) = Button(
    onClick = onClick,
    enabled = enabled,
    shape = RoundedCornerShape(18.dp),
    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary),
    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
) { Text(testo) }
