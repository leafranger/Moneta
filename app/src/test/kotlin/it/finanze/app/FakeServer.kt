package it.finanze.app

import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.data.remote.RemoteWriter
import it.finanze.app.data.remote.baseHash
import it.finanze.ezb.EzbException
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
import it.finanze.ezb.dto.TxType
import java.net.SocketTimeoutException

/**
 * Server ezBookkeeping finto per i test dell'invio: transazioni e tag in memoria, con id progressivi,
 * e l'anti-duplicato per clientSessionId che scade dopo [DEDUP_SECONDS] secondo [now].
 */
class FakeServer(var now: Long = 0) : RemoteSource, RemoteWriter {

    /** Cosa fa il server con una richiesta di scrittura. */
    sealed interface Behaviour {
        data object Ok : Behaviour
        /** Salva, ma la risposta non arriva: il telefono vede un timeout. */
        data object SaveThenTimeout : Behaviour
        /** Timeout senza salvare nulla. */
        data object Timeout : Behaviour
        data class Throw(val e: Exception) : Behaviour
    }

    val transactions = mutableListOf<TransactionDto>()
    val tags = mutableListOf<TagDto>()
    val tagGroups = mutableListOf(TagGroupDto(id = "5", name = "Luogo"))

    val accounts = mutableListOf<AccountDto>()

    /** Modelli e ricorrenze sul server (`transaction/templates/list.json`). */
    val templateList = mutableListOf<TemplateDto>()

    /** Richieste di creazione di conti ricevute, nell'ordine. */
    val accountRequests = mutableListOf<AccountCreateDto>()

    /** Richieste di modifica di conti ricevute, nell'ordine. */
    val accountModifyRequests = mutableListOf<AccountModifyDto>()

    /** Una foto caricata: cosa è arrivato e l'id che il server le ha dato. */
    class Upload(val bytes: ByteArray, val name: String, val mime: String, val token: String, val clientSessionId: String, val pictureId: String)

    val uploads = mutableListOf<Upload>()

    /** Un'icona personalizzata caricata: cosa è arrivato e l'id che il server le ha dato. */
    class IconUpload(val png: ByteArray, val token: String, val clientSessionId: String, val id: String)

    val iconUploads = mutableListOf<IconUpload>()

    var onAdd: suspend (TransactionCreateDto) -> Behaviour = { Behaviour.Ok }
    var onAddAccount: suspend (AccountCreateDto) -> Behaviour = { Behaviour.Ok }
    var onModifyAccount: suspend (AccountModifyDto) -> Behaviour = { Behaviour.Ok }
    var onUpload: suspend (token: String) -> Behaviour = { Behaviour.Ok }
    var onUploadIcon: suspend (token: String) -> Behaviour = { Behaviour.Ok }
    var onAddTag: suspend (name: String, groupId: String) -> Behaviour = { _, _ -> Behaviour.Ok }
    /** Cosa fa il server con una ricerca per intervallo; solo Ok e Throw hanno senso. */
    var onList: suspend () -> Behaviour = { Behaviour.Ok }
    /** Cosa fa il server con la lettura di una transazione; solo Ok e Throw hanno senso. */
    var onGet: suspend (id: String) -> Behaviour = { Behaviour.Ok }
    var onModify: suspend (TransactionModifyDto) -> Behaviour = { Behaviour.Ok }
    var onDelete: suspend (id: String) -> Behaviour = { Behaviour.Ok }
    var onDeleteAccount: suspend (id: String) -> Behaviour = { Behaviour.Ok }

    /**
     * Se vero, l'elenco delle transazioni di un conto dà ogni trasferimento due volte, come le sue due gambe: la
     * seconda eliminazione trova la transazione già eliminata.
     */
    var listBothLegs = false

    /**
     * Se vero, l'elenco delle transazioni di un conto le dà tutte, di qualunque conto: come il server v2.2.0 quando
     * `account_ids` è vuoto o "0" e il filtro sparisce.
     */
    var listIgnoresAccount = false

    /** Se vero, la risposta di modify non ha le foto (come potrebbe fare modify.json v2.2.0); il server le tiene. */
    var modifyResponseWithoutPictures = false

    /** Richieste di modifica ricevute, nell'ordine. */
    val modifyRequests = mutableListOf<TransactionModifyDto>()

    var addCalls = 0
        private set
    var tagCalls = 0
        private set
    var listCalls = 0
        private set
    var getCalls = 0
        private set
    var modifyCalls = 0
        private set
    var deleteCalls = 0
        private set
    var deleteAccountCalls = 0
        private set

    /** Chiamate di scrittura in corso adesso, e il massimo raggiunto. */
    var activeCalls = 0
        private set
    var maxActiveCalls = 0
        private set

    private var nextId = 1000L
    private val sessions = mutableMapOf<String, Pair<String, Long>>()
    private val accountSessions = mutableMapOf<String, Pair<String, Long>>()

    /** Riavvio del server: la memoria dell'anti-duplicato si perde. */
    fun restart() {
        sessions.clear()
        accountSessions.clear()
    }

