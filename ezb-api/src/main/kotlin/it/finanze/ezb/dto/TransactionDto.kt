package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/** Tipo di transazione (`TransactionType` in pkg/models/transaction.go, v2.2.0). */
@Serializable(with = TxTypeSerializer::class)
enum class TxType(val code: Int) { MODIFY_BALANCE(1), INCOME(2), EXPENSE(3), TRANSFER(4) }

object TxTypeSerializer : IntCodeSerializer<TxType>("TxType", TxType.entries.toTypedArray(), { it.code })

/** Posizione di una transazione (`TransactionGeoLocationResponse/Request`, v2.2.0). */
@Serializable
data class GeoLocationDto(val latitude: Double, val longitude: Double)

/**
 * Foto di una transazione (`TransactionPictureInfoBasicResponse`, v2.2.0): `pictureId` (stringa) e
 * `originalUrl`. Stessa forma di [PictureDto], che ne nasconde l'URL dal `toString`.
 *
 * Fatti confermati sul sorgente v2.2.0:
 * - `originalUrl` è `<RootUrl>pictures/<id>.<estensione>`; il server aggiunge `?token=` (token di sola
 *   foto `.p`, derivato, vale 1 ora per tutte le foto dell'utente) **solo se la richiesta usa una sessione**.
 *   Con un token API il token manca, ed è così che queste righe arrivano nel database: senza `?token=`.
 * - La rotta `/pictures/:fileName` autentica solo con `?token=` nella query e **rifiuta i token API**
 *   (`ErrCurrentInvalidTokenType`). Dalla fase 3a l'app scarica le foto con la sessione
 *   (`EzbSessionClient`, `ImageSync`): ricava il token `.p` da una risposta con la sessione e tiene di
 *   `originalUrl` solo il percorso ([it.finanze.ezb.SignedUrls]).
 * - `with_pictures` è accettato da `transactions/get.json` e `transactions/list/all.json`; le foto escono
 *   solo se il server ha le foto attive (`EnableTransactionPictures`).
 * - `modify.json` con `pictureIds` omesso **toglie** le foto; con `geoLocation` omessa **azzera** la posizione:
 *   ogni modifica deve rimandare entrambi i valori letti dal server.
 * - Codici d'errore: transazione inesistente 205001, nulla da aggiornare 200004.
 */
typealias PictureInfoDto = PictureDto

/**
 * Transazione come la restituisce il server (`TransactionInfoResponse`, v2.2.0).
 * Gli ID sono stringhe nel JSON (`json:"id,string"`) e restano stringhe qui: mai Long.
 * Importi in centesimi. Gli oggetti annidati (category, tags…) sono ignorati; le foto e la posizione no.
 */
@Serializable
data class TransactionDto(
    val id: String,
    val timeSequenceId: String = "",
    val type: TxType,
    val categoryId: String = "0",
    val time: Long,
    val utcOffset: Int = 0,
    val sourceAccountId: String,
    val destinationAccountId: String? = null,
    val sourceAmount: Long,
    val destinationAmount: Long? = null,
    val hideAmount: Boolean = false,
    val tagIds: List<String> = emptyList(),
    val comment: String = "",
    val editable: Boolean = false,
    val pictures: List<PictureInfoDto> = emptyList(),
    val geoLocation: GeoLocationDto? = null,
)

/**
 * Richiesta di `transactions/add.json`. `clientSessionId` = localId della transazione sul telefono:
 * se il server ha il controllo duplicati attivo, un nuovo invio con lo stesso valore restituisce
 * la transazione già creata invece di crearne un'altra.
 */
@Serializable
data class TransactionCreateDto(
    val type: TxType,
    val categoryId: String,
    val time: Long,
    val utcOffset: Int,
    val sourceAccountId: String,
    val destinationAccountId: String = "0",
    val sourceAmount: Long,
    val destinationAmount: Long = 0,
    val hideAmount: Boolean = false,
    val tagIds: List<String> = emptyList(),
    val pictureIds: List<String> = emptyList(),
    val comment: String = "",
    val clientSessionId: String,
)

/** Richiesta di `transactions/modify.json`: come la creazione, più `id` e senza `clientSessionId`. */
@Serializable
data class TransactionModifyDto(
    val id: String,
    val type: TxType,
    val categoryId: String,
    val time: Long,
    val utcOffset: Int,
    val sourceAccountId: String,
    val destinationAccountId: String = "0",
    val sourceAmount: Long,
    val destinationAmount: Long = 0,
    val hideAmount: Boolean = false,
    val tagIds: List<String> = emptyList(),
    val pictureIds: List<String> = emptyList(),
    val comment: String = "",
    /** Va sempre rimandata se la transazione ne ha una: omessa, il server la azzera. */
    val geoLocation: GeoLocationDto? = null,
)
