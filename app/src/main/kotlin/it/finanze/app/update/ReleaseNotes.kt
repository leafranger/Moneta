package it.finanze.app.update

/** Un pezzo di testo di una riga, in grassetto o no. */
data class Span(val text: String, val bold: Boolean)

/** Le righe delle note di una release: il markdown semplice del changelog. */
sealed interface NoteBlock {
    /** Righe che iniziano con #, ## o ###. */
    data class Heading(val spans: List<Span>) : NoteBlock
    /** Righe che iniziano con "- " o "* ". */
    data class Bullet(val spans: List<Span>) : NoteBlock
    /** Ogni altra riga non vuota. */
    data class Paragraph(val spans: List<Span>) : NoteBlock
}

private val TITOLO = Regex("""^#{1,6}\s+(.*)$""")
private val PUNTO = Regex("""^[-*]\s+(.*)$""")

/** Titoli, elenchi e **grassetto**; il resto come testo. Le righe vuote si saltano. */
fun parseNotes(markdown: String): List<NoteBlock> =
    markdown.replace("\r\n", "\n").lines().map { it.trim() }.filter { it.isNotEmpty() }.map { riga ->
        TITOLO.matchEntire(riga)?.let { return@map NoteBlock.Heading(spans(it.groupValues[1])) }
        PUNTO.matchEntire(riga)?.let { return@map NoteBlock.Bullet(spans(it.groupValues[1])) }
        NoteBlock.Paragraph(spans(riga))
    }

/** Divide la riga sui ** a coppie; un ** senza chiusura resta testo. */
private fun spans(testo: String): List<Span> {
    val risultato = mutableListOf<Span>()
    var resto = testo
    while (true) {
        val apre = resto.indexOf("**")
        val chiude = if (apre >= 0) resto.indexOf("**", apre + 2) else -1
        if (apre < 0 || chiude < 0) break
        if (apre > 0) risultato += Span(resto.substring(0, apre), false)
        if (chiude > apre + 2) risultato += Span(resto.substring(apre + 2, chiude), true)
        resto = resto.substring(chiude + 2)
    }
    if (resto.isNotEmpty()) risultato += Span(resto, false)
    return risultato
}
