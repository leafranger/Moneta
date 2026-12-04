package it.finanze.app.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Il blocco per cui l'utente ha scelto "Accedi senza login" o è uscito. Vive nel contenitore dell'app, non
 * nell'Activity: girare il telefono ricrea l'Activity ma non deve far ricomparire il login.
 */
class LoginSkip {
    private val _epoch = MutableStateFlow<Int?>(null)

    /** Epoca di blocco ([it.finanze.app.security.AppLock.lockEpoch]) per cui si salta il login; null se nessuna. */
    val epoch: StateFlow<Int?> = _epoch.asStateFlow()

    fun skip(lockEpoch: Int) {
        _epoch.value = lockEpoch
    }

    /** Il login può tornare a comparire (ad esempio dopo "Accedi" dal profilo). */
    fun clear() {
        _epoch.value = null
    }
}

/** Decide quando mostrare la schermata di login prima della Home. */
object LoginGate {
    /**
     * Vero se non c'è una sessione valida ([SessionStatus.None] o [SessionStatus.Expired]), l'utente
     * non ha scelto "Accedi senza login" in questo blocco ([skippedEpoch] diverso da [lockEpoch]) e
     * non c'è una pagina a metà ([atSafePoint]).
     */
    fun mustShow(status: SessionStatus, skippedEpoch: Int?, lockEpoch: Int, atSafePoint: Boolean): Boolean =
        status !is SessionStatus.Valid && skippedEpoch != lockEpoch && atSafePoint
}
