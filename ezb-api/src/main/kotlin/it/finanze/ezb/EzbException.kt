package it.finanze.ezb

import java.io.IOException

/** Errori dell'adapter. Nessun messaggio contiene il token. */
sealed class EzbException(message: String, cause: Throwable? = null) : Exception(message, cause) {

    /** HTTP 401: token scaduto o revocato. La sync si ferma e l'app chiede un nuovo token. */
    class Unauthorized : EzbException("Token non valido, scaduto o revocato")

    /** Il server ha risposto `success:false`. */
    class Api(val errorCode: Int, val errorMessage: String, val httpStatus: Int) :
        EzbException("Errore ezBookkeeping $errorCode (HTTP $httpStatus): $errorMessage")

    /** Risposta non interpretabile, es. pagina HTML di Traefik con host sbagliato. */
    class UnexpectedResponse(val httpStatus: Int, val contentType: String?) :
        EzbException("Risposta inattesa: HTTP $httpStatus, Content-Type $contentType")

    /** Rete assente, timeout o connessione chiusa. Per le scritture l'esito sul server è sconosciuto. */
    class Network(cause: IOException) : EzbException("Errore di rete: ${cause.javaClass.simpleName}", cause)
}
