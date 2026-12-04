package it.finanze.app.domain

import it.finanze.app.data.local.TransactionEntity
import java.util.Locale

/**
 * Articolo ("Cosa", spec §14.3): sul server sta nella descrizione del movimento, prima di " — ";
 * dopo il separatore c'è la nota. Gli articoli si confrontano senza maiuscole e spazi ai bordi.
 */
object Items {
    const val SEPARATORE = " — "
    const val MAX_DESCRIZIONE = 255

    /** Testo prima di " — " (o tutta la descrizione), senza spazi ai bordi; null se vuoto. */
    fun itemOf(comment: String): String? = comment.substringBefore(SEPARATORE).trim().ifEmpty { null }

    /** Testo dopo " — ", senza spazi ai bordi; null se non c'è. */
    fun noteOf(comment: String): String? =
        if (SEPARATORE in comment) comment.substringAfter(SEPARATORE).trim().ifEmpty { null } else null

    /** Chiave di confronto: "tè al limone" = " Tè al Limone ". */
    fun norm(item: String): String = item.trim().lowercase(Locale.ITALIAN)

    /** Descrizione da salvare: "articolo — nota", solo uno dei due o vuota; al massimo 255 caratteri. */
    fun compose(item: String?, note: String?): String {
        val a = item?.trim().orEmpty()
        val b = note?.trim().orEmpty()
        val testo = if (a.isNotEmpty() && b.isNotEmpty()) "$a$SEPARATORE$b" else a.ifEmpty { b }
        return testo.take(MAX_DESCRIZIONE)
    }

    /**
     * Articoli più frequenti nel negozio [placeId] negli ultimi 90 giorni (a parità, il più recente),
     * scritti come l'ultima volta. Senza negozio si guarda tutto [history].
     */
    fun suggest(
        history: List<TransactionEntity>,
        placeId: String?,
        placeIds: Set<String>,
        now: Long,
        limit: Int = 4,
    ): List<String> =
        Places.inWindow(history, now)
            .filter { placeId == null || Places.placeOf(it, placeIds) == placeId }
            .mapNotNull { tx -> itemOf(tx.comment)?.let { it to tx.time } }
            .groupBy { norm(it.first) }
            .values
            .sortedWith(
                compareByDescending<List<Pair<String, Long>>> { it.size }
                    .thenByDescending { g -> g.maxOf { it.second } },
            )
            .take(limit)
            .map { g -> g.maxBy { it.second }.first }

    /** Ultima categoria usata per l'articolo [item] nel negozio [placeId], poi per l'articolo ovunque; null se mai visto. */
    fun categoryFor(
        history: List<TransactionEntity>,
        item: String?,
        placeId: String?,
        placeIds: Set<String>,
    ): String? {
        val chiave = item?.let(::norm)?.ifEmpty { null } ?: return null
        val stesso = history.filter { tx -> itemOf(tx.comment)?.let(::norm) == chiave }
        val nelNegozio = placeId?.let { p -> stesso.filter { Places.placeOf(it, placeIds) == p } }.orEmpty()
        return (nelNegozio.maxByOrNull { it.time } ?: stesso.maxByOrNull { it.time })?.categoryId
    }
}
