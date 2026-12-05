package it.finanze.app.draft.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun List<Named>.line(): String = if (isEmpty()) "(nessuno)" else joinToString("; ") { "${it.id} ${it.name}" }

/** Nomi per gli esempi: mai una persona dell'elenco, così il modello non copia una persona vera né un id. */
private val EXAMPLE_NAMES = listOf("Ugo", "Ada", "Ivo", "Eva", "Teo", "Lia")

/** Lo schema della risposta, detto una volta sola. */
private const val SCHEMA =
    """{"place":"…","placeTagId":"…","date":"AAAA-MM-GG","time":"HH:mm","receiptTotalCents":0,"categoryId":"…","accountId":"…",""" +
        """"tagIds":[],"uncertain":[],"lines":[{"text":"…","amountCents":0,"role":"MINE","people":[{"accountId":"…","name":"…"}],"shares":[]}]}"""

private fun examples(a: String, b: String) = """
Esempi, con persone che non sono negli elenchi:
"il mio panino, lo spritz di $a" | Panino 3,00; Spritz 5,00
{"lines":[{"text":"Panino","amountCents":300,"role":"MINE"},{"text":"Spritz","amountCents":500,"role":"OF_PERSON","people":[{"name":"$a"}]}]}
"il caffè me l'ha pagato $a, l'acqua me l'ha offerta $b, il gelato è di altri" | Caffè 1,20; Acqua 2,50; Gelato 3,00
{"lines":[{"text":"Caffè","amountCents":120,"role":"PAID_BY_PERSON","people":[{"name":"$a"}]},{"text":"Acqua","amountCents":250,"role":"OFFERED_BY","people":[{"name":"$b"}]},{"text":"Gelato","amountCents":300,"role":"IGNORED"}]}
"vino diviso a metà con $a" | Vino 12,00
{"lines":[{"text":"Vino","amountCents":1200,"role":"SPLIT","people":[{"name":"$a"}],"shares":[1,1]}]}
""".trim()

/**
 * Il testo per un modello piccolo, il più corto possibile: compito e schema, ruoli, regole sugli id, un esempio per
 * ruolo con persone inventate, poi gli elenchi e i dati. L'uscita è un solo oggetto JSON.
 */
fun buildPrompt(ocr: List<OcrLine>, phrase: String, now: Long, catalog: Catalog): String {
    val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
    val known = catalog.people.map { foldText(it.name).substringBefore(' ') }.toSet()
    val (a, b) = EXAMPLE_NAMES.filter { foldText(it) !in known }.take(2)
    return """
Leggi una spesa e rispondi solo con un oggetto JSON così, senza altro testo:
$SCHEMA
Ruoli: MINE mia; OF_PERSON di una persona, pagata da me; PAID_BY_PERSON mia, pagata da una persona; OFFERED_BY offerta da una persona; IGNORED di altri; SPLIT divisa, shares con la mia quota e poi una per persona.
Importi in centesimi come letti, senza somme. Ogni id viene solo dagli elenchi sotto: se non c'è, ometti il campo. Una persona che non è nell'elenco ha solo "name". Un conto non è una persona. uncertain: PLACE, TIME, CATEGORY, ACCOUNT, TOTAL.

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
