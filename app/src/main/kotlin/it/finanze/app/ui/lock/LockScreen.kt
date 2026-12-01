package it.finanze.app.ui.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Schermata di blocco: nessun dato visibile finché non si sblocca. */
@Composable
fun LockScreen(onUnlock: () -> Unit) = Centered {
    Text("Finanze è bloccata", style = MaterialTheme.typography.headlineSmall)
    Button(onClick = onUnlock) { Text("Sblocca") }
}

/** Il telefono non ha un blocco schermo: senza, i dati non si possono proteggere. */
@Composable
fun NoSecureLockScreen(onRetry: () -> Unit) = Centered {
    Text("Imposta un PIN, una sequenza o un'impronta nelle impostazioni del telefono: servono a proteggere i dati di Finanze.")
    Button(onClick = onRetry) { Text("Riprova") }
}

/** Impronte o blocco schermo cambiati: la chiave non vale più, i dati locali vanno riscaricati. */
@Composable
fun KeyInvalidatedScreen(onReset: () -> Unit) = Centered {
    Text(
        "Le impronte o il blocco schermo sono cambiati: per sicurezza i dati locali vanno riscaricati. " +
            "Dovrai inserire di nuovo il token.",
    )
    OutlinedButton(onClick = onReset) { Text("Reimposta") }
}

@Composable
private fun Centered(content: @Composable () -> Unit) = Column(
    modifier = Modifier.fillMaxSize().padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) { content() }
