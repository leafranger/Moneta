package it.finanze.app.ui.conflict

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.SyncProblem
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.finanze.app.domain.Items
import it.finanze.app.ui.components.MonetaTopBar
import it.finanze.app.ui.components.TopBarNav
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.MonetaColors
import it.finanze.app.ui.transactions.TxDetail
import it.finanze.ezb.dto.TxType

/**
 * Conflitto (layout B): la versione del telefono e quella del server, una sopra l'altra, con "Tieni questa"
 * sotto ciascuna; in giallo ciò che cambia. Se il server l'ha cancellata la scheda del server lo dice e i
 * pulsanti diventano "Ripristina dal telefono" e "Cancella anche qui". A scelta fatta la transazione non è
 * più in conflitto e la pagina si chiude da sola.
 */
@Composable
fun ConflictScreen(vm: ConflictViewModel, onBack: () -> Unit, modifier: Modifier = Modifier) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var visto by remember { mutableStateOf(false) }
    LaunchedEffect(ui) {
        if (ui != null) visto = true else if (visto) onBack()
    }

    Column(modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        MonetaTopBar("Conflitto", TopBarNav.BACK, onBack)
        val u = ui ?: return@Column
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                Modifier.fillMaxWidth().background(MonetaColors.AlertBg, RoundedCornerShape(14.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.SyncProblem, contentDescription = null, tint = MonetaColors.AlertText, modifier = Modifier.size(18.dp))
                Text(
                    if (u.serverDeleted) "Cancellata nella web UI" else "Cambiata sia qui sia sul server",
                    style = MaterialTheme.typography.bodySmall,
                    color = MonetaColors.AlertText,
                )
            }
            Scheda(
                titolo = "SUL TELEFONO",
                dettaglio = u.local,
                differing = u.differing,
                azione = if (u.serverDeleted) "Ripristina dal telefono" else "Tieni questa",
                primaria = true,
                onAzione = vm::keepLocal,
            )
            Scheda(
                titolo = "SUL SERVER",
                dettaglio = u.server,
                differing = u.differing,
                azione = if (u.serverDeleted) "Cancella anche qui" else "Tieni questa",
                primaria = false,
                onAzione = vm::keepServer,
            )
        }
    }
}

/**
 * Una versione intera: importo, Cosa, categoria, "conto · quando · tag" e, se servono, foto, importo nascosto
 * e posizione; [dettaglio] null = cancellata sul server.
 */
@Composable
private fun Scheda(
    titolo: String,
    dettaglio: TxDetail?,
    differing: Set<String>,
    azione: String,
    primaria: Boolean,
    onAzione: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    fun colore(campo: String, normale: Color) = if (campo in differing) MonetaColors.Waiting else normale
    Column(
        Modifier.fillMaxWidth().background(cs.surfaceContainer, RoundedCornerShape(16.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(titolo, style = MaterialTheme.typography.labelMedium, color = cs.onSurfaceVariant)
        if (dettaglio == null) {
            Text("Cancellata nella web UI", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(vertical = 8.dp))
        } else {
            val riga = dettaglio.row
            Text(riga.amountText, style = AmountStyle.copy(fontSize = 18.sp), color = colore("amount", cs.onSurface))
            Items.itemOf(riga.tx.comment)?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colore("item", cs.onSurface)) }
            (dettaglio.categoryPath ?: if (riga.tx.type == TxType.TRANSFER.code) "Trasferimento" else null)?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = colore("category", cs.onSurface))
            }
            Text(
                listOfNotNull(
                    dettaglio.place,
                    if (dettaglio.destination != null) "${dettaglio.account} → ${dettaglio.destination}" else dettaglio.account,
                    dettaglio.whenText,
                    dettaglio.tags.joinToString(", ").ifEmpty { null },
                ).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = if (differing.any { it in DETTAGLI }) MonetaColors.Waiting else cs.onSurfaceVariant,
            )
            // Foto, importo nascosto e posizione: si vedono se ci sono o se cambiano fra le due versioni
            val extra = listOfNotNull(
                dettaglio.pictures.size.takeIf { it > 0 || "pictures" in differing }
                    ?.let { if (it == 0) "Nessuna foto" else if (it == 1) "1 foto" else "$it foto" },
                (if (riga.tx.hideAmount) "Importo nascosto" else "Importo visibile")
                    .takeIf { riga.tx.hideAmount || "hideAmount" in differing },
                (if (riga.tx.geoLatitude != null) "Con posizione" else "Senza posizione")
                    .takeIf { riga.tx.geoLatitude != null || "position" in differing },
            )
            if (extra.isNotEmpty()) {
                Text(
                    extra.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = if (differing.any { it in EXTRA }) MonetaColors.Waiting else cs.onSurfaceVariant,
                )
            }
        }
        val modificatore = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        if (primaria) Button(onClick = onAzione, modifier = modificatore) { Text(azione) }
        else OutlinedButton(onClick = onAzione, modifier = modificatore) { Text(azione) }
    }
}

/** Campi della riga "conto · quando · tag": se uno cambia, la riga è in giallo. */
private val DETTAGLI = setOf("place", "account", "when", "tags")

/** Campi della riga "foto · importo nascosto · posizione": se uno cambia, la riga è in giallo. */
private val EXTRA = setOf("pictures", "hideAmount", "position")
