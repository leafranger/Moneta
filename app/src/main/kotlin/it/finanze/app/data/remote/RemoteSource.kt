package it.finanze.app.data.remote

import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionDto
import it.finanze.ezb.dto.TransactionModifyDto
import it.finanze.ezb.dto.UserInfoDto

/** Quello che la sync legge dal server. Nei test si sostituisce con un server finto. */
interface RemoteSource {
    suspend fun version(): String
    suspend fun accounts(): List<AccountDto>
    suspend fun categories(): List<CategoryDto>
    suspend fun tags(): List<TagDto>
    suspend fun tagGroups(): List<TagGroupDto>
    suspend fun templates(type: TemplateType): List<TemplateDto>
    suspend fun transactionsBetween(start: Long, end: Long): List<TransactionDto>

    /** Una transazione con le sue foto; null se il server non la trova più. */
    suspend fun transaction(id: String): TransactionDto?

    /** Profilo dell'utente del token; null se la sorgente non lo dà. */
    suspend fun profile(): UserInfoDto? = null
}

/** Quello che l'invio scrive sul server. Nei test si sostituisce con un server finto. */
interface RemoteWriter {
    suspend fun addTransaction(req: TransactionCreateDto): TransactionDto
    suspend fun addTag(name: String, groupId: String): TagDto
    suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto
    suspend fun deleteTransaction(id: String)
}

class EzbRemoteSource(private val client: EzbClient) : RemoteSource, RemoteWriter {
    override suspend fun version() = client.serverVersion()
    override suspend fun accounts() = client.accounts()
    override suspend fun categories() = client.categories()
    override suspend fun tags() = client.tags()
    override suspend fun tagGroups() = client.tagGroups()
    override suspend fun templates(type: TemplateType) = client.templates(type)
    override suspend fun transactionsBetween(start: Long, end: Long) = client.transactionsBetween(start, end)
    override suspend fun transaction(id: String): TransactionDto? = try {
        client.transaction(id)
    } catch (e: EzbException.Api) {
        if (e.isNotFound) null else throw e
    }
    override suspend fun profile(): UserInfoDto = client.profile()
    override suspend fun addTransaction(req: TransactionCreateDto) = client.addTransaction(req)
    override suspend fun addTag(name: String, groupId: String) = client.addTag(name, groupId)
    override suspend fun modifyTransaction(req: TransactionModifyDto) = client.modifyTransaction(req)
    override suspend fun deleteTransaction(id: String) = client.deleteTransaction(id)
}
