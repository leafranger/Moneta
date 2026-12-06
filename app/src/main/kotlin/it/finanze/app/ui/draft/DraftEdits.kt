package it.finanze.app.ui.draft

import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef

/** Cambia testo e importo della riga [idx]; la riga corretta a mano non è più incerta. */
fun Draft.withLine(idx: Int, text: String, amountCents: Long?): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(text = text, amountCents = amountCents, uncertain = false) else l })

/** Le quote della riga [idx]: la prima è dell'utente, poi una per persona. */
fun Draft.withShares(idx: Int, shares: List<Int>): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(shares = shares) else l })

/** Chi ha pagato la riga [idx]; null = l'utente. */
fun Draft.withPaidBy(idx: Int, person: PersonRef?): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(paidBy = person) else l })

/** Ruolo e persone della riga [idx], come scelti dal menu del ruolo. */
fun Draft.withRole(idx: Int, choice: RoleChoice): Draft =
    copy(lines = lines.mapIndexed { i, l -> if (i == idx) l.copy(role = choice.role, people = choice.people, shares = choice.shares) else l })

/** Il totale dello scontrino corretto a mano (null = nessun totale, nessun confronto con le righe): non è più incerto. */
fun Draft.withReceiptTotal(cents: Long?): Draft = copy(receiptTotalCents = cents, uncertain = uncertain - DraftField.TOTAL)

/** Una riga vuota in fondo, dell'utente. */
fun Draft.addLine(): Draft = copy(lines = lines + DraftLine("", null, LineRole.MINE))

fun Draft.removeLine(idx: Int): Draft = copy(lines = lines.filterIndexed { i, _ -> i != idx })

/** Importo da modificare, senza separatore delle migliaia: 123450 → "1234,50". */
fun euroInput(cents: Long): String = "${cents / 100},${(cents % 100).toString().padStart(2, '0')}"

/**
 * Importo scritto in euro in centesimi; null se non è un importo. La virgola è il decimale ("1.234,50"); senza virgola
 * un punto seguito da 1 o 2 cifre è il decimale ("5.50"), altrimenti i punti separano le migliaia ("1.234").
 */
fun parseEuroCents(text: String): Long? {
    val s = text.trim()
    val decimalePunto = !s.contains(',') && Regex("""\d+\.\d{1,2}""").matches(s)
    val t = if (decimalePunto) s.replace('.', ',') else s.replace(".", "")
    if (!Regex("""\d{1,9}(,\d{0,2})?""").matches(t)) return null
    if (s.contains('.') && !decimalePunto && !Regex("""\d{1,3}(\.\d{3})+(,\d{0,2})?""").matches(s)) return null
    val (euro, cent) = t.split(',').let { it[0] to it.getOrElse(1) { "" } }
    return euro.toLong() * 100 + cent.padEnd(2, '0').toLong()
}
