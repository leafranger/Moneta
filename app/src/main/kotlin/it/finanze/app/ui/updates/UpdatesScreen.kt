package it.finanze.app.ui.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.formatLocal
import it.finanze.app.ui.settings.formatBytes
import it.finanze.app.update.UpdateStatus
import it.finanze.app.update.UpdateUi
import it.finanze.app.update.UpdateViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val GIORNO = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ITALY)

/** Riga di stato sotto la versione installata. */
fun statusLine(ui: UpdateUi): String = when (val s = ui.status) {
    UpdateStatus.NotConfigured -> "Aggiornamenti non configurati in questa build"
    UpdateStatus.Checking -> "Controllo in corso…"
    UpdateStatus.UpToDate -> "È l'ultima versione"
    is UpdateStatus.Available -> "Disponibile: ${s.release.version}"
    is UpdateStatus.Downloading -> "Scarico la ${s.release.version}… ${(s.progress * 100).toInt()}%"
    is UpdateStatus.Ready -> "La ${s.release.version} è pronta da installare"
    is UpdateStatus.Error -> s.message
}

/** "Accesso a GitHub valido fino al 4 dicembre 2027" (o "scaduto il …" se è passata); null se la scadenza non è nota. */
fun expiryLine(expiry: LocalDate?, today: LocalDate = LocalDate.now()): String? = expiry?.let {
    if (it.isBefore(today)) {
        "Accesso a GitHub scaduto il ${GIORNO.format(it)}: installa a mano una versione con un token nuovo"
    } else {
        "Accesso a GitHub valido fino al ${GIORNO.format(it)}"
    }
}

/** Pagina Aggiornamenti: versione installata, controllo, download e installazione, e il changelog. */
@Composable
fun UpdatesScreen(vm: UpdateViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Surface(modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            MonetaTopBar("Aggiornamenti", TopBarNav.BACK, onBack) {
                if (ui.status != UpdateStatus.NotConfigured) {
                    IconButton(onClick = vm::check, enabled = ui.status !is UpdateStatus.Checking && ui.status !is UpdateStatus.Downloading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Controlla", tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp)
                    .padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Scheda(ui, onDownload = vm::download, onInstall = vm::install)
                Text("Novità", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                if (ui.releases.isEmpty()) {
                    Text(
                        "Il changelog compare dopo il primo controllo riuscito",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    ChangelogView(ui.releases, ui.installed)
                }
            }
        }
    }
}

@Composable
private fun Scheda(ui: UpdateUi, onDownload: () -> Unit, onInstall: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Moneta ${ui.installed} (installata)", style = MaterialTheme.typography.titleMedium)
        val errore = ui.status is UpdateStatus.Error
        Text(
            statusLine(ui),
            style = MaterialTheme.typography.bodyMedium,
            color = if (errore) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when (val s = ui.status) {
            is UpdateStatus.Available -> if (ui.canInstall) {
                Button(onClick = onDownload) {
                    Text("Scarica e installa" + (s.release.apk?.let { " · ${formatBytes(it.size)}" } ?: ""))
                }
            }
            is UpdateStatus.Error -> if (s.retry != null && ui.canInstall) {
                Button(onClick = onDownload) { Text("Riprova") }
            }
            is UpdateStatus.Downloading -> LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            is UpdateStatus.Ready -> {
                Text(
                    "Moneta si chiuderà: riaprila dopo l'installazione. La prima volta Android chiede di permettere " +
                        "a Moneta di installare app: concedi il permesso, torna qui e tocca di nuovo Installa.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onInstall) { Text("Installa") }
            }
            else -> Unit
        }
        if (!ui.canInstall && ui.status != UpdateStatus.NotConfigured) {
            Text(
                "Build di sviluppo: gli aggiornamenti si installano sull'app Moneta",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            "Ultimo controllo: " + (ui.lastCheck?.let(::formatLocal) ?: "mai"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        expiryLine(ui.tokenExpiry)?.let { riga ->
            Text(
                if (ui.expiryWarning && !ui.tokenExpiry!!.isBefore(LocalDate.now())) "$riga: rilascia una versione con un token nuovo prima di questa data" else riga,
                style = MaterialTheme.typography.bodySmall,
                color = if (ui.expiryWarning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
