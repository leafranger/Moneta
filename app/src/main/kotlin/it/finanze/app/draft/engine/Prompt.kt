package it.finanze.app.draft.engine

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private fun List<Named>.block(): String = if (isEmpty()) "(nessuno)" else joinToString("\n") { "- ${it.id}: ${it.name}" }

private val EXAMPLES = """
Esempi (importi in centesimi, solo JSON):
Frase: "" righe: Panino 3,00; Acqua 2,50
{"lines":[{"text":"Panino","amountCents":300,"role":"MINE"},{"text":"Acqua","amountCents":250,"role":"MINE"}]}
Frase: "panino e acqua sono miei" righe: Panino 3,00; Acqua 2,50; Spritz 5,00
{"lines":[{"text":"Panino","amountCents":300,"role":"MINE"},{"text":"Acqua","amountCents":250,"role":"MINE"},{"text":"Spritz","amountCents":500,"role":"IGNORED"}]}
Frase: "lo spritz di Nicola l'ho pagato io" righe: Spritz 5,00
{"lines":[{"text":"Spritz","amountCents":500,"role":"OF_PERSON","people":[{"accountId":"ex-persona-1","name":"Nicola"}]}]}
Frase: "il mio caffè l'ha pagato Nicola" righe: Caffè 1,20
{"lines":[{"text":"Caffè","amountCents":120,"role":"PAID_BY_PERSON","people":[{"accountId":"ex-persona-1","name":"Nicola"}]}]}
Frase: "Nicola mi ha offerto l'acqua" righe: Acqua 2,50
{"lines":[{"text":"Acqua","amountCents":250,"role":"OFFERED_BY","people":[{"accountId":"ex-persona-1","name":"Nicola"}]}]}
Frase: "il vino l'abbiamo diviso io e Nicola, ho pagato io" righe: Vino 12,00
{"lines":[{"text":"Vino","amountCents":1200,"role":"SPLIT","people":[{"accountId":"ex-persona-1","name":"Nicola"}],"shares":[1,1]}]}
""".trim()

/** Il testo per un modello: istruzioni, elenco chiuso, esempi con i sei ruoli, dati. L'uscita è un solo oggetto JSON. */
fun buildPrompt(ocr: List<OcrLine>, phrase: String, now: Long, catalog: Catalog): String {
    val time = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").format(Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()))
    return """
Interpreta uno scontrino o una spesa e rispondi solo con un oggetto JSON, senza altro testo.
Ruoli delle righe: MINE (mia), OF_PERSON (di una persona, l'ho pagata io), PAID_BY_PERSON (mia, pagata da una persona), OFFERED_BY (offerta da una persona), IGNORED (di altri, nulla da registrare), SPLIT (divisa tra persone, con le quote in "shares": la mia per prima, poi una per persona).
Campi: place, placeTagId, date ("AAAA-MM-GG") e time ("HH:mm") di quando è stata fatta la spesa, receiptTotalCents, lines, categoryId, accountId, tagIds, uncertain (nomi dei campi di cui non sei sicuro: PLACE, TIME, CATEGORY, ACCOUNT, TOTAL).
Importi interi in centesimi, come letti: non fare somme né quote in importi. Scegli categoria, conto, negozio e tag solo dagli id dell'elenco. Una persona fuori elenco: solo il nome, senza accountId.

Categorie:
${catalog.categories.block()}
Conti:
${catalog.accounts.block()}
Persone:
${catalog.people.block()}
Negozi:
${catalog.places.block()}
Tag:
${catalog.tags.block()}
Conto abituale: ${catalog.defaultAccountId}

$EXAMPLES

Adesso: $time (data e ora; per "ieri" usa il giorno prima)
Frase: "${phrase.trim()}"
Righe lette:
${if (ocr.isEmpty()) "(nessuna)" else ocr.joinToString("\n") { it.text }}
""".trim()
}
