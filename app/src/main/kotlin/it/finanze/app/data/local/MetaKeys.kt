package it.finanze.app.data.local

/** Chiavi della tabella `metadata` usate per le preferenze dell'utente. */
object MetaKeys {
    const val DEFAULT_ACCOUNT = "pref_default_account"
    const val PINNED_QUICK = "pref_pinned_quick"
    const val NO_DIRECT_SAVE = "pref_no_direct_save"

    /** Ultimo errore dell'invio (rifiuto o esito sconosciuto non di rete); tolto quando la coda si svuota senza errori. */
    const val LAST_PUSH_ERROR = "last_push_error"
}
