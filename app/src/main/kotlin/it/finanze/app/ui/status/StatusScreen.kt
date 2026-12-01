package it.finanze.app.ui.status

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.sync.PullSync
import it.finanze.app.sync.SyncState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch

/** Stato della connessione e azioni: sincronizza, sostituisci token, esci e cancella. */
@Composable
fun StatusScreen(
    db: FinanzeDatabase,
    syncState: StateFlow<SyncState>?,
    tokenFingerprint: String?,
    onSyncNow: () -> Unit,
    onReplaceToken: () -> Unit,
    onWipe: () -> Unit,
) {
    val state by (syncState ?: remember { MutableStateFlow(SyncState.Idle) }).collectAsState()
    val lastPull by remember(db) {
        db.metadataDao().observe(PullSync.KEY_LAST_PULL).catch { emit(null) }
    }.collectAsState(initial = null)
    val ui = statusUi(state, lastPull?.toLongOrNull())
    var confirmWipe by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(ui.message)
        tokenFingerprint?.let { Text("Token in uso: $it") }
        Button(onClick = onSyncNow, enabled = state != SyncState.Running) { Text("Sincronizza ora") }
        OutlinedButton(onClick = onReplaceToken) { Text("Sostituisci token") }
        OutlinedButton(onClick = { confirmWipe = true }) { Text("Esci e cancella dati locali") }
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Cancellare i dati locali?") },
            text = { Text("Token e copia dei dati su questo telefono verranno cancellati. I dati sul server restano.") },
            confirmButton = { TextButton(onClick = { confirmWipe = false; onWipe() }) { Text("Cancella") } },
            dismissButton = { TextButton(onClick = { confirmWipe = false }) { Text("Annulla") } },
        )
    }
}
