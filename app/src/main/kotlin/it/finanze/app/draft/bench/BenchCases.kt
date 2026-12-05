package it.finanze.app.draft.bench

import it.finanze.app.draft.Draft
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.Named
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** Una riga attesa: importo in centesimi e nome del `LineRole`. Le persone servono a costruire l'elenco del banco. */
@Serializable
data class ExpectedLine(val amountCents: Long?, val role: String, val people: List<String> = emptyList())

/**
 * Il JSON atteso di un caso, `<nome>.json`:
 * `{"lines":[{"amountCents":300,"role":"MINE"},{"amountCents":500,"role":"OF_PERSON","people":["Nicola"]}]}`
 */
@Serializable
data class ExpectedCase(val lines: List<ExpectedLine>)

/** Un caso del banco di prova: la frase di `<nome>.txt`, la foto `<nome>.jpg` se c'è e il risultato atteso. */
data class BenchCase(val name: String, val phrase: String, val photo: File?, val expected: ExpectedCase)

private val json = Json { ignoreUnknownKeys = true }

/** I casi di [dir], uno per ogni `<nome>.json`, in ordine di nome. */
fun loadBenchCases(dir: File): List<BenchCase> =
    dir.listFiles { f -> f.isFile && f.extension == "json" }.orEmpty().sortedBy { it.name }.map { f ->
        val name = f.nameWithoutExtension
        BenchCase(
            name = name,
            phrase = File(dir, "$name.txt").takeIf { it.isFile }?.readText()?.trim().orEmpty(),
            photo = File(dir, "$name.jpg").takeIf { it.isFile },
            expected = json.decodeFromString(f.readText()),
        )
    }

/** L'elenco per il banco: qualche categoria e conto, e come persone tutti i nomi dei casi. */
fun benchCatalog(cases: List<BenchCase>): Catalog = Catalog(
    categories = listOf(Named("c1", "Spesa"), Named("c2", "Ristoranti"), Named("c3", "Bar e caffè")),
    accounts = listOf(Named("a1", "Carta"), Named("a2", "Contanti")),
    people = cases.flatMap { c -> c.expected.lines.flatMap { it.people } }.distinct().sorted()
        .mapIndexed { i, name -> Named("p${i + 1}", name) },
    places = emptyList(),
    tags = emptyList(),
    defaultAccountId = "a1",
)

/**
 * Le differenze tra atteso e bozza, confrontando solo ruoli e importi delle righe che toccano i soldi dell'utente:
 * le righe `IGNORED` non contano, né nell'atteso né nella bozza. Senza badare all'ordine. Vuota se è corretta.
 */
fun checkCase(expected: ExpectedCase, actual: Draft): List<String> {
    val want = expected.lines.filter { it.role != LineRole.IGNORED.name }.map { "${it.role} ${it.amountCents}" }.sorted()
    val got = actual.lines.filter { it.role != LineRole.IGNORED }.map { "${it.role.name} ${it.amountCents}" }.sorted()
    if (want == got) return emptyList()
    val missing = want.toMutableList().apply { got.forEach { remove(it) } }
    val extra = got.toMutableList().apply { want.forEach { remove(it) } }
    return listOf("mancano $missing, in più $extra")
}
