package it.finanze.app.draft.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun List<Named>.line(): String = if (isEmpty()) "(nessuno)" else joinToString("; ") { "${it.id} ${it.name}" }

/** Nomi per gli esempi: mai una persona dell'elenco, così il modello non copia una persona vera né un id. */
private val EXAMPLE_NAMES = listOf("Ugo", "Ada", "Ivo", "Eva", "Teo", "Lia")

/** I campi della risposta, descritti a parole una volta sola: niente valori finti che il modello possa copiare. */
private const val FIELDS =
    "Campi: place nome del negozio, placeTagId, date AAAA-MM-GG, time HH:mm, receiptTotal, categoryId, accountId, " +
        "tagIds, uncertain, lines. Ogni riga: text, amount, role, people con accountId e name, shares."

private fun examples(a: String, b: String) = """
Esempi, con persone che non sono negli elenchi:
"il mio panino, lo spritz di $a" | Panino 3,00; Spritz 5,00
{"lines":[{"text":"Panino","amount":"3,00","role":"MINE"},{"text":"Spritz","amount":"5,00","role":"OF_PERSON","people":[{"name":"$a"}]}]}
"il caffè me l'ha pagato $a, l'acqua me l'ha offerta $b, il gelato è di altri" | Caffè 1,20; Acqua 2,50; Gelato 3,00
{"lines":[{"text":"Caffè","amount":"1,20","role":"PAID_BY_PERSON","people":[{"name":"$a"}]},{"text":"Acqua","amount":"2,50","role":"OFFERED_BY","people":[{"name":"$b"}]},{"text":"Gelato","amount":"3,00","role":"IGNORED"}]}
"vino diviso a metà con $a" | Vino 12,00
{"lines":[{"text":"Vino","amount":"12,00","role":"SPLIT","people":[{"name":"$a"}],"shares":[1,1]}]}
""".trim()

/**
 * Il testo per un modello piccolo, il più corto possibile: compito e schema, ruoli, regole sugli id, un esempio per
 * ruolo con persone inventate, poi gli elenchi e i dati. L'uscita è un solo oggetto JSON.
 */
fun buildPrompt(ocr: List<OcrLine>, phrase: String, now: Long, catalog: Catalog): String {
    val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
    val known = catalog.people.flatMap { foldText(it.name).let { n -> listOf(n, n.substringBefore(' ')) } }.toSet()
    // Se l'elenco ha già tutti i nomi, si aggiunge un numero: l'elenco è finito, quindi due nomi liberi ci sono sempre
    val (a, b) = generateSequence(0) { it + 1 }
        .flatMap { i -> EXAMPLE_NAMES.asSequence().map { if (i == 0) it else "$it$i" } }
        .filter { foldText(it) !in known }
        .take(2)
        .toList()
    return """
Leggi una spesa e rispondi solo con un oggetto JSON, senza altro testo.
$FIELDS
Ruoli: MINE mia; OF_PERSON di una persona, pagata da me; PAID_BY_PERSON mia, pagata da una persona; OFFERED_BY offerta da una persona; IGNORED di altri; SPLIT divisa, shares con la mia quota e poi una per persona.
Importi in euro come scritti, per esempio "1,20" o "30", senza somme. Ogni id viene solo dagli elenchi sotto: se non c'è, ometti il campo. Una persona che non è nell'elenco ha solo "name". Un conto non è una persona. uncertain: PLACE, TIME, CATEGORY, ACCOUNT, TOTAL.

${examples(a, b)}

Elenchi (id nome):
Categorie: ${catalog.categories.line()}
Conti: ${catalog.accounts.line()} (abituale ${catalog.defaultAccountId})
Persone: ${catalog.people.line()}
Negozi: ${catalog.places.line()}
Tag: ${catalog.tags.line()}

Adesso: $time (ieri è il giorno prima)
Frase: "${phrase.trim()}"
Righe lette:
${if (ocr.isEmpty()) "(nessuna)" else ocr.joinToString("\n") { it.text }}
""".trim()
}
