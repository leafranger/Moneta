package it.finanze.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import it.finanze.app.ui.theme.MonetaTheme

/** Una scheda del selettore a pillola; quelle non [enabled] mostrano "presto". */
data class PillTab(val label: String, val enabled: Boolean = true)

/**
 * Selettore a pillola come [TypeSelector], per le sotto-schede di Conti e Analisi.
 * [selected] è l'indice attivo (-1: nessuno). Le schede disattivate non rispondono al tocco.
 */
@Composable
fun PillTabs(tabs: List<PillTab>, selected: Int, modifier: Modifier = Modifier, compact: Boolean = false, onSelect: (Int) -> Unit = {}) {
    Row(
        modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(4.dp)
            .selectableGroup(),
    ) {
        tabs.forEachIndexed { i, tab ->
            val scelta = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .heightIn(min = if (compact) 32.dp else 48.dp)
                    .clip(CircleShape)
                    .background(if (scelta) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                    .selectable(selected = scelta, enabled = tab.enabled, role = Role.Tab, onClick = { onSelect(i) }),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(
                        tab.label,
                        style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium,
                        fontWeight = if (scelta) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                        color = when {
                            scelta -> MaterialTheme.colorScheme.onPrimary
                            tab.enabled -> MaterialTheme.colorScheme.onSurfaceVariant
                            else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                        },
                    )
                    if (!tab.enabled) {
                        Text(
                            "presto",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                        )
                    }
                }
            }
        }
    }
}

@Preview
@Composable
private fun PillTabsPreview() {
    MonetaTheme {
        Box(Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp)) {
            PillTabs(listOf(PillTab("Conti"), PillTab("Debiti", false), PillTab("Ricorrenze", false)), selected = 0)
        }
    }
}
