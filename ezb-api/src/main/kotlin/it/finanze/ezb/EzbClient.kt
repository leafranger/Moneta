package it.finanze.ezb

import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionDto
import kotlinx.serialization.builtins.ListSerializer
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
     * Tutte le transazioni tra [startUnix] e [endUnix], in secondi Unix
     * (`TransactionListAllHandler` v2.2.0 li converte con GetMin/MaxTransactionTimeFromUnixTime).
     */
    suspend fun transactionsBetween(startUnix: Long, endUnix: Long): List<TransactionDto> =
        http.get(
            "transactions/list/all.json",
            mapOf("start_time" to startUnix.toString(), "end_time" to endUnix.toString()),
            ListSerializer(TransactionDto.serializer()),
        )

    suspend fun transaction(id: String): TransactionDto =
        http.get("transactions/get.json", mapOf("id" to id), TransactionDto.serializer())
}
