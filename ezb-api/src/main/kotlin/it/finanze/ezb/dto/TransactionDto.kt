package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/** Tipo di transazione (`TransactionType` in pkg/models/transaction.go, v2.2.0). */
@Serializable(with = TxTypeSerializer::class)
enum class TxType(val code: Int) { MODIFY_BALANCE(1), INCOME(2), EXPENSE(3), TRANSFER(4) }

object TxTypeSerializer : IntCodeSerializer<TxType>("TxType", TxType.entries.toTypedArray(), { it.code })

/**
 * Transazione come la restituisce il server (`TransactionInfoResponse`, v2.2.0).
 * Gli ID sono stringhe nel JSON (`json:"id,string"`) e restano stringhe qui: mai Long.
 * Importi in centesimi. Gli oggetti annidati (category, tags, pictures…) sono ignorati.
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
)
