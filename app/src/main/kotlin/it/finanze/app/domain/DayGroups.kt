package it.finanze.app.domain

import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** Stato di sincronizzazione come lo vede l'elenco: solo ciò che non è a posto viene segnalato. */
enum class RowStatus { OK, PENDING, ERROR, REVIEW, CONFLICT }

/** Filtro per tipo dell'elenco Movimenti. */
enum class TxFilter { ALL, EXPENSE, INCOME, TRANSFER }

/** Una riga già pronta da mostrare: testi, icona e importo con segno. */
data class TxRow(
    val tx: TransactionEntity,
    val title: String,
    val subtitle: String,
    val icon: IconKey,
    val amountText: String,
    val positive: Boolean,
    val status: RowStatus,
    /** Motivo dell'errore o del dubbio, preso dalla riga di coda; null se la riga è a posto. */
    val error: String? = null,
    /** La riga di coda è in invio adesso: non si può eliminare. */
    val sending: Boolean = false,
    /** Un invio precedente ha avuto esito sconosciuto: la spesa potrebbe essere già sul server. */
    val maybeOnServer: Boolean = false,
)

/** Le righe di un giorno, con l'etichetta da mostrare ("Oggi", "Ieri", "lun 18", "18 nov"). */
data class DayGroup(val label: String, val rows: List<TxRow>)

/** synced → OK; pending/processing → PENDING; failed → ERROR; needs_review → REVIEW; conflict → CONFLICT. */
fun rowStatusOf(syncStatus: String): RowStatus = when (syncStatus) {
    SyncStatus.PENDING, SyncStatus.PROCESSING -> RowStatus.PENDING
    SyncStatus.FAILED -> RowStatus.ERROR
    SyncStatus.NEEDS_REVIEW -> RowStatus.REVIEW
    SyncStatus.CONFLICT -> RowStatus.CONFLICT
    else -> RowStatus.OK
}

private val ITALIANO = Locale.ITALIAN
private val GIORNO_SETTIMANA = DateTimeFormatter.ofPattern("EEE d", ITALIANO)
private val GIORNO_MESE = DateTimeFormatter.ofPattern("d MMM", ITALIANO)
private val GIORNO_MESE_ANNO = DateTimeFormatter.ofPattern("d MMM yyyy", ITALIANO)

private fun label(day: LocalDate, today: LocalDate): String {
    val diff = ChronoUnit.DAYS.between(day, today)
    return when {
        diff == 0L -> "Oggi"
        diff == 1L -> "Ieri"
        diff in 2..6 -> GIORNO_SETTIMANA.format(day)
        day.year == today.year -> GIORNO_MESE.format(day)
        else -> GIORNO_MESE_ANNO.format(day)
    }
}

/**
 * Raggruppa per giorno (secondo [zone]); [now] in secondi epoch. Righe e gruppi dal più recente.
 * Un giorno nel futuro non è "Oggi": prende la data per esteso.
 */
fun groupByDay(rows: List<TxRow>, now: Long, zone: ZoneId): List<DayGroup> {
    val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
    return rows
        .sortedByDescending { it.tx.time }
        .groupBy { Instant.ofEpochSecond(it.tx.time).atZone(zone).toLocalDate() }
        .entries
        .sortedByDescending { it.key }
        .map { (day, list) -> DayGroup(label(day, today), list) }
}

/** Applica il filtro per tipo e la ricerca (categoria, negozio, descrizione; senza maiuscole). */
fun filterRows(rows: List<TxRow>, filter: TxFilter, query: String): List<TxRow> {
    val q = query.trim().lowercase(ITALIANO)
    return rows.filter { r ->
        val tipoOk = when (filter) {
            TxFilter.ALL -> true
            TxFilter.EXPENSE -> r.tx.type == 3
            TxFilter.INCOME -> r.tx.type == 2
            TxFilter.TRANSFER -> r.tx.type == 4
        }
        tipoOk && (q.isEmpty() || listOf(r.title, r.subtitle, r.tx.comment).any { it.lowercase(ITALIANO).contains(q) })
    }
}
