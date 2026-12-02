package it.finanze.app.domain

import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.data.local.TransactionEntity
import java.security.MessageDigest
import java.time.ZoneId

/** Tessera "abituale": [amountCents] null = importo variabile (si mostra con "~" e [typicalCents]). */
data class QuickEntry(
    val key: String,
    val label: String,
    val place: String?,
    /** Articolo come scritto l'ultima volta (spec §14.3); null = nessuno, l'etichetta è la categoria. */
    val item: String? = null,
    val icon: IconKey,
    val type: Int,
    val categoryId: String,
    val sourceAccountId: String,
    val destinationAccountId: String?,
    val tagIds: List<String>,
    val amountCents: Long?,
    val typicalCents: Long?,
    val directSave: Boolean,
    val pinned: Boolean,
)

object QuickEntries {
    private const val MIN_OCCORRENZE = 3
    private const val SOGLIA_IMPORTO_FISSO = 0.7

    private fun csv(s: String) = s.split(',').filter { it.isNotEmpty() }

    /**
     * Parte "articolo" della chiave: i primi 12 caratteri esadecimali dello SHA-256 dell'articolo
     * normalizzato, vuota senza articolo. Le chiavi fissate stanno in un testo separato da virgole:
     * l'articolo così com'è (es. "Pane, latte") lo spezzerebbe.
     */
    fun itemKey(item: String?): String {
        val n = item?.let(Items::norm).orEmpty()
        if (n.isEmpty()) return ""
        val hash = MessageDigest.getInstance("SHA-256").digest(n.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }.take(12)
    }

    private fun mediana(valori: List<Long>): Long {
        val v = valori.sorted()
        val n = v.size
        return if (n % 2 == 1) v[n / 2] else (v[n / 2 - 1] + v[n / 2]) / 2
    }

    /** Chiave di raggruppamento dei suggerimenti; i campi assenti sono stringhe vuote. */
    private data class Gruppo(
        val categoryId: String, val place: String, val source: String, val destination: String, val item: String,
    )

    private class Candidata(val entry: QuickEntry, val score: Int, val ultimo: Long, val daTemplate: Boolean)

    /** [now] in secondi epoch: serve alla finestra di 90 giorni, il dominio non legge l'orologio. */
    fun build(
        templates: List<TemplateEntity>,
        history: List<TransactionEntity>,
        categories: List<CategoryEntity>,
        tags: List<TagEntity>,
        placeIds: Set<String>,
        type: Int,
        hour: Int,
        zone: ZoneId,
        pinned: List<String>,
        noDirectSave: Set<String>,
        now: Long,
        max: Int = 8,
    ): List<QuickEntry> {
        val nomeCategoria = categories.associate { it.id to it.name }
        val nomeTag = tags.associate { it.id to it.name }
        val recenti = Places.inWindow(history, now).filter { it.type == type }

        fun entry(
            key: String, categoryId: String, source: String, dest: String?, tagIds: List<String>,
            amount: Long?, typical: Long?, item: String?,
        ): QuickEntry {
            val categoria = nomeCategoria[categoryId].orEmpty()
            return QuickEntry(
                key = key,
                label = item ?: categoria,
                item = item,
                place = tagIds.firstOrNull { it in placeIds }?.let { nomeTag[it] },
                icon = iconFor(categoria),
                type = type,
                categoryId = categoryId,
                sourceAccountId = source,
                destinationAccountId = dest,
                tagIds = tagIds,
                amountCents = amount,
                typicalCents = typical,
                directSave = amount != null && key !in noDirectSave,
                pinned = key in pinned,
            )
        }

        fun stessoGruppo(tx: TransactionEntity, c: String, s: String, d: String?) =
            tx.categoryId == c && tx.sourceAccountId == s && tx.destinationAccountId == d

        val daTemplate = templates
            .filter { it.templateType == 1 && !it.hidden && it.type == type }
            .map { t ->
                val importo = t.amountCents.takeIf { it > 0 }
                val usi = recenti.filter { stessoGruppo(it, t.categoryId, t.sourceAccountId, t.destinationAccountId) }
                Candidata(
                    entry("t:${t.id}", t.categoryId, t.sourceAccountId, t.destinationAccountId, csv(t.tagIds), importo, null, Items.itemOf(t.comment)),
                    Places.score(usi, hour, zone), usi.maxOfOrNull { it.time } ?: 0L, true,
                )
            }

        val suggerimenti = recenti
            .groupBy {
                Gruppo(
                    it.categoryId, Places.placeOf(it, placeIds).orEmpty(), it.sourceAccountId,
                    it.destinationAccountId.orEmpty(), Items.itemOf(it.comment)?.let(Items::norm).orEmpty(),
                )
            }
            .filter { it.value.size >= MIN_OCCORRENZE }
            .map { (k, txs) ->
                val importi = txs.map { it.sourceAmount }
                val (piuComune, quante) = importi.groupingBy { it }.eachCount().maxByOrNull { it.value }!!
                val fisso = quante.toDouble() / importi.size >= SOGLIA_IMPORTO_FISSO
                val ultima = txs.maxByOrNull { it.time }!!
                Candidata(
                    entry(
                        "s:${k.categoryId}|${k.place}|${k.source}|${k.destination}|${itemKey(k.item)}",
                        k.categoryId, k.source, k.destination.ifEmpty { null }, csv(ultima.tagIds),
                        if (fisso) piuComune else null, if (fisso) null else mediana(importi),
                        Items.itemOf(ultima.comment),
                    ),
                    Places.score(txs, hour, zone), ultima.time, false,
                )
            }
            .filter { s ->
                daTemplate.none { t ->
                    t.entry.categoryId == s.entry.categoryId && t.entry.sourceAccountId == s.entry.sourceAccountId &&
                        t.entry.amountCents == s.entry.amountCents &&
                        t.entry.item?.let(Items::norm) == s.entry.item?.let(Items::norm)
                }
            }

        val ordinate = (daTemplate + suggerimenti).sortedWith(
            compareBy<Candidata> { c -> pinned.indexOf(c.entry.key).let { if (it < 0) Int.MAX_VALUE else it } }
                .thenByDescending { it.score }
                .thenByDescending { it.ultimo }
                .thenByDescending { it.daTemplate },
        )
        return ordinate.take(max).map { it.entry }
    }
}
