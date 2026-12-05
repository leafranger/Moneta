package it.finanze.app.draft

import kotlinx.serialization.Serializable

/** Chi paga o a chi va una riga dello scontrino. */
enum class LineRole { MINE, OF_PERSON, PAID_BY_PERSON, OFFERED_BY, IGNORED, SPLIT }

/** Una persona dell'elenco (conto di tipo Credito) o, con `accountId` null, una persona nuova da creare alla conferma. */
@Serializable
data class PersonRef(val accountId: String?, val name: String)

/**
 * Una riga della bozza. Le `shares` sono pesi interi: il primo è dell'utente, poi uno per persona, nell'ordine di `people`
 * (1,1 vuol dire metà a testa). `paidBy` vale null quando paga l'utente.
 */
@Serializable
data class DraftLine(
    val text: String,
    val amountCents: Long?,
    val role: LineRole,
    val people: List<PersonRef> = emptyList(),
    val shares: List<Int> = emptyList(),
    val paidBy: PersonRef? = null,
    val uncertain: Boolean = false,
)

enum class DraftField { PLACE, TIME, CATEGORY, ACCOUNT, TOTAL }

@Serializable
data class Draft(
    val id: String,
    val place: String?,
    val placeTagId: String?,
    val time: Long?,
    val receiptTotalCents: Long?,
    val lines: List<DraftLine>,
    val categoryId: String?,
    val accountId: String?,
    val tagIds: List<String>,
    val uncertain: Set<DraftField>,
    val photoPath: String?,
)
