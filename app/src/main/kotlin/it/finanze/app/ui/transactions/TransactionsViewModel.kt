package it.finanze.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.DayGroup
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.domain.TxFilter
import it.finanze.app.domain.TxRow
import it.finanze.app.domain.filterRows
import it.finanze.app.domain.groupByDay
import it.finanze.app.domain.iconFor
import it.finanze.app.domain.rowStatusOf
import it.finanze.app.ui.formatCents
import it.finanze.ezb.dto.TxType
import java.time.ZoneId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Stato dell'elenco. [total] sono le righe prima di filtro e ricerca (0 = niente scaricato). */
data class TransactionsUi(
    val groups: List<DayGroup>,
    val filter: TxFilter,
    val query: String,
    val total: Int,
)

private const val RECENTI = 500

/** Riga dell'elenco: titolo = articolo se c'è, altrimenti categoria; sottotitolo = categoria · negozio (trasferimenti: "A → B"). */
internal fun buildTxRow(
    t: TransactionEntity,
    categorie: Map<String, String>,
    conti: Map<String, String>,
    nomiTag: Map<String, String>,
    luoghi: Set<String>,
    error: String? = null,
    sending: Boolean = false,
    maybeOnServer: Boolean = false,
): TxRow {
    val categoria = categorie[t.categoryId]
    val articolo = Items.itemOf(t.comment)
    val trasferimento = t.type == TxType.TRANSFER.code
    val negozio = Places.placeOf(t, luoghi)?.let { nomiTag[it] }
    val sottotitolo = when {
        trasferimento -> "${conti[t.sourceAccountId] ?: "—"} → ${conti[t.destinationAccountId] ?: "—"}"
        articolo != null -> listOfNotNull(categoria, negozio ?: conti[t.sourceAccountId]).joinToString(" · ")
        else -> negozio ?: conti[t.sourceAccountId].orEmpty()
    }
    val (testo, positivo) = when (t.type) {
        TxType.EXPENSE.code -> formatCents(-t.sourceAmount, signed = true) to false
        TxType.INCOME.code -> formatCents(t.sourceAmount, signed = true) to true
        else -> formatCents(t.sourceAmount) to false
    }
    return TxRow(
        tx = t,
        title = articolo ?: categoria ?: "—",
        subtitle = sottotitolo,
        icon = when {
            trasferimento -> IconKey.TRANSFER
            categoria != null -> iconFor(categoria)
            else -> IconKey.OTHER
        },
        amountText = testo,
        positive = positivo,
        status = rowStatusOf(t.syncStatus),
        error = error,
        sending = sending,
        maybeOnServer = maybeOnServer,
    )
}

/**
 * Elenco Movimenti: ultime $RECENTI transazioni del database locale, per giorno, con filtro per tipo e ricerca.
 * [clock] in millisecondi epoch; i giorni sono quelli di [zone].
 */
class TransactionsViewModel(
    db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val clock: () -> Long,
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
    private val onQueued: () -> Unit = {},
) : ViewModel() {

    private val filter = MutableStateFlow(TxFilter.ALL)
    private val query = MutableStateFlow("")
    private val adesso = MutableStateFlow(clock())

    private class Riferimenti(
        val categorie: Map<String, String>,
        val conti: Map<String, String>,
        val nomiTag: Map<String, String>,
        val luoghi: Set<String>,
    )

    private val riferimenti = combine(
        db.categoryDao().observeAll(),
        db.accountDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
    ) { cats, accs, tags, groups ->
        val gruppoLuogo = Places.groupId(groups)
        Riferimenti(
            categorie = cats.associate { it.id to it.name },
            conti = accs.associate { it.id to it.name },
            nomiTag = tags.associate { it.id to it.name },
            luoghi = tags.filter { it.groupId == gruppoLuogo }.map { it.id }.toSet(),
        )
    }

    // Riga di coda di ogni spesa non ancora sul server, per localId
    private val code = db.outboxDao().observeTransactionRows().map { righe -> righe.associateBy { it.entityId } }

    private val righe = combine(db.transactionDao().observeVisible(RECENTI), riferimenti, code) { txs, rif, coda ->
        txs.map { t ->
            val out: OutboxEntity? = coda[t.localId]
            // Il motivo si mostra solo per le spese ferme (errore o da controllare)
            val fermo = out?.status == OutboxStatus.FAILED || out?.status == OutboxStatus.NEEDS_REVIEW
            buildTxRow(
                t, rif.categorie, rif.conti, rif.nomiTag, rif.luoghi,
                error = out?.lastError?.takeIf { fermo },
                sending = out?.status == OutboxStatus.PROCESSING,
                maybeOnServer = out?.ambiguousSince != null,
            )
        }
    }

    val ui: StateFlow<TransactionsUi> = combine(righe, filter, query, adesso) { rows, f, q, ora ->
        TransactionsUi(groupByDay(filterRows(rows, f, q), ora / 1000, zone), f, q, rows.size)
    }.catch {
        // Database chiuso dal blocco mentre la schermata se ne va
        emit(TransactionsUi(emptyList(), TxFilter.ALL, "", 0))
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        TransactionsUi(emptyList(), TxFilter.ALL, "", 0),
    )

    fun setFilter(f: TxFilter) {
        filter.value = f
    }

    fun setQuery(q: String) {
        query.value = q
    }

    /** Rilegge l'orologio: "Oggi" cambia a mezzanotte. La schermata lo chiama a intervalli. */
    fun refresh() {
        adesso.value = clock()
    }

    /** Toglie dal telefono una spesa mai arrivata sul server: in coda, in errore o da controllare. */
    fun delete(localId: String) {
        viewModelScope.launch { writer.discard(localId) }
    }

    /** Rimette in coda una spesa in errore e chiede subito un invio. */
    fun retry(localId: String) {
        viewModelScope.launch { if (writer.retry(localId)) onQueued() }
    }

    /** "Invia comunque" per una spesa da controllare: riparte senza cercarla sul server. */
    fun sendAnyway(localId: String) {
        viewModelScope.launch { if (writer.sendAnyway(localId)) onQueued() }
    }

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(
            db: FinanzeDatabase,
            writer: LocalWriter,
            clock: () -> Long = { System.currentTimeMillis() },
            zone: ZoneId = ZoneId.of("Europe/Rome"),
            onQueued: () -> Unit = {},
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { TransactionsViewModel(db, writer, clock, zone, onQueued) }
        }
    }
}
