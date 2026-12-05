package it.finanze.app.draft.engine

import it.finanze.app.draft.DraftField
import it.finanze.app.draft.LineRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.Instant
import java.time.ZoneId

private val AMOUNT = Regex(
    """(?<![\d.,])(?:(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?)|(\d+(?:[.,]\d{1,2})?))(\s*(?:€|euro\b|eur\b))?""",
    RegexOption.IGNORE_CASE,
)

/** Motore senza modello: legge dalla frase importo, ieri/oggi, conto, persone dell'elenco e "metà". Non usa la foto. */
class RuleParser : DraftEngine {
    override val name = "Regole"

    override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
        emit(EngineEvent.Progress(10))
        emit(EngineEvent.Diary("Leggo la frase"))
        val output = parse(phrase, now, catalog)
        output.lines.forEach { emit(EngineEvent.Diary("Ho letto ${it.text}")) }
        emit(EngineEvent.Progress(100))
        emit(EngineEvent.Done(output))
    }

    internal fun parse(phrase: String, now: Long, catalog: Catalog): EngineOutput {
        val text = foldText(phrase)
        val zone = ZoneId.systemDefault()
        val at = Instant.ofEpochMilli(now).atZone(zone).let { if (Regex("\\bieri\\b").containsMatchIn(text)) it.minusDays(1) else it }

        val account = catalog.accounts.firstOrNull { a -> foldText(a.name).let { n -> Regex("\\b${Regex.escape(n)}\\b").containsMatchIn(text) } }
        val mentioned = catalog.people.filter { p ->
            val full = foldText(p.name)
            val first = full.substringBefore(' ')
            Regex("\\b${Regex.escape(first)}\\b").containsMatchIn(text)
        }
        val payer = catalog.people.firstOrNull { p ->
            val first = foldText(p.name).substringBefore(' ')
            Regex("(?:ha pagato|pagato da|paga)\\s+${Regex.escape(first)}\\b").containsMatchIn(text)
        }
        val split = Regex("\\bmeta\\b|a testa").containsMatchIn(text) && mentioned.isNotEmpty()

        val candidates = AMOUNT.findAll(phrase).toList()
        val picked = candidates.filter { it.groups[3] != null }.ifEmpty { candidates.takeLast(1) }.firstOrNull()
        val amount = picked?.let { toCents(it) }
        val ambiguous = candidates.size > 1 && candidates.count { it.groups[3] != null } != 1
        val line = amount?.let {
            val people = mentioned.map { EnginePerson(accountId = it.id, name = it.name) }
            val role = when {
                split -> LineRole.SPLIT
                payer != null -> LineRole.PAID_BY_PERSON
                mentioned.isNotEmpty() -> LineRole.OF_PERSON
                else -> LineRole.MINE
            }
            val who = if (role == LineRole.PAID_BY_PERSON) listOf(EnginePerson(accountId = payer!!.id, name = payer.name)) else people
            EngineLine(
                text = description(phrase, catalog),
                amountCents = it,
                role = role.name,
                people = if (role == LineRole.MINE) emptyList() else who,
                shares = if (role == LineRole.SPLIT) List(people.size + 1) { 1 } else emptyList(),
                paidBy = if (role == LineRole.SPLIT) payer?.let { p -> EnginePerson(accountId = p.id, name = p.name) } else null,
                uncertain = role == LineRole.OF_PERSON || ambiguous,
            )
        }
        return EngineOutput(
            date = at.toLocalDate().toString(),
            time = at.toLocalTime().withSecond(0).withNano(0).toString(),
            lines = listOfNotNull(line),
            accountId = account?.id ?: catalog.defaultAccountId,
            uncertain = listOf(DraftField.CATEGORY, DraftField.PLACE).map { it.name },
        )
    }

    private fun toCents(m: MatchResult): Long? {
        val s = (m.groups[1]?.value?.replace(".", "") ?: m.groups[2]!!.value).replace(',', '.')
        val whole = s.substringBefore('.').toLongOrNull() ?: return null
        return whole * 100 + s.substringAfter('.', "").padEnd(2, '0').take(2).toLong()
    }

    /** La prima parte della frase, senza importo, data, conto e nomi: "pizza con Nicola 30 €" diventa "Pizza". */
    private fun description(phrase: String, catalog: Catalog): String {
        var s = AMOUNT.replace(phrase, " ").substringBefore(',')
        val words = catalog.people.map { it.name.substringBefore(' ') } + catalog.accounts.map { it.name } +
            listOf("ieri", "oggi", "con", "ha pagato", "pagato da", "metà", "a testa")
        for (w in words) s = Regex("(?i)(?<![\\p{L}])${Regex.escape(w)}(?![\\p{L}])").replace(s, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s.replaceFirstChar { it.uppercase() }.ifEmpty { "Spesa" }
    }
}
