package it.finanze.app.domain

import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.ezb.dto.TxType
import it.finanze.app.ui.formatCents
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

/**
 * Una riga già pronta da mostrare: testi, icona e importo con segno. Icona e colore sono quelli della
 * categoria (le figlie senza i propri ereditano dalla principale); null se la categoria non si conosce.
 */
data class TxRow(
    val tx: TransactionEntity,
    val title: String,
    val subtitle: String,
    val categoryIcon: IconKey2?,
    val categoryColor: Long?,
    /** Ora della spesa nel fuso in cui è stata registrata, "20:14". */
    val timeText: String,
    val amountText: String,
    val positive: Boolean,
    val status: RowStatus,
    /** Motivo dell'errore o del dubbio, preso dalla riga di coda; null se la riga è a posto. */
    val error: String? = null,
    /** La riga di coda è in invio adesso: non si può eliminare. */
    val sending: Boolean = false,
    /** Un invio precedente ha avuto esito sconosciuto: la spesa potrebbe essere già sul server. */
    val maybeOnServer: Boolean = false,
    /** Modifica consentita: nessun invio in corso, esito noto, nessun conflitto, e non una correzione di saldo. */
    val canEdit: Boolean = false,
    /** Eliminazione consentita: il server la lascia fare e non è in invio adesso. */
    val canDelete: Boolean = false,
    /** Modifica locale in attesa di conferma ([it.finanze.app.data.local.LocalChange]); null se la riga è quella del server. */
    val pendingChange: String? = null,
    /** Nome della categoria, anche quando il titolo è l'articolo: serve alla ricerca. */
    val categoryName: String = "",
)

/**
 * Le righe di un giorno, con l'etichetta da mostrare ("Oggi", "Ieri", "lun 18", "18 nov") e il totale
 * del giorno: entrate meno uscite, trasferimenti esclusi, con segno ("−31,30 €", "+1.850,00 €").
 */
data class DayGroup(val label: String, val rows: List<TxRow>, val totalText: String)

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
        .map { (day, list) -> DayGroup(label(day, today), list, dayTotal(list)) }
}

private fun dayTotal(rows: List<TxRow>): String =
    formatCents(
        rows.sumOf { r ->
            when (r.tx.type) {
                TxType.INCOME.code -> r.tx.sourceAmount
                TxType.EXPENSE.code -> -r.tx.sourceAmount
                else -> 0L
            }
        },
        signed = true,
    )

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
        tipoOk && (q.isEmpty() || listOf(r.title, r.subtitle, r.categoryName, r.tx.comment).any { it.lowercase(ITALIANO).contains(q) })
    }
}
