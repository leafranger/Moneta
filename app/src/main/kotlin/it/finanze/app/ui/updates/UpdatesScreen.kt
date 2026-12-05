package it.finanze.app.ui.updates

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.settings.formatBytes
import it.finanze.app.update.UpdateStatus
import it.finanze.app.update.UpdateUi
import it.finanze.app.update.UpdateViewModel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ORA = DateTimeFormatter.ofPattern("HH:mm", Locale.ITALY)
private val GIORNO_ORA = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.ITALY)
private val GIORNO = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ITALY)

/** Riga di stato, solo quando c'è qualcosa da dire: null se l'app è aggiornata. */
fun statusLine(ui: UpdateUi): String? = when (val s = ui.status) {
    UpdateStatus.NotConfigured -> "Aggiornamenti non configurati in questa build"
    UpdateStatus.Checking -> "Controllo in corso…"
    UpdateStatus.UpToDate -> null
    is UpdateStatus.Available -> "Disponibile la v${s.release.version}"
    is UpdateStatus.Downloading -> "Scarico la v${s.release.version}… ${(s.progress * 100).toInt()}%"
    is UpdateStatus.Ready -> "La v${s.release.version} è pronta da installare"
    is UpdateStatus.Error -> s.message
}

/** "oggi 09:12", "ieri 18:40" o "28 nov 08:05". */
fun checkedLabel(epoch: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
    val quando = Instant.ofEpochSecond(epoch).atZone(zone)
    val oggi = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    return when (quando.toLocalDate()) {
        oggi -> "oggi ${ORA.format(quando)}"
        oggi.minusDays(1) -> "ieri ${ORA.format(quando)}"
        else -> GIORNO_ORA.format(quando)
    }
}

/** Ultimo controllo e scadenza del token in una riga: "Controllato oggi 09:12 · accesso fino al 3 dic 2027". */
fun metaLine(lastCheck: Long?, expiry: LocalDate?, now: Long, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): String {
    val controllo = lastCheck?.let { "Controllato ${checkedLabel(it, now, zone)}" } ?: "Mai controllato"
    val accesso = expiry?.let {
        if (it.isBefore(today)) "accesso scaduto il ${GIORNO.format(it)}" else "accesso fino al ${GIORNO.format(it)}"
    }
    return listOfNotNull(controllo, accesso).joinToString(" · ")
}

/** Pagina Aggiornamenti: versione installata in grande, cosa fare (se c'è), una riga di dettagli e le versioni. */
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
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            ) {
                Spacer(Modifier.height(8.dp))
                Text("Moneta v${ui.installed}", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
                val adesso = System.currentTimeMillis() / 1000
                Text(
                    metaLine(ui.lastCheck, ui.tokenExpiry, adesso, LocalDate.now()),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (ui.expiryWarning) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (!ui.canInstall && ui.status != UpdateStatus.NotConfigured) {
                    Text(
                        "Build di sviluppo: gli aggiornamenti si installano sull'app Moneta",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
                Azione(ui, onDownload = vm::download, onInstall = vm::install)
                Spacer(Modifier.height(28.dp))
                if (ui.releases.isEmpty()) {
                    Text(
                        "Le novità compaiono dopo il primo controllo riuscito",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    Text(
                        "Novità",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(bottom = 10.dp),
                    )
                    ChangelogView(ui.releases, ui.installed)
                }
            }
        }
    }
}

/** Riquadro con lo stato e il tasto: solo quando c'è qualcosa da fare o da sapere. */
@Composable
private fun Azione(ui: UpdateUi, onDownload: () -> Unit, onInstall: () -> Unit) {
    val riga = statusLine(ui) ?: return
    Column(
        Modifier
            .padding(top = 20.dp)
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            riga,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (ui.status is UpdateStatus.Available) FontWeight.SemiBold else FontWeight.Normal,
            color = if (ui.status is UpdateStatus.Error) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
        )
        when (val s = ui.status) {
            is UpdateStatus.Available -> if (ui.canInstall) {
                Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                    Text("Scarica e installa" + (s.release.apk?.let { " · ${formatBytes(it.size)}" } ?: ""))
                }
            }
            is UpdateStatus.Error -> if (s.retry != null && ui.canInstall) {
                Button(onClick = onDownload, modifier = Modifier.fillMaxWidth()) { Text("Riprova") }
            }
            is UpdateStatus.Downloading -> LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            is UpdateStatus.Ready -> {
                Text(
                    "Moneta si chiuderà: riaprila dopo l'installazione.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onInstall, modifier = Modifier.fillMaxWidth()) { Text("Installa") }
            }
            else -> Unit
        }
    }
}