    override suspend fun version() = "2.2.0"
    override suspend fun accounts() = accounts.toList()
    override suspend fun categories() = emptyList<CategoryDto>()
    override suspend fun tags() = tags.toList()
    override suspend fun tagGroups() = tagGroups.toList()
    override suspend fun templates(type: TemplateType) = templateList.filter { it.templateType == type }

    override suspend fun transactionsBetween(start: Long, end: Long): List<TransactionDto> {
        listCalls++
        val behaviour = onList()
        if (behaviour is Behaviour.Throw) throw behaviour.e
        return transactions.filter { it.time in start..end }
    }

    /** Come `transactions/list/all.json` con `account_ids`: tutte le transazioni che usano il conto, da sempre. */
    override suspend fun transactionsOfAccount(id: String): List<TransactionDto> {
        listCalls++
        val behaviour = onList()
        if (behaviour is Behaviour.Throw) throw behaviour.e
        val found = if (listIgnoresAccount) transactions.toList() else transactions.filter { it.sourceAccountId == id || it.destinationAccountId == id }
        return if (listBothLegs) found.flatMap { if (it.type == TxType.TRANSFER) listOf(it, it) else listOf(it) } else found
    }

    override suspend fun transaction(id: String): TransactionDto? {
        getCalls++
        val behaviour = onGet(id)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        // Come EzbRemoteSource: "transazione inesistente" diventa null
        return try {
            stored(id)
        } catch (e: EzbException.Api) {
            if (e.isNotFound) null else throw e
        }
    }

    override suspend fun modifyTransaction(req: TransactionModifyDto): TransactionDto = writing {
        modifyCalls++
        modifyRequests += req
        val behaviour = onModify(req)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val old = stored(req.id)
        val updated = old.copy(
            type = req.type,
            categoryId = req.categoryId,
            time = req.time,
            utcOffset = req.utcOffset,
            sourceAccountId = req.sourceAccountId,
            destinationAccountId = req.destinationAccountId,
            sourceAmount = req.sourceAmount,
            destinationAmount = req.destinationAmount,
            hideAmount = req.hideAmount,
            tagIds = req.tagIds,
            comment = req.comment,
            // Come il server vero: le foto non elencate si staccano, la posizione omessa si azzera
            pictures = old.pictures.filter { it.pictureId in req.pictureIds } + uploaded(req.pictureIds - old.pictures.map { it.pictureId }.toSet()),
            geoLocation = req.geoLocation,
        )
        if (updated.baseHash() == old.baseHash()) throw EzbException.Api(NOTHING_WILL_BE_UPDATED, "nulla da aggiornare", 400)
        replace(updated)
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        if (modifyResponseWithoutPictures) updated.copy(pictures = emptyList()) else updated
    }

    override suspend fun deleteTransaction(id: String): Unit = writing {
        deleteCalls++
        val behaviour = onDelete(id)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        transactions.remove(stored(id))
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
    }

    /**
     * Come il server vero (DeleteAccount v2.2.0): un conto inesistente dà 204001; uno usato da transazioni diverse dalla
     * correzione del saldo iniziale, o da più di una correzione, o da un modello o una ricorrenza attiva (scheduledStatus 1),
     * dà 204013.
     */
    override suspend fun deleteAccount(id: String): Unit = writing {
        deleteAccountCalls++
        val behaviour = onDeleteAccount(id)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        if (accounts.none { it.id == id }) throw EzbException.Api(ACCOUNT_NOT_FOUND, "account not found", 400)
        val used = transactions.filter { it.sourceAccountId == id || it.destinationAccountId == id }
        if (used.any { it.type != TxType.MODIFY_BALANCE } || used.size > 1) {
            throw EzbException.Api(ACCOUNT_IN_USE, "account is in use and cannot be deleted", 400)
        }
        val template = templateList.any {
            (it.sourceAccountId == id || it.destinationAccountId == id) &&
                (it.templateType == TemplateType.NORMAL || it.scheduledStatus == 1)
        }
        if (template) throw EzbException.Api(ACCOUNT_IN_USE, "account is in use and cannot be deleted", 400)
        accounts.removeAll { it.id == id }
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
    }

    /** Modifica fatta dalla web UI, senza passare dal telefono. */
    fun editOnServer(id: String, change: (TransactionDto) -> TransactionDto) = replace(change(transactions.single { it.id == id }))

    /** Cancellazione fatta dalla web UI. */
    fun deleteOnServer(id: String) {
        transactions.removeAll { it.id == id }
    }

    private fun stored(id: String): TransactionDto =
        transactions.firstOrNull { it.id == id } ?: throw EzbException.Api(TRANSACTION_NOT_FOUND, "transazione inesistente", 400)

    private fun replace(dto: TransactionDto) {
        transactions[transactions.indexOfFirst { it.id == dto.id }] = dto
    }

    override suspend fun addTransaction(req: TransactionCreateDto): TransactionDto = writing {
        addCalls++
        val behaviour = onAdd(req)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val saved = known(req.clientSessionId) ?: save(req)
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        saved
    }

