package it.finanze.app.ui.accounts

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.People
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.domain.PeopleOrder
import it.finanze.app.domain.PersonRow
import it.finanze.app.domain.balanceWords
import it.finanze.app.domain.people
import it.finanze.app.domain.personColor
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.PersonIcon
import it.finanze.app.ui.components.PillTab
import it.finanze.app.ui.components.PillTabs
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.theme.AmountStyle
import it.finanze.app.ui.theme.MonetaColors

private val ORDINI = listOf(PillTab("A–Z"), PillTab("Saldo"))

/**
 * Scheda Debiti: le persone con il saldo visto da loro (negativo = ti deve), ordinabili. Niente totali in alto.
 * Il pulsante + apre la nuova persona, un tocco sulla riga la pagina della persona.
 */
@Composable
fun DebtsTab(
    accounts: List<AccountEntity>,
    order: PeopleOrder,
    onOrder: (PeopleOrder) -> Unit,
    onOpenPerson: (String) -> Unit,
    onNewPerson: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val righe = remember(accounts, order) { people(accounts, order) }
    Box(modifier.fillMaxSize()) {
        if (righe.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(horizontal = 16.dp), contentAlignment = Alignment.Center) {
                EmptyState(Icons.Rounded.People, "Nessuna persona", "Tocca + per aggiungerne una.")
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Ordina", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    PillTabs(ORDINI, selected = order.ordinal, onSelect = { onOrder(PeopleOrder.entries[it]) })
                }
                LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(righe, key = { it.id }) { RigaPersona(it) { onOpenPerson(it.id) } }
                    // Spazio perché il pulsante non copra l'ultima riga
                    item(key = "fondo") { Spacer(Modifier.height(88.dp)) }
                }
            }
        }
        FloatingActionButton(
            onClick = onNewPerson,
            modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
        ) { Icon(Icons.Rounded.Add, contentDescription = "Nuova persona") }
    }
}

/** Colore del saldo mostrato: ti deve lime, gli devi arancio, in pari neutro. Sempre con le parole accanto. */
@Composable
internal fun balanceColor(shown: Long): Color = when {
    shown < 0 -> MaterialTheme.colorScheme.secondary
    shown > 0 -> MonetaColors.DebtText
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
private fun RigaPersona(riga: PersonRow, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .alpha(if (riga.shownCents == 0L) 0.55f else 1f)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PersonIcon(riga.glyph, personColor(riga.colorHex))
        Spacer(Modifier.width(12.dp))
        Text(riga.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Column(horizontalAlignment = Alignment.End, modifier = Modifier.padding(start = 10.dp)) {
            val colore = balanceColor(riga.shownCents)
            Text(
                formatCents(riga.shownCents, signed = true),
                style = AmountStyle.copy(fontSize = MaterialTheme.typography.bodyLarge.fontSize),
                color = colore,
            )
            Text(balanceWords(riga.shownCents), style = MaterialTheme.typography.labelSmall, color = colore)
        }
    }
}
