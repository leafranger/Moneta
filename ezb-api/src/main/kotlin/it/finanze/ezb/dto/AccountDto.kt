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

/**
 * Richiesta di `accounts/add.json` (`AccountCreateRequest`, v2.2.0). Anche qui `clientSessionId` evita duplicati.
 *
 * Verificato sul sorgente v2.2.0 (`AccountCreateHandler`, `pkg/api/accounts.go`): con un conto singolo e `balance`
 * diverso da 0, `balanceTime` deve essere > 0 (`ErrAccountBalanceTimeNotSet`); con `balance` 0 si può lasciare 0.
 * Il saldo iniziale diventa un movimento "modifica saldo" a quella data, e il server rifiuta poi ogni movimento del conto
 * con una data uguale o precedente (`ErrCannotAddTransactionBeforeBalanceModificationTransaction`, 205028): Moneta
 * manda il 2000-01-01 00:00 UTC (946684800), così i movimenti con una data passata restano possibili.
 * `iconType` = 1 è accettato (`isAccountsIconTypeValid`) solo se l'icona personalizzata esiste ed è dell'utente.
 */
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

/**
 * Richiesta di `accounts/modify.json` (`AccountModifyRequest`, v2.2.0). Obbligatori `id`, `name` (max 64), `category`,
 * `icon` (almeno 1), `iconType` (0-1), `color` (6 cifre esadecimali), `comment` (max 255) e `hidden` (non è un
 * puntatore: va rimandato com'è). Il saldo non si modifica da qui (`ErrNotSupportedChangeBalance`) e la valuta si omette:
 * per questo mancano `balance`, `balanceTime` e `currency`. `clientSessionId` non è letto da questo endpoint.
 */
@Serializable
data class AccountModifyDto(
    val id: String,
    val name: String,
    val category: Int,
    val icon: String,
    val iconType: Int = 0,
    val color: String,
    val comment: String = "",
    val hidden: Boolean,
    val clientSessionId: String = "",
)
