package it.finanze.app.sync

import it.finanze.app.data.local.TransactionEntity
import it.finanze.ezb.dto.TransactionDto
import kotlin.math.abs

/** Il server tronca il commento a 255 caratteri. */
private const val MAX_COMMENT = 255

/** Scarto massimo d'orario, in secondi, tra la spesa locale e quella trovata sul server. */
private const val TIME_TOLERANCE_S = 60L

/**
 * Vero se [dto] è la stessa spesa di questa riga, per riconoscere un invio andato a buon fine
 * di cui non abbiamo ricevuto la risposta. I tag non contano; la destinazione null vale "0".
 */
fun TransactionEntity.matches(dto: TransactionDto): Boolean =
    sameExpense(type, sourceAmount, sourceAccountId, categoryId, destinationAccountId, time, comment,
        dto.type.code, dto.sourceAmount, dto.sourceAccountId, dto.categoryId, dto.destinationAccountId, dto.time, dto.comment)

/** Come [matches] per un DTO, ma con la riga già mappata ([other] è la copia del server). */
fun TransactionEntity.matches(other: TransactionEntity): Boolean =
    sameExpense(type, sourceAmount, sourceAccountId, categoryId, destinationAccountId, time, comment,
        other.type, other.sourceAmount, other.sourceAccountId, other.categoryId, other.destinationAccountId, other.time, other.comment)

private fun sameExpense(
    type: Int, amount: Long, source: String, category: String, destination: String?, time: Long, comment: String,
    otherType: Int, otherAmount: Long, otherSource: String, otherCategory: String, otherDestination: String?,
    otherTime: Long, otherComment: String,
): Boolean =
    type == otherType &&
        amount == otherAmount &&
        source == otherSource &&
        category == otherCategory &&
        (destination ?: "0") == (otherDestination ?: "0") &&
        abs(time - otherTime) <= TIME_TOLERANCE_S &&
        comment.trim().take(MAX_COMMENT) == otherComment.trim().take(MAX_COMMENT)

/** Stesso nome di negozio, senza badare a maiuscole e spazi ai bordi. */
fun sameTagName(a: String, b: String): Boolean = a.trim().lowercase() == b.trim().lowercase()
