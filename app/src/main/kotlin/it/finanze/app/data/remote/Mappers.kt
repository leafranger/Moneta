package it.finanze.app.data.remote

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TransactionDto
import java.security.MessageDigest

/**
 * Conto con i suoi sotto-conti, in una lista piatta (prima il padre). Il legame padre-figlio
 * viene dalla struttura annidata della risposta, che è l'informazione certa.
 */
fun AccountDto.flatten(parentOverride: String? = null): List<AccountEntity> =
    listOf(toEntity(parentOverride ?: parentId)) + subAccounts.flatMap { it.flatten(id) }

private fun AccountDto.toEntity(parent: String) = AccountEntity(
    id = id,
    parentId = parent,
    name = name,
    category = category,
    currency = currency,
    balanceCents = balance.toLongOrNull()
        ?: throw IllegalArgumentException("Saldo non numerico per il conto $id"),
    isAsset = isAsset,
    isLiability = isLiability,
    hidden = hidden,
    displayOrder = displayOrder,
)

fun CategoryDto.toEntity() = CategoryEntity(id, parentId, name, type, hidden, displayOrder, icon, color)

fun TagDto.toEntity() = TagEntity(id, name, groupId, hidden, displayOrder)

fun TagGroupDto.toEntity() = TagGroupEntity(id, name, displayOrder)

fun TemplateDto.toEntity() = TemplateEntity(
    id = id,
    templateType = templateType.code,
    name = name,
    type = type.code,
    categoryId = categoryId,
    sourceAccountId = sourceAccountId,
    destinationAccountId = destinationAccountId,
    amountCents = sourceAmount,
    tagIds = tagIds.toCsv(),
    comment = comment,
    frequencyType = scheduledFrequencyType,
    frequency = scheduledFrequency,
    nextScheduledTime = nextScheduledTime,
    hidden = hidden,
    displayOrder = displayOrder,
)

/** Transazione appena scaricata dal server: stato `synced`, impronta della versione server. */
fun TransactionDto.toEntity(localId: String, now: Long) = TransactionEntity(
    localId = localId,
    remoteId = id,
    type = type.code,
    categoryId = categoryId,
    time = time,
    utcOffset = utcOffset,
    sourceAccountId = sourceAccountId,
    destinationAccountId = destinationAccountId,
    sourceAmount = sourceAmount,
    destinationAmount = destinationAmount,
    hideAmount = hideAmount,
    tagIds = tagIds.toCsv(),
    comment = comment,
    syncStatus = SyncStatus.SYNCED,
    baseHash = baseHash(),
    localUpdatedAt = now,
)

/**
 * Impronta SHA-256 dei campi modificabili. Due versioni con la stessa impronta sono la stessa
 * transazione per l'utente; i tag contano come insieme, non come ordine.
 */
fun TransactionDto.baseHash(): String {
    val canonica = listOf(
        type.code, categoryId, time, utcOffset, sourceAccountId, destinationAccountId ?: "0",
        sourceAmount, destinationAmount ?: 0, hideAmount, tagIds.toCsv(), comment,
    ).joinToString("|")
    return MessageDigest.getInstance("SHA-256").digest(canonica.toByteArray())
        .joinToString("") { "%02x".format(it) }
}

private fun List<String>.toCsv() = sorted().joinToString(",")
