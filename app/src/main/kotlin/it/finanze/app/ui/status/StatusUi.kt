package it.finanze.app.ui.status

import it.finanze.app.sync.SyncState
import it.finanze.app.ui.formatLocal

/** Testo della schermata Stato e azioni da mostrare. */
data class StatusUi(val message: String, val showReplaceToken: Boolean)

/** @param lastPull ultimo pull riuscito in secondi Unix, null se mai fatto. */
fun statusUi(state: SyncState, lastPull: Long?): StatusUi = when (state) {
    SyncState.Idle -> StatusUi(lastPull?.let { "Ultimo aggiornamento: ${formatLocal(it)}" } ?: "Non ancora sincronizzato", false)
    SyncState.Running -> StatusUi("Sincronizzazione in corso…", false)
    is SyncState.Done -> StatusUi("Aggiornato il ${formatLocal(state.at)}", false)
    SyncState.Offline -> StatusUi(
        "Fuori casa o server spento: " + (lastPull?.let { "dati locali del ${formatLocal(it)}" } ?: "nessun dato scaricato"),
        false,
    )
    is SyncState.TokenInvalid -> StatusUi(
        "Token non più valido: inseriscine uno nuovo" + (if (state.detail.isNotEmpty()) " (${state.detail})" else ""),
        true,
    )
    is SyncState.Error -> StatusUi("Errore: ${state.message}", false)
}
