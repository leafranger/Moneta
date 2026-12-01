package it.finanze.app.domain

import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import java.time.Instant
import java.time.ZoneId

/** I "luoghi" sono i tag del gruppo di tag chiamato "luogo". */
object Places {
    const val GIORNI_FINESTRA = 90L
    private const val SECONDI_GIORNO = 86_400L

    fun groupId(groups: List<TagGroupEntity>): String? =
        groups.firstOrNull { it.name.trim().equals("luogo", ignoreCase = true) }?.id

    /** Primo tag della transazione che è un luogo, se c'è. */
    fun placeOf(tx: TransactionEntity, placeIds: Set<String>): String? =
        tx.tagIds.split(',').firstOrNull { it.isNotEmpty() && it in placeIds }

    /** Vero se l'ora della transazione dista al massimo 2 ore da [hour] (con giro di mezzanotte). */
    internal fun nearHour(tx: TransactionEntity, hour: Int, zone: ZoneId): Boolean {
        val h = Instant.ofEpochSecond(tx.time).atZone(zone).hour
        val d = Math.abs(h - hour)
        return minOf(d, 24 - d) <= 2
    }

    /** Punteggio: 3 × usi a ora simile + 1 × usi totali. */
    internal fun score(txs: List<TransactionEntity>, hour: Int, zone: ZoneId): Int =
        3 * txs.count { nearHour(it, hour, zone) } + txs.size

    internal fun inWindow(history: List<TransactionEntity>, now: Long): List<TransactionEntity> =
        history.filter { it.time <= now && it.time >= now - GIORNI_FINESTRA * SECONDI_GIORNO }

    /** Luoghi più probabili ora; [now] in secondi epoch (finestra degli ultimi 90 giorni). */
    fun suggest(
        history: List<TransactionEntity>,
        placeIds: Set<String>,
        hour: Int,
        zone: ZoneId,
        now: Long,
        limit: Int = 4,
    ): List<String> =
        inWindow(history, now)
            .mapNotNull { tx -> placeOf(tx, placeIds)?.let { it to tx } }
            .groupBy({ it.first }, { it.second })
            .entries
            .sortedWith(
                compareByDescending<Map.Entry<String, List<TransactionEntity>>> { score(it.value, hour, zone) }
                    .thenByDescending { e -> e.value.maxOf { it.time } },
            )
            .take(limit)
            .map { it.key }
}
