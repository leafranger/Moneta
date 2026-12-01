package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/** Tag (`TransactionTagInfoResponse`, v2.2.0). Il negozio è un tag del gruppo `Luogo`. */
@Serializable
data class TagDto(
    val id: String,
    val name: String,
    val groupId: String = "0",
    val displayOrder: Int = 0,
    val hidden: Boolean = false,
)

/** Richiesta di `transaction/tags/add.json` (`TransactionTagCreateRequest`, v2.2.0). */
@Serializable
data class TagCreateDto(
    val groupId: String,
    val name: String,
)

/** Gruppo di tag (`TransactionTagGroupInfoResponse`, v2.2.0): Luogo, Con chi, Tipo, Occasione. */
@Serializable
data class TagGroupDto(
    val id: String,
    val name: String,
    val displayOrder: Int = 0,
)
