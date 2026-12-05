package it.finanze.app

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef

/**
 * Dati di riferimento per gli scontrini: Contanti (2), "Bar e caffè" (5), una categoria di trasferimento (40),
 * il negozio Bar Centrale (31) nel gruppo Luogo (5), il tag 9 e il gruppo "Con chi" (8) ancora senza tag.
 * Con [transferCategory] false non c'è nessuna categoria di trasferimento.
 */
suspend fun FinanzeDatabase.seedReceipt(transferCategory: Boolean = true) {
    accountDao().replaceAll(listOf(AccountEntity("2", "0", "Contanti", 1, "EUR", 5000, true, false, false, 1)))
    categoryDao().replaceAll(
        listOf(
            CategoryEntity("4", "0", "Cibo", 2, false, 1),
            CategoryEntity("5", "4", "Bar e caffè", 2, false, 1),
        ) + if (transferCategory) {
            listOf(
                CategoryEntity("39", "0", "Trasferimenti", 3, false, 1),
                CategoryEntity("41", "39", "Nascosta", 3, true, 0),
                CategoryEntity("40", "39", "Prestiti", 3, false, 2),
            )
        } else {
            emptyList()
        },
    )
    tagDao().replaceAll(
        listOf(TagEntity("31", "Bar Centrale", "5", false, 1), TagEntity("9", "Lavoro", "6", false, 1)),
        listOf(TagGroupEntity("5", "Luogo", 1), TagGroupEntity("6", "Tipo", 2), TagGroupEntity("8", "Con chi", 3)),
    )
}

/** Panino e acqua miei, lo spritz di Nicola (persona nuova) pagato dall'utente. */
fun receiptDraft(photo: String? = "drafts/D1.jpg", nicola: PersonRef = PersonRef(null, "Nicola")) = Draft(
    id = "D1",
    place = "Bar Centrale",
    placeTagId = "31",
    time = null,
    receiptTotalCents = 1050,
    lines = listOf(
        DraftLine("Panino", 450, LineRole.MINE),
        DraftLine("Acqua", 100, LineRole.MINE),
        DraftLine("Spritz", 500, LineRole.OF_PERSON, people = listOf(nicola)),
    ),
    categoryId = "5",
    accountId = "2",
    tagIds = listOf("9"),
    uncertain = emptySet(),
    photoPath = photo,
)
