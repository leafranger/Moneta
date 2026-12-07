package it.finanze.ezb

import it.finanze.ezb.dto.AccountCreateDto
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.AccountModifyDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.EzbJson
import it.finanze.ezb.dto.PictureDto
import it.finanze.ezb.dto.TagCreateDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TransactionModifyDto
import it.finanze.ezb.dto.UserInfoDto
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer

/**
 * Unico punto dell'app che conosce le API di ezBookkeeping 2.2.0.
 * Ogni metodo lancia [EzbException] in caso di errore.
 */
class EzbClient(config: EzbConfig, logger: ((String) -> Unit)? = null) {

    private val http = HttpCore(config, logger)

    /** `systems/version.json`: il result è una mappa con `version`, `commitHash`, `buildTime`. */
    suspend fun serverVersion(): String =
        http.get("systems/version.json", emptyMap(), MapSerializer(String.serializer(), String.serializer()))["version"]
            ?: throw EzbException.UnexpectedResponse(200, "application/json")

    /** Utente del token (accetta anche il token API): serve a mostrare il nome nel profilo. */
    suspend fun profile(): UserInfoDto =
        http.get("users/profile/get.json", emptyMap(), UserInfoDto.serializer())

    /** Conti di primo livello, con i figli in `subAccounts`. */
    suspend fun accounts(): List<AccountDto> =
        http.get("accounts/list.json", emptyMap(), ListSerializer(AccountDto.serializer()))

    /**
     * Tutte le categorie (genitori e sottocategorie) in una lista piatta.
     * Il server le restituisce raggruppate per tipo e annidate in `subCategories`.
     */
    suspend fun categories(): List<CategoryDto> {
        val perTipo = http.get(
            "transaction/categories/list.json",
            emptyMap(),
            MapSerializer(String.serializer(), ListSerializer(CategoryDto.serializer())),
        )
        return perTipo.values.flatten().flatMap { listOf(it) + it.subCategories }
    }

    suspend fun tags(): List<TagDto> =
        http.get("transaction/tags/list.json", emptyMap(), ListSerializer(TagDto.serializer()))

    suspend fun tagGroups(): List<TagGroupDto> =
        http.get("transaction/tags/groups/list.json", emptyMap(), ListSerializer(TagGroupDto.serializer()))

    /** Template NORMAL (spese rapide) o SCHEDULE (ricorrenze del server). */
    suspend fun templates(type: TemplateType): List<TemplateDto> =
        http.get(
            "transaction/templates/list.json",
            mapOf("template_type" to type.code.toString()),
            ListSerializer(TemplateDto.serializer()),
        )

    /**
     * Tutte le transazioni tra [startUnix] e [endUnix], con le foto (`with_pictures=true`), in secondi Unix
     * (`TransactionListAllHandler` v2.2.0 li converte con GetMin/MaxTransactionTimeFromUnixTime).
     */
    suspend fun transactionsBetween(startUnix: Long, endUnix: Long): List<TransactionDto> =
        http.get(
            "transactions/list/all.json",
            mapOf("start_time" to startUnix.toString(), "end_time" to endUnix.toString(), "with_pictures" to "true"),
            ListSerializer(TransactionDto.serializer()),
        )

    /**
     * Tutte le transazioni del conto [id], da sempre: `account_ids=<id>` con `start_time=0` e `end_time=0`.
     * `TransactionListAllHandler` v2.2.0 mette limiti di tempo solo per valori maggiori di 0: con 0 non ci sono limiti
     * e arriva tutto lo storico. Con un solo conto un trasferimento arriva una volta, come gamba di partenza (la gamba
     * d'arrivo diventa quella di partenza); le correzioni di saldo (`MODIFY_BALANCE`) ci sono.
     */
    suspend fun transactionsOfAccount(id: String): List<TransactionDto> =
        http.get(
            "transactions/list/all.json",
            mapOf("account_ids" to id, "start_time" to "0", "end_time" to "0"),
            ListSerializer(TransactionDto.serializer()),
        )

    /** Una transazione, con le sue foto (`with_pictures=true`). */
    suspend fun transaction(id: String): TransactionDto =
        http.get("transactions/get.json", mapOf("id" to id, "with_pictures" to "true"), TransactionDto.serializer())

    // --- Scritture: mai ritentate qui. Dopo EzbException.Network l'esito sul server è sconosciuto. ---

    /**
     * Crea una transazione. Ritentare solo con lo stesso `clientSessionId` (vedi design §8).
     * Esito sconosciuto sul server dopo [EzbException.Network] **e** dopo l'annullamento della
     * coroutine (CancellationException) a richiesta già partita: il Sync Engine li tratta allo stesso modo.
     */
    suspend fun addTransaction(req: TransactionCreateDto): TransactionDto =
        http.postJson("transactions/add.json", encode(TransactionCreateDto.serializer(), req), TransactionDto.serializer())

    suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto =
        http.postJson("transactions/modify.json", encode(TransactionModifyDto.serializer(), req), TransactionDto.serializer())

    suspend fun deleteTransaction(id: String) {
        http.postJson("transactions/delete.json", idBody(id), Boolean.serializer())
    }

    /** Crea un tag; per un negozio nuovo [groupId] è il gruppo `Luogo`. */
    suspend fun addTag(name: String, groupId: String): TagDto =
        http.postJson("transaction/tags/add.json", encode(TagCreateDto.serializer(), TagCreateDto(groupId, name)), TagDto.serializer())

    /** Crea un conto, es. il conto credito/debito di una persona. */
    suspend fun addAccount(req: AccountCreateDto): AccountDto =
        http.postJson("accounts/add.json", encode(AccountCreateDto.serializer(), req), AccountDto.serializer())

    /** Un conto (`accounts/get.json`), con l'icona e il colore del server. */
    suspend fun account(id: String): AccountDto =
        http.get("accounts/get.json", mapOf("id" to id), AccountDto.serializer())

    /** Modifica nome, icona, colore, commento e visibilità di un conto; il saldo non si cambia da qui. */
    suspend fun modifyAccount(req: AccountModifyDto): AccountDto =
        http.postJson("accounts/modify.json", encode(AccountModifyDto.serializer(), req), AccountDto.serializer())

    /**
     * Elimina un conto (`accounts/delete.json`). `DeleteAccount` v2.2.0 lo rifiuta con 204013 se ha transazioni
     * diverse dalla sola correzione del saldo iniziale (o un template che lo usa); un conto già eliminato dà 204001.
     */
    suspend fun deleteAccount(id: String): Boolean =
        http.postJson("accounts/delete.json", idBody(id), Boolean.serializer())

    /**
     * Carica la foto di uno scontrino con il token API (campo multipart `picture`). L'app carica con la sessione:
     * vedi [EzbSessionClient.uploadPicture], con i fatti verificati sulla v2.2.0.
     */
    suspend fun uploadPicture(bytes: ByteArray, fileName: String, mime: String): PictureDto =
        http.postMultipart("transaction/pictures/upload.json", "picture", bytes, fileName, mime, PictureDto.serializer())

    private fun <T> encode(ser: KSerializer<T>, value: T): JsonElement = EzbJson.encodeToJsonElement(ser, value)

    private fun idBody(id: String): JsonElement = JsonObject(mapOf("id" to JsonPrimitive(id)))
}
