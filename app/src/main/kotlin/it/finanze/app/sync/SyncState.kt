package it.finanze.app.sync

/** Esito dell'ultima sincronizzazione, mostrato nella schermata Stato. */
sealed interface SyncState {
    data object Idle : SyncState
    data object Running : SyncState

    /** Completata; [at] in secondi Unix. */
    data class Done(val at: Long) : SyncState

    /** Server non raggiungibile: fuori casa, Wi-Fi spento o server giù. I dati locali restano. */
    data object Offline : SyncState

    /** Token scaduto o revocato: serve un nuovo token. I dati locali restano. */
    data object TokenInvalid : SyncState

    /** Altro errore; [message] non contiene mai il token. */
    data class Error(val message: String) : SyncState
}
