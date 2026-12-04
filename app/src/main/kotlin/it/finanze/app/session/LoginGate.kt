package it.finanze.app.session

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
