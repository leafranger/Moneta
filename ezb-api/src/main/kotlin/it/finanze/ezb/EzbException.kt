package it.finanze.ezb

import java.io.IOException

/** Errori dell'adapter. Nessun messaggio contiene il token. */
sealed class EzbException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /**
     * HTTP 401: token rifiutato. La sync si ferma e l'app chiede un nuovo token.
     * [errorCode] e [errorMessage] sono quelli del server, se li ha mandati: dicono il perché.
     */
    class Unauthorized(val errorCode: Int? = null, val errorMessage: String? = null) :
        EzbException("Token rifiutato dal server" + (errorCode?.let { " (codice $it: ${errorMessage.orEmpty()})" } ?: ""))

    /** Il server ha risposto `success:false`. */
    class Api(val errorCode: Int, val errorMessage: String, val httpStatus: Int) :
        EzbException("Errore ezBookkeeping $errorCode (HTTP $httpStatus): $errorMessage") {

        /** `ErrTransactionNotFound` (205001): la transazione non esiste più sul server. */
        val isNotFound: Boolean get() = errorCode == TRANSACTION_NOT_FOUND

        /** `ErrNothingWillBeUpdated` (200004): la modifica non cambia nulla rispetto al server. */
        val isNothingWillBeUpdated: Boolean get() = errorCode == NOTHING_WILL_BE_UPDATED

        /**
         * `ErrCannotAddTransactionBeforeBalanceModificationTransaction` (205028): il movimento ha una data uguale o
         * precedente al saldo iniziale del conto.
         */
        val isBeforeBalanceModification: Boolean get() = errorCode == BEFORE_BALANCE_MODIFICATION

        private companion object {
            // Codice = categoria * 100000 + sottocategoria * 1000 + indice (pkg/errs/error.go, v2.2.0)
            const val TRANSACTION_NOT_FOUND = 205001
            const val NOTHING_WILL_BE_UPDATED = 200004
            const val BEFORE_BALANCE_MODIFICATION = 205028
        }
    }

    /** Risposta non interpretabile, es. pagina HTML di Traefik con host sbagliato. */
    class UnexpectedResponse(val httpStatus: Int, val contentType: String?) :
        EzbException("Risposta inattesa: HTTP $httpStatus, Content-Type $contentType")

    /** Rete assente, timeout o connessione chiusa. Per le scritture l'esito sul server è sconosciuto. */
    class Network(cause: IOException) : EzbException("Errore di rete: ${cause.javaClass.simpleName}", cause)
}
