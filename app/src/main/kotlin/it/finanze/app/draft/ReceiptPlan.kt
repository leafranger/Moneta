package it.finanze.app.draft

import it.finanze.app.domain.balanceWords
import it.finanze.app.domain.shownBalance
import it.finanze.app.ui.formatCents

/** Conto esistente oppure persona nuova, indicata per nome, da creare alla conferma. */
sealed interface PersonOrAccount {
    data class Account(val id: String) : PersonOrAccount
    data class NewPerson(val name: String) : PersonOrAccount
}

enum class Kind { EXPENSE, TRANSFER }

/** Una transazione da salvare; `lines` sono gli indici delle righe della bozza che la compongono. */
data class PlannedTx(
    val kind: Kind,
    val categoryId: String?,
    val fromAccount: PersonOrAccount,
    val toAccount: PersonOrAccount?,
    val amountCents: Long,
    val comment: String,
    val lines: List<Int>,
)

/** Una voce della barra: `who` è "Tu" o il nome. */
data class BarSegment(val who: String, val items: List<String>, val cents: Long, val ignored: Boolean)

/** Saldo con una persona: positivo credito, negativo debito. */
data class PersonBalance(val name: String, val cents: Long)

/**
 * Il piano di registrazione di una bozza. `mismatchCents` è il totale dello scontrino meno la somma delle righe,
 * null se manca il totale o coincide. `uncertainLines` sono gli indici delle righe senza importo o segnate incerte.
 */
data class ReceiptPlan(
    val txs: List<PlannedTx>,
    val newPeople: List<String>,
    val myTotalCents: Long,
    val outOfPocketCents: Long,
    val segments: List<BarSegment>,
    val people: List<PersonBalance>,
    val mismatchCents: Long?,
    val uncertainLines: List<Int> = emptyList(),
)

fun BarSegment.label(): String = "$who · ${items.joinToString(", ")} · ${formatCents(cents)}"

/** "Nicola · −5,00 € · ti deve 5,00 €": il saldo mostrato è l'opposto di quello del server (spec §3). */
fun PersonBalance.label(): String {
    val shown = shownBalance(cents)
    return "$name · ${formatCents(shown, signed = true)} · ${balanceWords(shown)}"
}

private const val MAX_COMMENT = 255

/**
 * Descrizione di una transazione (spec 3b.1 §7.2), al massimo 255 caratteri: una riga per ogni sua voce, poi
 * "offerto da X: …".
 * Se non ci sta, si taglia dopo l'ultima riga intera che entra, con "… +N righe"; se nemmeno la prima riga entra,
 * si accorcia il suo testo con "…" (seguito da "… +N righe" se ce ne sono altre).
 */
fun receiptComment(lines: List<DraftLine>, offered: List<DraftLine>): String {
    val rows = lines.map { l -> l.amountCents?.let { "${l.text} ${formatCents(it)}" } ?: l.text } +
        offered.groupBy { it.people.firstOrNull()?.name ?: "altri" }
            .map { (who, ls) -> "offerto da $who: ${ls.joinToString(", ") { it.text }}" }
    val full = rows.joinToString("\n")
    if (full.length <= MAX_COMMENT) return full
    for (keep in rows.size - 1 downTo 1) {
        val text = (rows.take(keep) + "… +${rows.size - keep} righe").joinToString("\n")
        if (text.length <= MAX_COMMENT) return text
    }
    // nemmeno la prima riga entra con il suo avviso: si accorcia il testo, senza perderlo
    val suffix = if (rows.size > 1) "\n… +${rows.size - 1} righe" else ""
    return rows[0].take(MAX_COMMENT - suffix.length - 1) + "…" + suffix
}

private fun PersonRef?.key(): String = when {
    this == null -> "tu"
    accountId != null -> "id:$accountId"
    else -> "new:$name"
}

private fun PersonRef.toAccount(): PersonOrAccount =
    accountId?.let { PersonOrAccount.Account(it) } ?: PersonOrAccount.NewPerson(name)

/** Parti intere di `amount`: l'utente (null) e le persone; il centesimo che avanza va all'utente. */
private fun parts(line: DraftLine, amount: Long): List<Pair<PersonRef?, Long>> {
    if (line.role == LineRole.OF_PERSON) {
        val who = line.people
        if (who.isEmpty()) return listOf(null to amount)
        val each = amount / who.size
        val rest = amount - each * who.size
        return who.mapIndexed { i, p -> p to each + if (i == 0) rest else 0L }
    }
    if (line.role != LineRole.SPLIT || line.people.isEmpty()) return listOf(null to amount)
    val n = line.people.size + 1
    val w = if (line.shares.size == n && line.shares.all { it >= 0 } && line.shares.sum() > 0) {
        line.shares.map { it.toLong() }
    } else {
        List(n) { 1L }
    }
    val total = w.sum()
    val persons = line.people.mapIndexed { i, p -> p to amount * w[i + 1] / total }
    return listOf<Pair<PersonRef?, Long>>(null to amount - persons.sumOf { it.second }) + persons
}

