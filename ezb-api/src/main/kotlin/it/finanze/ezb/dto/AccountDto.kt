package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/**
 * Conto (`AccountInfoResponse`, v2.2.0). `accounts/list.json` restituisce solo i conti di primo
 * livello, con gli eventuali figli in `subAccounts`. `balance` è una stringa in centesimi.
 * category: 1 contanti, 2 conto corrente, 3 carta di credito, 4 virtuale, 5 debito, 6 credito,
 * 7 investimento, 8 risparmio, 9 deposito. type: 1 singolo, 2 con sotto-conti.
 */
@Serializable
data class AccountDto(
    val id: String,
    val name: String,
    val parentId: String = "0",
    val category: Int,
    val type: Int,
    val icon: String = "0",
    val iconType: Int = 0,
    val color: String = "000000",
    val currency: String,
    val balance: String = "0",
    val comment: String = "",
    val displayOrder: Int = 0,
    val isAsset: Boolean = false,
    val isLiability: Boolean = false,
    val hidden: Boolean = false,
    val subAccounts: List<AccountDto> = emptyList(),
)

/** Richiesta di `accounts/add.json` (`AccountCreateRequest`, v2.2.0). Anche qui `clientSessionId` evita duplicati. */
@Serializable
data class AccountCreateDto(
    val name: String,
    val category: Int,
    val type: Int = 1,
    val icon: String,
    val iconType: Int = 0,
    val color: String,
    val currency: String = "EUR",
    val balance: String = "0",
    val balanceTime: Long = 0,
    val comment: String = "",
    val subAccounts: List<AccountCreateDto> = emptyList(),
    val clientSessionId: String,
)
