package it.finanze.app.ui.shell

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Category
import androidx.compose.material.icons.rounded.Group
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Store
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import it.finanze.app.R

/** Voci del menu laterale (spec §14.6); quelle disattivate arrivano nelle fasi successive. */
enum class MenuItem(val label: String, val enabled: Boolean, val icon: ImageVector) {
    SETTINGS("Impostazioni", true, Icons.Rounded.Settings),
    SYNC("Sincronizzazione", true, Icons.Rounded.Sync),
    UPDATES("Aggiornamenti", true, Icons.Rounded.SystemUpdate),
    CATEGORIES("Categorie", false, Icons.Rounded.Category),
    PLACES("Negozi", false, Icons.Rounded.Store),
    PEOPLE("Persone", false, Icons.Rounded.Group),
    AI("Modello AI", false, Icons.Rounded.AutoAwesome),
}

/**
 * Etichetta a destra della voce: "N in coda" per la sincronizzazione, "nuova" per gli aggiornamenti
 * quando c'è una versione più nuova, "presto" per le voci disattivate.
 */
fun menuBadge(item: MenuItem, pending: Int, updateAvailable: Boolean = false): String? = when {
    !item.enabled -> "presto"
    item == MenuItem.SYNC && pending > 0 -> "$pending in coda"
    item == MenuItem.UPDATES && updateAvailable -> "nuova"
    else -> null
}

/** Nome nell'intestazione del menu: il nickname del profilo, o "Moneta" se manca. */
fun profileName(nickname: String?): String = nickname?.takeIf { it.isNotBlank() } ?: "Moneta"

/** Contenuto del menu laterale: intestazione con foto del profilo, nome e stato di connessione, voci e "Blocca ora". */
@Composable
fun DrawerMenu(
    nome: String,
    statoConnessione: String,
    pending: Int,
    onItem: (MenuItem) -> Unit,
    onLock: () -> Unit,
    updateAvailable: Boolean = false,
) {
    ModalDrawerSheet(drawerContainerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Image(
                painterResource(R.drawable.profilo_drago),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(48.dp).clip(CircleShape),
            )
            Spacer(Modifier.width(14.dp))
            Column {
                Text(nome, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(statoConnessione, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        MenuItem.entries.forEach { RigaMenu(it.label, it.icon, menuBadge(it, pending, updateAvailable), it.enabled) { onItem(it) } }
        Spacer(Modifier.weight(1f))
        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceContainerHigh)
        RigaMenu("Blocca ora", Icons.Rounded.Lock, null, true, onLock)
        Spacer(Modifier.size(12.dp))
    }
}

@Composable
private fun RigaMenu(testo: String, icona: ImageVector, badge: String?, enabled: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .alpha(if (enabled) 1f else 0.5f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icona, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(16.dp))
        Text(testo, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        badge?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}
