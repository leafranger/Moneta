package it.finanze.app.data.remote

import it.finanze.ezb.EzbClient
import it.finanze.ezb.EzbConfigs
import it.finanze.ezb.EzbException
import it.finanze.ezb.EzbSessionClient
import it.finanze.ezb.dto.AccountCreateDto
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.AccountModifyDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.CustomIconDto
import it.finanze.ezb.dto.PictureDto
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

    /** Tutte le transazioni del conto [id], da sempre, correzioni di saldo comprese ([EzbClient.transactionsOfAccount]). */
    suspend fun transactionsOfAccount(id: String): List<TransactionDto>

    /** Una transazione con le sue foto; null se il server non la trova più. */
    suspend fun transaction(id: String): TransactionDto?

    /** Un conto, con commento e visibilità da rimandare quando lo si modifica. */
    suspend fun account(id: String): AccountDto

    /** Profilo dell'utente del token; null se la sorgente non lo dà. */
    suspend fun profile(): UserInfoDto? = null

    /**
     * Carica la foto di uno scontrino con la sessione della 3a ([sessionToken]), non con il token API.
     * [clientSessionId] evita una seconda copia se l'invio si ripete. Fatti sull'endpoint: [EzbSessionClient.uploadPicture].
     */
    suspend fun uploadPicture(bytes: ByteArray, name: String, mime: String, sessionToken: String, clientSessionId: String): PictureDto

    /**
     * Carica l'icona personalizzata [png] di una persona con la sessione della 3a ([sessionToken]). [clientSessionId]
     * evita una seconda copia se l'invio si ripete. Fatti sull'endpoint: [EzbSessionClient.uploadCustomIcon].
     */
    suspend fun uploadCustomIcon(png: ByteArray, sessionToken: String, clientSessionId: String): CustomIconDto
}

/** Quello che l'invio scrive sul server. Nei test si sostituisce con un server finto. */
interface RemoteWriter {
    suspend fun addTransaction(req: TransactionCreateDto): TransactionDto
    suspend fun addTag(name: String, groupId: String): TagDto
    suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto
    suspend fun deleteTransaction(id: String)

    /** Crea un conto; un nuovo invio con lo stesso `clientSessionId` restituisce quello già creato. */
    suspend fun addAccount(req: AccountCreateDto): AccountDto

    /** Modifica nome, icona, colore, commento e visibilità di un conto; il saldo no. */
    suspend fun modifyAccount(req: AccountModifyDto): AccountDto

    /** Elimina un conto; 204013 se ha ancora transazioni, 204001 se non c'è ([EzbClient.deleteAccount]). */
    suspend fun deleteAccount(id: String)
}

class EzbRemoteSource(private val client: EzbClient) : RemoteSource, RemoteWriter {
    override suspend fun version() = client.serverVersion()
    override suspend fun accounts() = client.accounts()
    override suspend fun categories() = client.categories()
    override suspend fun tags() = client.tags()
    override suspend fun tagGroups() = client.tagGroups()
    override suspend fun templates(type: TemplateType) = client.templates(type)
    override suspend fun transactionsBetween(start: Long, end: Long) = client.transactionsBetween(start, end)
    override suspend fun transactionsOfAccount(id: String) = client.transactionsOfAccount(id)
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
    override suspend fun addAccount(req: AccountCreateDto) = client.addAccount(req)
    override suspend fun account(id: String) = client.account(id)
    override suspend fun modifyAccount(req: AccountModifyDto) = client.modifyAccount(req)
    override suspend fun deleteAccount(id: String) {
        client.deleteAccount(id)
    }
    override suspend fun uploadPicture(bytes: ByteArray, name: String, mime: String, sessionToken: String, clientSessionId: String) =
        EzbSessionClient(EzbConfigs.lan(sessionToken)).uploadPicture(bytes, name, mime, clientSessionId)
    override suspend fun uploadCustomIcon(png: ByteArray, sessionToken: String, clientSessionId: String) =
        EzbSessionClient(EzbConfigs.lan(sessionToken)).uploadCustomIcon(png, clientSessionId)
}