private class Acc(val who: String, val ignored: Boolean) {
    val items = mutableListOf<String>()
    var cents = 0L
}

fun planReceipt(d: Draft, userAccountId: String): ReceiptPlan {
    val offered = d.lines.filter { it.role == LineRole.OFFERED_BY }
    // spese per chi paga (null = utente) e trasferimenti per persona, in ordine di comparsa
    val expenses = LinkedHashMap<String, Triple<PersonRef?, MutableList<Int>, LongArray>>()
    val transfers = LinkedHashMap<String, Triple<PersonRef, MutableList<Int>, LongArray>>()
    val segments = LinkedHashMap<Pair<String, Boolean>, Acc>()
    val balances = LinkedHashMap<String, Pair<String, LongArray>>()
    val uncertainLines = mutableListOf<Int>()
    var myTotal = 0L

    fun segment(who: String, ignored: Boolean, text: String, cents: Long) {
        val s = segments.getOrPut(who to ignored) { Acc(who, ignored) }
        if (text !in s.items) s.items += text
        s.cents += cents
    }
    fun balance(p: PersonRef, cents: Long) {
        balances.getOrPut(p.key()) { p.name to LongArray(1) }.second[0] += cents
    }

    d.lines.forEachIndexed { i, line ->
        val amount = line.amountCents
        if (amount == null || line.uncertain) uncertainLines += i
        if (amount == null) return@forEachIndexed
        if (line.role == LineRole.IGNORED || line.role == LineRole.OFFERED_BY) {
            segment(line.people.firstOrNull()?.name ?: "Altri", true, line.text, amount)
            return@forEachIndexed
        }
        val payer = line.paidBy ?: if (line.role == LineRole.PAID_BY_PERSON) line.people.firstOrNull() else null
        for ((party, cents) in parts(line, amount)) {
            if (cents == 0L) continue
            // in una riga pagata da un'altra persona, la parte di un terzo non è denaro dell'utente
            val third = party != null && payer != null && party.key() != payer.key()
            segment(party?.name ?: "Tu", third, line.text, cents)
            if (party == null) {
                myTotal += cents
                val e = expenses.getOrPut(payer.key()) { Triple(payer, mutableListOf(), LongArray(1)) }
                if (i !in e.second) e.second += i
                e.third[0] += cents
                if (payer != null) balance(payer, -cents)
            } else if (payer == null) {
                val t = transfers.getOrPut(party.key()) { Triple(party, mutableListOf(), LongArray(1)) }
                if (i !in t.second) t.second += i
                t.third[0] += cents
                balance(party, cents)
            }
        }
    }

    val user = PersonOrAccount.Account(userAccountId)
    // Ogni transazione descrive le sue righe; "offerto da" va sulla spesa principale: quella pagata dall'utente,
    // o la prima spesa; senza spese, il primo trasferimento
    val userKey = (null as PersonRef?).key()
    val main = expenses.keys.firstOrNull { it == userKey } ?: expenses.keys.firstOrNull()
    fun comment(idx: List<Int>, withOffered: Boolean) = receiptComment(idx.map { d.lines[it] }, if (withOffered) offered else emptyList())
    val txs = expenses.map { (key, e) ->
        val (payer, idx, sum) = e
        PlannedTx(Kind.EXPENSE, d.categoryId, payer?.toAccount() ?: user, null, sum[0], comment(idx, key == main), idx)
    } + transfers.values.mapIndexed { i, (p, idx, sum) ->
        PlannedTx(Kind.TRANSFER, null, user, p.toAccount(), sum[0], comment(idx, main == null && i == 0), idx)
    }
    val newPeople = txs.flatMap { listOf(it.fromAccount, it.toAccount) }
        .filterIsInstance<PersonOrAccount.NewPerson>().map { it.name }.distinct()
    val sum = d.lines.sumOf { it.amountCents ?: 0L }
    val mismatch = d.receiptTotalCents?.let { it - sum }?.takeIf { it != 0L }
    return ReceiptPlan(
        txs = txs,
        newPeople = newPeople,
        myTotalCents = myTotal,
        outOfPocketCents = txs.filter { it.fromAccount == user }.sumOf { it.amountCents },
        segments = segments.values.map { BarSegment(it.who, it.items, it.cents, it.ignored) },
        people = balances.values.filter { it.second[0] != 0L }.map { PersonBalance(it.first, it.second[0]) },
        mismatchCents = mismatch,
        uncertainLines = uncertainLines,
    )
}
