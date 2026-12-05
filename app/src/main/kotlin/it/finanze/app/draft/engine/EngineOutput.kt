package it.finanze.app.draft.engine

import kotlinx.serialization.Serializable

/** Persona indicata dal motore: per id, se è dell'elenco, oppure per nome. */
@Serializable
data class EnginePerson(val accountId: String? = null, val name: String = "")

/** `role` è il nome di un `LineRole`; `shares` sono pesi interi, il primo è dell'utente. */
@Serializable
data class EngineLine(
    val text: String = "",
    val amountCents: Long? = null,
    val role: String = "MINE",
    val people: List<EnginePerson> = emptyList(),
    val shares: List<Int> = emptyList(),
    val paidBy: EnginePerson? = null,
    val uncertain: Boolean = false,
)

/** Lo schema fisso che il motore restituisce. `uncertain` elenca nomi di `DraftField`. */
@Serializable
data class EngineOutput(
    val place: String? = null,
    val placeTagId: String? = null,
    /** Data come "YYYY-MM-DD" e ora come "HH:mm": le converte il codice, nel fuso del telefono. */
    val date: String? = null,
    val time: String? = null,
    val receiptTotalCents: Long? = null,
    val lines: List<EngineLine> = emptyList(),
    val categoryId: String? = null,
    val accountId: String? = null,
    val tagIds: List<String> = emptyList(),
    val uncertain: List<String> = emptyList(),
)
