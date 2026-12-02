package it.finanze.app.ui.analysis

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Insights
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.components.EmptyState
import it.finanze.app.ui.components.PillTab
import it.finanze.app.ui.components.PillTabs

private val SCHEDE = listOf("Uscite", "Entrate", "Persone", "Abitudini").map { PillTab(it, enabled = false) }

/** Scheda Analisi in attesa dei grafici (fase successiva): le sotto-schede si vedono ma sono disattivate. */
@Composable
fun AnalysisPlaceholder(onOpenMenu: () -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onOpenMenu) {
                Icon(Icons.Rounded.Menu, contentDescription = "Menu", tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PillTabs(SCHEDE, selected = -1, modifier = Modifier.weight(1f))
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            EmptyState(
                Icons.Rounded.Insights,
                "Analisi in arrivo",
                "Grafici di uscite, entrate, persone e abitudini, con confronto col periodo precedente.",
            )
        }
    }
}
