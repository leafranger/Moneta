package it.finanze.app

import it.finanze.app.data.remote.RemoteSource
import it.finanze.app.data.remote.RemoteWriter
import it.finanze.ezb.EzbException
import it.finanze.ezb.dto.AccountDto
import it.finanze.ezb.dto.CategoryDto
import it.finanze.ezb.dto.TagDto
import it.finanze.ezb.dto.TagGroupDto
import it.finanze.ezb.dto.TemplateDto
import it.finanze.ezb.dto.TemplateType
import it.finanze.ezb.dto.TransactionCreateDto
import it.finanze.ezb.dto.TransactionDto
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

    var onAdd: suspend (TransactionCreateDto) -> Behaviour = { Behaviour.Ok }
    var onAddTag: suspend (name: String, groupId: String) -> Behaviour = { _, _ -> Behaviour.Ok }
    /** Cosa fa il server con una ricerca per intervallo; solo Ok e Throw hanno senso. */
    var onList: suspend () -> Behaviour = { Behaviour.Ok }

    var addCalls = 0
        private set
    var tagCalls = 0
        private set
    var listCalls = 0
        private set

    /** Chiamate di scrittura in corso adesso, e il massimo raggiunto. */
    var activeCalls = 0
        private set
    var maxActiveCalls = 0
        private set

    private var nextId = 1000L
    private val sessions = mutableMapOf<String, Pair<String, Long>>()

    /** Riavvio del server: la memoria dell'anti-duplicato si perde. */
    fun restart() = sessions.clear()

    override suspend fun version() = "2.2.0"
    override suspend fun accounts() = emptyList<AccountDto>()
    override suspend fun categories() = emptyList<CategoryDto>()
    override suspend fun tags() = tags.toList()
    override suspend fun tagGroups() = tagGroups.toList()
    override suspend fun templates(type: TemplateType) = emptyList<TemplateDto>()

    override suspend fun transactionsBetween(start: Long, end: Long): List<TransactionDto> {
        listCalls++
        val behaviour = onList()
        if (behaviour is Behaviour.Throw) throw behaviour.e
        return transactions.filter { it.time in start..end }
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
    }
}
