package it.finanze.app.domain

import java.text.Normalizer

/** Chiave semantica dell'icona di una categoria; la mappa verso l'immagine sta nella UI. */
enum class IconKey { CAFE, BAR, RESTAURANT, GROCERY, FUEL, GAME, TRANSPORT, SUBSCRIPTION, SALARY, REFUND, GIFT, TRANSFER, CASH, OTHER }

// Prefissi (o parole intere, se terminano con "$") in ordine di priorità.
private val regoleIcone: List<Pair<IconKey, List<String>>> = listOf(
    IconKey.CAFE to listOf("caff"),
    IconKey.BAR to listOf("bar$", "aperit"),
    IconKey.RESTAURANT to listOf("ristor", "pizz", "pranzo", "cena$"),
    IconKey.GROCERY to listOf("spesa", "supermerc", "aliment"),
    IconKey.FUEL to listOf("benzin", "carbur"),
    IconKey.GAME to listOf("gioc", "scommess", "lotter"),
    IconKey.TRANSPORT to listOf("treno", "bus$", "autobus", "trasport", "parchegg"),
    IconKey.SUBSCRIPTION to listOf("abbonam"),
    IconKey.SALARY to listOf("stipend"),
    IconKey.REFUND to listOf("rimbors"),
    IconKey.GIFT to listOf("regal"),
)

/** Sceglie l'icona dal nome della categoria (minuscole, senza accenti, per parole). */
fun iconFor(categoryName: String): IconKey {
    val parole = Normalizer.normalize(categoryName.lowercase(), Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"), "")
        .split(Regex("[^a-z0-9]+"))
        .filter { it.isNotEmpty() }
    for ((icona, prefissi) in regoleIcone) {
        val trovata = parole.any { p ->
            prefissi.any { r -> if (r.endsWith("$")) p == r.dropLast(1) else p.startsWith(r) }
        }
        if (trovata) return icona
    }
    return IconKey.OTHER
}
