package it.finanze.app.data.remote

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.data.local.LOCAL_ACCOUNT_PREFIX
import it.finanze.app.data.local.LOCAL_TAG_PREFIX
import it.finanze.app.data.local.TransactionEntity
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.GeoLocationDto
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.PictureInfoDto
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionModifyDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TxType
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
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
    icon = icon,
    iconType = iconType,
    color = color,
)

fun CategoryDto.toEntity() = CategoryEntity(id, parentId, name, type, hidden, displayOrder, icon, color, iconType)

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
    pictures = pictures.toJson(),
    geoLatitude = geoLocation?.latitude,
    geoLongitude = geoLocation?.longitude,
    editable = editable,
)

/**
 * Richiesta di creazione per una riga locale. [clientSessionId] è il localId: un ritentativo
 * con lo stesso valore non crea un doppione. I tag devono essere già quelli del server.
 */
fun TransactionEntity.toCreateDto(clientSessionId: String): TransactionCreateDto {
    val tag = tagIds.split(",").filter { it.isNotEmpty() }
    check(tag.none { it.startsWith(LOCAL_TAG_PREFIX) }) { "Tag ancora locale nella spesa $localId" }
    checkNoLocalAccount()
    return TransactionCreateDto(
        type = TxType.entries.first { it.code == type },
        categoryId = categoryId,
        time = time,
        utcOffset = utcOffset,
        sourceAccountId = sourceAccountId,
        destinationAccountId = destinationAccountId ?: "0",
        sourceAmount = sourceAmount,
        destinationAmount = destinationAmount ?: 0,
        hideAmount = hideAmount,
        tagIds = tag,
        comment = comment,
        clientSessionId = clientSessionId,
    )
}

/** Richiesta di modifica per una riga già sul server: tag, foto e posizione restano quelli letti dal server. */
fun TransactionEntity.toModifyDto(): TransactionModifyDto {
    val tag = tagIds.split(",").filter { it.isNotEmpty() }
    check(tag.none { it.startsWith(LOCAL_TAG_PREFIX) }) { "Tag ancora locale nella spesa $localId" }
    checkNoLocalAccount()
    return TransactionModifyDto(
        id = checkNotNull(remoteId) { "Spesa $localId senza id sul server" },
        type = TxType.entries.first { it.code == type },
        categoryId = categoryId,
        time = time,
        utcOffset = utcOffset,
        sourceAccountId = sourceAccountId,
        destinationAccountId = destinationAccountId ?: "0",
        sourceAmount = sourceAmount,
        destinationAmount = destinationAmount ?: 0,
        hideAmount = hideAmount,
        tagIds = tag,
        pictureIds = picturesList().map { it.pictureId },
        comment = comment,
        geoLocation = geoLocation(),
    )
}

private fun TransactionEntity.checkNoLocalAccount() =
    check(listOfNotNull(sourceAccountId, destinationAccountId).none { it.startsWith(LOCAL_ACCOUNT_PREFIX) }) {
        "Conto ancora locale nella transazione $localId"
    }

/** Copia della versione del server da conservare in `serverSnapshot` durante un conflitto. */
fun TransactionDto.toSnapshot(): String = Json.encodeToString(TransactionDto.serializer(), this)

/**
 * La riga scaricata dal server ([toEntity]) di nuovo come TransactionDto, per [toSnapshot].
 * Manca solo `timeSequenceId`, che il telefono non usa.
 */
fun TransactionEntity.toServerDto(): TransactionDto = TransactionDto(
    id = checkNotNull(remoteId) { "Spesa $localId senza id sul server" },
    type = TxType.entries.first { it.code == type },
    categoryId = categoryId,
    time = time,
    utcOffset = utcOffset,
    sourceAccountId = sourceAccountId,
    destinationAccountId = destinationAccountId,
    sourceAmount = sourceAmount,
    destinationAmount = destinationAmount,
    hideAmount = hideAmount,
    tagIds = tagIds.split(",").filter { it.isNotEmpty() },
    comment = comment,
    editable = editable,
    pictures = picturesList(),
    geoLocation = geoLocation(),
)

/** Foto della riga, come le ha date il server. */
fun TransactionEntity.picturesList(): List<PictureInfoDto> =
    Json.decodeFromString(ListSerializer(PictureDto.serializer()), pictures)

/** La riga con i dati del server; localId, localUpdatedAt e lo stato di invio restano quelli di prima. */
fun TransactionEntity.applyServer(dto: TransactionDto): TransactionEntity = copy(
    remoteId = dto.id,
    type = dto.type.code,
    categoryId = dto.categoryId,
    time = dto.time,
    utcOffset = dto.utcOffset,
    sourceAccountId = dto.sourceAccountId,
    destinationAccountId = dto.destinationAccountId,
    sourceAmount = dto.sourceAmount,
    destinationAmount = dto.destinationAmount,
    hideAmount = dto.hideAmount,
    tagIds = dto.tagIds.toCsv(),
    comment = dto.comment,
    baseHash = dto.baseHash(),
    pictures = dto.pictures.toJson(),
    geoLatitude = dto.geoLocation?.latitude,
    geoLongitude = dto.geoLocation?.longitude,
    editable = dto.editable,
)

/**
 * Impronta SHA-256 dei campi modificabili, foto e posizione comprese. Due versioni con la stessa
 * impronta sono la stessa transazione per l'utente; tag e foto contano come insieme, non come ordine.
 */
fun TransactionDto.baseHash(): String = canonicalHash(
    type.code, categoryId, time, utcOffset, sourceAccountId, destinationAccountId, sourceAmount,
    destinationAmount, hideAmount, tagIds, comment, pictures.map { it.pictureId }, geoLocation,
)

/** Stessa impronta di [TransactionDto.baseHash], calcolata sui campi della riga locale. */
fun TransactionEntity.contentHash(): String = canonicalHash(
    type, categoryId, time, utcOffset, sourceAccountId, destinationAccountId, sourceAmount,
    destinationAmount, hideAmount, tagIds.split(",").filter { it.isNotEmpty() }, comment,
    picturesList().map { it.pictureId }, geoLocation(),
)

private fun TransactionEntity.geoLocation(): GeoLocationDto? =
    if (geoLatitude != null && geoLongitude != null) GeoLocationDto(geoLatitude, geoLongitude) else null

private fun canonicalHash(
    type: Int, categoryId: String, time: Long, utcOffset: Int, sourceAccountId: String,
    destinationAccountId: String?, sourceAmount: Long, destinationAmount: Long?, hideAmount: Boolean,
    tagIds: List<String>, comment: String, pictureIds: List<String>, geo: GeoLocationDto?,
): String {
    val canonica = listOf(
        type, categoryId, time, utcOffset, sourceAccountId, destinationAccountId ?: "0",
        sourceAmount, destinationAmount ?: 0, hideAmount, tagIds.toCsv(), comment,
        pictureIds.toCsv(), geo?.let { "${it.latitude},${it.longitude}" } ?: "",
    ).joinToString("|")
    return MessageDigest.getInstance("SHA-256").digest(canonica.toByteArray())
        .joinToString("") { "%02x".format(it) }
}

private fun List<PictureInfoDto>.toJson() = Json.encodeToString(ListSerializer(PictureDto.serializer()), this)

private fun List<String>.toCsv() = sorted().joinToString(",")