    override suspend fun addTag(name: String, groupId: String): TagDto = writing {
        tagCalls++
        val behaviour = onAddTag(name, groupId)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val tag = TagDto(id = (nextId++).toString(), name = name, groupId = groupId)
        tags += tag
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        tag
    }

    override suspend fun addAccount(req: AccountCreateDto): AccountDto = writing {
        accountRequests += req
        val behaviour = onAddAccount(req)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val saved = knownAccount(req.clientSessionId) ?: AccountDto(
            id = (nextId++).toString(), name = req.name, category = req.category, type = req.type,
            icon = req.icon, iconType = req.iconType, color = req.color, currency = req.currency, balance = req.balance,
            comment = req.comment,
        ).also {
            accounts += it
            accountSessions[req.clientSessionId] = it.id to now
        }
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        saved
    }

    override suspend fun account(id: String): AccountDto =
        accounts.firstOrNull { it.id == id } ?: throw EzbException.Api(ACCOUNT_NOT_FOUND, "conto inesistente", 400)

    /** Come il server vero: cambia nome, icona, colore, commento e visibilità; il saldo resta. */
    override suspend fun modifyAccount(req: AccountModifyDto): AccountDto = writing {
        accountModifyRequests += req
        val behaviour = onModifyAccount(req)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val i = accounts.indexOfFirst { it.id == req.id }
        if (i < 0) throw EzbException.Api(ACCOUNT_NOT_FOUND, "conto inesistente", 400)
        val updated = accounts[i].copy(
            name = req.name, category = req.category, icon = req.icon, iconType = req.iconType, color = req.color,
            comment = req.comment, hidden = req.hidden,
        )
        accounts[i] = updated
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        updated
    }

    override suspend fun uploadPicture(
        bytes: ByteArray,
        name: String,
        mime: String,
        sessionToken: String,
        clientSessionId: String,
    ): PictureDto = writing {
        val behaviour = onUpload(sessionToken)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val id = (nextId++).toString()
        uploads += Upload(bytes, name, mime, sessionToken, clientSessionId, id)
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        PictureDto(id, "http://server/pictures/$id.jpg?token=segreto")
    }

    /** Come il server vero: lo stesso clientSessionId restituisce l'icona già caricata. */
    override suspend fun uploadCustomIcon(png: ByteArray, sessionToken: String, clientSessionId: String): CustomIconDto = writing {
        val behaviour = onUploadIcon(sessionToken)
        if (behaviour is Behaviour.Throw) throw behaviour.e
        if (behaviour == Behaviour.Timeout) throw timeout()
        val saved = iconUploads.firstOrNull { it.clientSessionId == clientSessionId }
            ?: IconUpload(png, sessionToken, clientSessionId, (nextId++).toString()).also { iconUploads += it }
        if (behaviour == Behaviour.SaveThenTimeout) throw timeout()
        CustomIconDto(saved.id, 0, "http://server/icons/${saved.id}.png?token=segreto")
    }

    /** Le foto caricate tra [ids], come le elenca il server dopo il collegamento. */
    private fun uploaded(ids: Collection<String>): List<PictureDto> =
        uploads.filter { it.pictureId in ids }.map { PictureDto(it.pictureId, "http://server/pictures/${it.pictureId}.jpg") }

    private fun knownAccount(sessionId: String): AccountDto? {
        val (id, at) = accountSessions[sessionId] ?: return null
        if (now - at >= DEDUP_SECONDS) return null
        return accounts.firstOrNull { it.id == id }
    }

    private suspend fun <T> writing(block: suspend () -> T): T {
        activeCalls++
        maxActiveCalls = maxOf(maxActiveCalls, activeCalls)
        try {
            return block()
        } finally {
            activeCalls--
        }
    }

    /** La transazione già creata con questo clientSessionId, se l'anti-duplicato la ricorda ancora. */
    private fun known(sessionId: String): TransactionDto? {
        val (id, at) = sessions[sessionId] ?: return null
        if (now - at >= DEDUP_SECONDS) return null
        return transactions.firstOrNull { it.id == id }
    }

    private fun save(req: TransactionCreateDto): TransactionDto {
        val dto = TransactionDto(
            id = (nextId++).toString(),
            type = req.type,
            categoryId = req.categoryId,
            time = req.time,
            utcOffset = req.utcOffset,
            sourceAccountId = req.sourceAccountId,
            destinationAccountId = req.destinationAccountId,
            sourceAmount = req.sourceAmount,
            destinationAmount = req.destinationAmount,
            hideAmount = req.hideAmount,
            tagIds = req.tagIds,
            comment = req.comment,
        )
        transactions += dto
        sessions[req.clientSessionId] = dto.id to now
        return dto
    }

    private fun timeout() = EzbException.Network(SocketTimeoutException("timeout"))

    companion object {
        const val DEDUP_SECONDS = 300L
        const val TRANSACTION_NOT_FOUND = 205001
        const val NOTHING_WILL_BE_UPDATED = 200004
        /** `ErrAccountNotFound` (v2.2.0). */
        const val ACCOUNT_NOT_FOUND = 204001

        /** `ErrAccountInUseCannotBeDeleted` (v2.2.0). */
        const val ACCOUNT_IN_USE = 204013
    }
}
