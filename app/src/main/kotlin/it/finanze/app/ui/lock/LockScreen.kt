package it.finanze.app.ui.lock

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Fingerprint
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import it.finanze.app.R

/**
 * Motivo sotto "Moneta è bloccata": il tempo senza uso se il blocco viene dall'inattività,
 * altrimenti l'invito a sbloccare.
 */
fun lockReason(byInactivity: Boolean, timeoutSeconds: Int): String {
    if (!byInactivity) return "Tocca per sbloccare"
    val tempo = when {
        timeoutSeconds < 60 -> "$timeoutSeconds secondi"
        timeoutSeconds == 60 -> "1 minuto"
        else -> "${timeoutSeconds / 60} minuti"
    }
    return "Bloccata dopo $tempo senza uso"
}

/** Schermata di blocco: nessun dato visibile finché non si sblocca. */
@Composable
fun LockScreen(reason: String, onUnlock: () -> Unit) = Centered {
    IconaApp()
    Text("Moneta è bloccata", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(top = 14.dp))
    Text(reason, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    Spacer(Modifier.height(30.dp))
    FilledIconButton(
        onClick = onUnlock,
        modifier = Modifier.size(72.dp),
        shape = CircleShape,
        colors = IconButtonDefaults.filledIconButtonColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ),
    ) {
        Icon(Icons.Rounded.Fingerprint, contentDescription = "Sblocca", modifier = Modifier.size(36.dp))
    }
}

/** Il telefono non ha un blocco schermo: senza, i dati non si possono proteggere. */
@Composable
fun NoSecureLockScreen(onRetry: () -> Unit) = Centered {
    IconaApp()
    Testo("Imposta un PIN, una sequenza o un'impronta nelle impostazioni del telefono: servono a proteggere i dati di Moneta.")
    Button(onClick = onRetry, modifier = Modifier.heightIn(min = 48.dp)) { Text("Riprova") }
}

/** Impronte o blocco schermo cambiati: la chiave non vale più, i dati locali vanno riscaricati. */
@Composable
fun KeyInvalidatedScreen(onReset: () -> Unit) = Centered {
    IconaApp()
    Testo(
        "Le impronte o il blocco schermo sono cambiati: per sicurezza i dati locali vanno riscaricati. " +
            "Dovrai inserire di nuovo il token.",
    )
    OutlinedButton(onClick = onReset, modifier = Modifier.heightIn(min = 48.dp)) { Text("Reimposta") }
}

/** Fondo dell'icona dell'app (spec §10, sfondo notte). */
private val SfondoIcona = Color(0xFF0F0D14)

/**
 * Icona dell'app a 84 dp. Il primo piano adattivo disegna il logo nei 66 dp centrali di 108:
 * lo si ingrandisce di 108/66 perché il logo riempia il riquadro come nelle bozze.
 */
@Composable
private fun IconaApp() {
    Box(Modifier.size(84.dp).clip(RoundedCornerShape(20.dp)).background(SfondoIcona)) {
        Image(
            painterResource(R.drawable.ic_launcher_foreground),
            contentDescription = null,
            modifier = Modifier.fillMaxSize().scale(108f / 66f),
        )
    }
}

@Composable
private fun Testo(testo: String) = Text(
    testo,
    style = MaterialTheme.typography.bodyLarge,
    textAlign = TextAlign.Center,
    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
)

@Composable
private fun Centered(content: @Composable () -> Unit) = Column(
    modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
    horizontalAlignment = Alignment.CenterHorizontally,
) { content() }
