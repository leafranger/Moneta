package it.finanze.app.draft.engine

import it.finanze.app.draft.DraftField
import it.finanze.app.draft.LineRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId

private fun fold(s: String): String =
    Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

private val AMOUNT = Regex("""(\d+(?:[.,]\d{1,2})?)\s*(?:€|euro|eur)?""", RegexOption.IGNORE_CASE)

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
        val text = fold(phrase)
        val zone = ZoneId.systemDefault()
        val time = if (Regex("\\bieri\\b").containsMatchIn(text)) {
            Instant.ofEpochMilli(now).atZone(zone).minusDays(1).toInstant().toEpochMilli()
        } else {
            now
        }

        val account = catalog.accounts.firstOrNull { a -> fold(a.name).let { n -> Regex("\\b${Regex.escape(n)}\\b").containsMatchIn(text) } }
        val mentioned = catalog.people.filter { p ->
            val full = fold(p.name)
            val first = full.substringBefore(' ')
            Regex("\\b${Regex.escape(first)}\\b").containsMatchIn(text)
        }
        val payer = catalog.people.firstOrNull { p ->
            val first = fold(p.name).substringBefore(' ')
            Regex("(?:ha pagato|pagato da|paga)\\s+${Regex.escape(first)}\\b").containsMatchIn(text)
        }
        val split = Regex("\\bmeta\\b|a testa").containsMatchIn(text) && mentioned.isNotEmpty()

        val amount = AMOUNT.find(phrase)?.groupValues?.get(1)?.let { toCents(it) }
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
                uncertain = role == LineRole.OF_PERSON,
            )
        }
        return EngineOutput(
            time = time,
            lines = listOfNotNull(line),
            accountId = account?.id ?: catalog.defaultAccountId,
            uncertain = listOf(DraftField.CATEGORY, DraftField.PLACE).map { it.name },
        )
    }

    private fun toCents(s: String): Long? {
        val (whole, frac) = s.replace(',', '.').split('.').let { it[0] to it.getOrElse(1) { "" } }
        return (whole.toLongOrNull() ?: return null) * 100 + frac.padEnd(2, '0').take(2).toLong()
    }

    /** La prima parte della frase, senza importo, data, conto e nomi: "pizza con Nicola 30 €" diventa "Pizza". */
    private fun description(phrase: String, catalog: Catalog): String {
        var s = phrase.substringBefore(',')
        s = AMOUNT.replace(s, " ")
        val words = catalog.people.map { it.name.substringBefore(' ') } + catalog.accounts.map { it.name } +
            listOf("ieri", "oggi", "con", "ha pagato", "pagato da", "metà", "a testa")
        for (w in words) s = Regex("(?i)(?<![\\p{L}])${Regex.escape(w)}(?![\\p{L}])").replace(s, " ")
        s = s.replace(Regex("\\s+"), " ").trim()
        return s.replaceFirstChar { it.uppercase() }.ifEmpty { "Spesa" }
    }
}
