package it.finanze.app.domain

import it.finanze.app.data.local.AccountEntity
import it.finanze.app.draft.engine.foldText
import it.finanze.app.ui.formatCents

/**
 * Saldo della persona come lo vede l'utente (spec §3): il contrario di quello del server, dove un conto Credito è
 * positivo quando la persona deve soldi. Negativo = ti deve, positivo = gli devi. È l'unico punto della conversione.
 */
fun shownBalance(serverCents: Long): Long = -serverCents

/** Le parole che accompagnano sempre il saldo mostrato: mai il colore da solo. */
fun balanceWords(shown: Long): String = when {
    shown < 0 -> "ti deve ${formatCents(-shown)}"
    shown > 0 -> "gli devi ${formatCents(shown)}"
    else -> "in pari"
}

/** La parola sopra il saldo mostrato, senza l'importo (che sta nel numero). */
fun balanceLabel(shown: Long): String = when {
    shown < 0 -> "Ti deve"
    shown > 0 -> "Gli devi"
    else -> "In pari"
}

enum class PeopleOrder { ALPHA, BALANCE }

/** Una riga della scheda Debiti; [shownCents] ha già il segno della convenzione. */
data class PersonRow(
    val id: String,
    val name: String,
    val shownCents: Long,
    val glyph: EzbGlyph,
    val colorHex: String,
    val pending: Boolean,
)

/**
 * Le persone (conti di categoria 6, non nascosti) nell'ordine scelto: A–Z senza maiuscole e accenti, oppure dal saldo
 * mostrato più negativo al più positivo (in cima chi ti deve di più); a parità, per nome.
 */
fun people(accounts: List<AccountEntity>, order: PeopleOrder, hideSettled: Boolean = false): List<PersonRow> {
    val righe = accounts
        .filter { !it.hidden && it.category == PERSON_ACCOUNT_CATEGORY }
        .map { PersonRow(it.id, it.name, shownBalance(it.balanceCents), personGlyph(it.icon, it.iconType), it.color, it.pending) }
        .filter { !hideSettled || it.shownCents != 0L }
    val perNome = compareBy<PersonRow> { foldText(it.name) }
    return when (order) {
        PeopleOrder.ALPHA -> righe.sortedWith(perNome)
        PeopleOrder.BALANCE -> righe.sortedWith(compareBy<PersonRow> { it.shownCents }.then(perNome))
    }
}

/** Glifo di una persona: l'icona dei conti, oppure l'immagine personalizzata se [iconType] è 1. */
fun personGlyph(icon: String, iconType: Int): EzbGlyph =
    if (iconType == 1) EzbIcons.category(icon, iconType) else EzbIcons.account(icon)

/** Colore ARGB della persona; il nero (o un valore non valido) diventa bianco, leggibile sul fondo scuro. */
fun personColor(hex: String): Long = EzbIcons.color(hex) ?: 0xFFFFFFFFL
