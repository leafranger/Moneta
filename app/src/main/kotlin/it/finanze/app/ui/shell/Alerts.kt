package it.finanze.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.sync.SyncState
import it.finanze.app.ui.components.WarningBanner

/** Avviso globale mostrato sopra il contenuto in tutte le schede (spec §7). */
sealed interface Alert {
    /** Il server ha rifiutato il token: serve un token nuovo, le spese locali restano. */
    data class TokenRejected(val detail: String) : Alert

    /** Movimenti in errore o in conflitto: l'elenco è in Impostazioni › Sincronizzazione. */
    data class SyncProblems(val count: Int) : Alert
}

/** Stati di sincronizzazione contati come errori; i conflitti sono [SyncStatus.CONFLICT]. */
val ERROR_STATUSES = listOf(SyncStatus.FAILED, SyncStatus.NEEDS_REVIEW)

/** Token rifiutato prima di tutto; poi errori e conflitti; gli stati normali (offline, in coda) non avvisano. */
fun alertFor(state: SyncState, errorCount: Int, conflictCount: Int): Alert? = when {
    state is SyncState.TokenInvalid -> Alert.TokenRejected(state.detail)
    errorCount + conflictCount > 0 -> Alert.SyncProblems(errorCount + conflictCount)
    else -> null
}

/** Testo dell'avviso e della sua azione. */
fun alertText(alert: Alert): Pair<String, String> = when (alert) {
    is Alert.TokenRejected -> "Il server ha rifiutato il token. Le spese restano qui." to "Rinnova"
    is Alert.SyncProblems ->
        (if (alert.count == 1) "1 movimento da controllare" else "${alert.count} movimenti da controllare") to "Vedi"
}

/** Striscia di avviso: "Rinnova" porta alla sostituzione del token, "Vedi" a Impostazioni › Sincronizzazione. */
@Composable
fun AlertBanner(alert: Alert, onReplaceToken: () -> Unit, onShowSync: () -> Unit, modifier: Modifier = Modifier) {
    val (testo, azione) = alertText(alert)
    WarningBanner(
        text = testo,
        action = azione,
        onAction = when (alert) {
            is Alert.TokenRejected -> onReplaceToken
            is Alert.SyncProblems -> onShowSync
        },
        modifier = modifier,
    )
}
