package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/**
 * Categoria (`TransactionCategoryInfoResponse`, v2.2.0). type: 1 entrata, 2 uscita, 3 trasferimento.
 * `transaction/categories/list.json` restituisce una mappa tipo → categorie di primo livello,
 * con le sottocategorie in `subCategories`.
 */
@Serializable
data class CategoryDto(
    val id: String,
    val name: String,
    val parentId: String = "0",
    val type: Int,
    val icon: String = "0",
    val iconType: Int = 0,
    val color: String = "000000",
    val comment: String = "",
    val displayOrder: Int = 0,
    val hidden: Boolean = false,
    val subCategories: List<CategoryDto> = emptyList(),
)
