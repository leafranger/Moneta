package it.finanze.app.draft.engine

import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import kotlinx.serialization.json.Json
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeParseException

private val lenientJson = Json {
    ignoreUnknownKeys = true
    isLenient = true
    coerceInputValues = true
}

/** Decodifica il primo oggetto JSON completo della risposta, tollerando testo prima e dopo. Null se manca o è troncato. */
fun lenientDecode(json: String): EngineOutput? {
    val start = json.indexOf('{')
    if (start < 0) return null
    var depth = 0
    var inString = false
    var escaped = false
    for (i in start until json.length) {
        val c = json[i]
        if (inString) {
            when {
                escaped -> escaped = false
                c == '\\' -> escaped = true
                c == '"' -> inString = false
            }
        } else when (c) {
            '"' -> inString = true
            '{' -> depth++
            '}' -> if (--depth == 0) {
                return try {
                    lenientJson.decodeFromString<EngineOutput>(json.substring(start, i + 1))
                } catch (_: Exception) {
                    null
                }
            }
        }
    }
    return null
}

/** Minuscolo e senza accenti: per confrontare nomi e parole chiave. */
internal fun foldText(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase().trim()

private val EURO_WORDS = Regex("€|(?i)\\beur(o)?\\b|\\s")

/**
 * Un importo in euro come scritto ("1,20", "30", "1.200,50", "5.00", "1,200.50") in centesimi; null se non si legge o
 * è negativo. L'ultimo separatore seguito da una o due cifre è quello dei decimali; un punto seguito da tre cifre separa
 * le migliaia.
 */
internal fun euroToCents(text: String): Long? {
    val s = text.replace(EURO_WORDS, "")
    if (!Regex("""\d[\d.,]*""").matches(s)) return null
    val last = s.indexOfLast { it == '.' || it == ',' }
    var whole = s
    var decimals = ""
    if (last >= 0) {
        val before = s.substring(0, last)
        val after = s.substring(last + 1)
        val other = if (s[last] == '.') ',' else '.'
        when {
            other in before || after.length in 1..2 -> {
                whole = before
                decimals = after
            }
            after.length == 3 && s[last] == '.' -> Unit
            else -> return null
        }
    }
    val units = whole.filter { it.isDigit() }.ifEmpty { "0" }.toLongOrNull() ?: return null
    return units * 100 + decimals.padEnd(2, '0').take(2).toLong()
}

private const val DAY_MS = 24L * 60 * 60 * 1000

/** Data e ora del motore in millisecondi; null se illeggibili, nel futuro oltre un giorno o più vecchie di un anno. */
private fun resolveTime(date: String?, time: String?, now: Long): Long? {
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val day = if (date == null) (if (time == null) return null else today) else try {
        LocalDate.parse(date.trim())
    } catch (_: DateTimeParseException) {
        return null
    }
    val clock = if (time == null) null else try {
        LocalTime.parse(time.trim())
    } catch (_: DateTimeParseException) {
        return null
    }
    val at = when {
        clock != null -> day.atTime(clock)
        day == today -> return now
        else -> day.atTime(12, 0)
    }
    val ms = at.atZone(zone).toInstant().toEpochMilli()
    return ms.takeIf { it <= now + DAY_MS && it >= now - 365 * DAY_MS }
}

private sealed interface Match {
    data class Found(val ref: PersonRef) : Match
    data object Ambiguous : Match
    data object None : Match
}

private fun matchName(name: String, people: List<Named>): Match {
    val q = foldText(name)
    if (q.isEmpty()) return Match.None
    val exact = people.filter { foldText(it.name) == q }
    if (exact.size == 1) return Match.Found(PersonRef(exact[0].id, exact[0].name))
    if (exact.size > 1) return Match.Ambiguous
    val byPrefix = people.filter { foldText(it.name).startsWith("$q ") }
    return when (byPrefix.size) {
        0 -> Match.None
        1 -> Match.Found(PersonRef(byPrefix[0].id, byPrefix[0].name))
        else -> Match.Ambiguous
    }
}

/** Risolve una persona; `ok` è false se il nome è ambiguo o non c'è nulla da usare. */
private fun resolve(p: EnginePerson, catalog: Catalog): Pair<PersonRef?, Boolean> {
    p.accountId?.let { id -> catalog.people.firstOrNull { it.id == id }?.let { return PersonRef(it.id, it.name) to true } }
    return when (val m = matchName(p.name, catalog.people)) {
        is Match.Found -> m.ref to true
        Match.Ambiguous -> PersonRef(null, p.name.trim()) to false
        Match.None -> if (p.name.isBlank()) null to false else PersonRef(null, p.name.trim()) to true
    }
}

private fun EngineLine.toDraftLine(catalog: Catalog): DraftLine {
    var uncertain = this.uncertain
    val parsedRole = LineRole.entries.firstOrNull { it.name == role }
    if (parsedRole == null) uncertain = true
    val r = parsedRole ?: LineRole.MINE

    val people = mutableListOf<PersonRef>()
    for (p in this.people) {
        val (ref, ok) = resolve(p, catalog)
        if (ref != null) people += ref
        if (!ok) uncertain = true
    }
    val payer = paidBy?.let { p ->
        val (ref, ok) = resolve(p, catalog)
        if (!ok) uncertain = true
        ref
    }
    val needsPeople = r != LineRole.MINE
    if (needsPeople && people.isEmpty()) uncertain = true

    var amount = amountCents ?: this.amount?.let { text -> euroToCents(text).also { if (it == null) uncertain = true } }
    if (amount != null && amount < 0) {
        amount = null
        uncertain = true
    }
    var shares = this.shares
    if (r == LineRole.SPLIT) {
        val valid = shares.size == people.size + 1 && shares.all { it >= 0 } && shares.any { it > 0 }
        if (!valid) {
            shares = List(people.size + 1) { 1 }
            uncertain = true
        }
    } else {
        shares = emptyList()
    }
    return DraftLine(text, amount, r, people, shares, payer, uncertain)
}

/**
 * Valida il risultato del motore sull'elenco: un id fuori elenco si scarta e il campo diventa incerto,
 * una persona sconosciuta diventa nuova, un nome ambiguo rende la riga incerta.
 */
fun EngineOutput.toDraft(catalog: Catalog, id: String, photoPath: String?, now: Long = System.currentTimeMillis()): Draft {
    val uncertain = uncertain.mapNotNull { n -> DraftField.entries.firstOrNull { it.name == n } }.toMutableSet()

    val category = categoryId?.takeIf { c -> catalog.categories.any { it.id == c } }
    if (category == null) uncertain += DraftField.CATEGORY
    val account = if (accountId == null) catalog.defaultAccountId else accountId.takeIf { a -> catalog.accounts.any { it.id == a } }
    if (account == null) uncertain += DraftField.ACCOUNT
    val placeId = placeTagId?.takeIf { p -> catalog.places.any { it.id == p } }
    if (placeTagId != null && placeId == null) uncertain += DraftField.PLACE
    val placeName = place?.takeIf { it.isNotBlank() } ?: placeId?.let { p -> catalog.places.first { it.id == p }.name }
    if (placeName == null) uncertain += DraftField.PLACE
    val resolvedTime = resolveTime(date, time, now)
    if (resolvedTime == null) uncertain += DraftField.TIME

    return Draft(
        id = id,
        place = placeName,
        placeTagId = placeId,
        time = resolvedTime,
        receiptTotalCents = (receiptTotalCents ?: receiptTotal?.let(::euroToCents))?.takeIf { it >= 0 },
        lines = lines.map { it.toDraftLine(catalog) },
        categoryId = category,
        accountId = account,
        tagIds = tagIds.filter { t -> catalog.tags.any { it.id == t } }.distinct(),
        uncertain = uncertain,
        photoPath = photoPath,
    )
}
