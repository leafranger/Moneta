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
    type == dto.type.code &&
        sourceAmount == dto.sourceAmount &&
        sourceAccountId == dto.sourceAccountId &&
        categoryId == dto.categoryId &&
        (destinationAccountId ?: "0") == (dto.destinationAccountId ?: "0") &&
        (destinationAmount ?: 0L) == (dto.destinationAmount ?: 0L) &&
        abs(time - dto.time) <= TIME_TOLERANCE_S &&
        comment.trim().take(MAX_COMMENT) == dto.comment.trim().take(MAX_COMMENT)

/** Stesso nome di negozio, senza badare a maiuscole e spazi ai bordi. */
fun sameTagName(a: String, b: String): Boolean = a.trim().lowercase() == b.trim().lowercase()
