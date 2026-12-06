package it.finanze.app.domain

import it.finanze.app.data.local.AccountEntity

/**
 * Riepilogo della scheda Conti: patrimonio (debiti esclusi) e quota di ogni conto. Le persone (conti di tipo Credito)
 * non ci sono: stanno nella scheda Debiti (vedi [people]).
 */
data class AccountsSummary(val netWorthCents: Long, val accounts: List<AccountShare>)

/** Categoria dei conti di tipo Credito: in Moneta sono le persone. Il server li segna comunque come attività. */
const val PERSON_ACCOUNT_CATEGORY = 6

/**
 * Un conto nel riepilogo. [percent] è la quota sulla somma dei saldi positivi (0 per i saldi
 * non positivi); [colorIndex] è la posizione nell'elenco, usata per il colore della serie.
 */
data class AccountShare(val id: String, val name: String, val balanceCents: Long, val percent: Int, val colorIndex: Int)

/**
 * Conti non nascosti di tipo attività, persone escluse, nell'ordine ricevuto (quello di visualizzazione).
 * Le percentuali usano il metodo del resto maggiore: arrotondate per difetto, i punti mancanti
 * vanno ai resti più grandi, così la somma è esattamente 100 (o 0 se nessun saldo è positivo).
 */
fun summarize(accounts: List<AccountEntity>): AccountsSummary {
    val visibili = accounts.filter { !it.hidden && it.isAsset && it.category != PERSON_ACCOUNT_CATEGORY }
    val positivi = visibili.sumOf { maxOf(it.balanceCents, 0L) }
    val quote = IntArray(visibili.size)
    if (positivi > 0) {
        val resti = LongArray(visibili.size)
        visibili.forEachIndexed { i, a ->
            val b = maxOf(a.balanceCents, 0L)
            quote[i] = (b * 100 / positivi).toInt()
            resti[i] = b * 100 % positivi
        }
        val mancanti = 100 - quote.sum()
        // A parità di resto vince il conto che viene prima
        visibili.indices.sortedByDescending { resti[it] }.take(mancanti).forEach { quote[it]++ }
    }
    return AccountsSummary(
        netWorthCents = visibili.sumOf { it.balanceCents },
        accounts = visibili.mapIndexed { i, a -> AccountShare(a.id, a.name, a.balanceCents, quote[i], i) },
    )
}
