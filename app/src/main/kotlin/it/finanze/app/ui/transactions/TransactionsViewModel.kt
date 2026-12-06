package it.finanze.app.ui.transactions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.compose.ui.graphics.toArgb
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalChange
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.OutboxEntity
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.PictureRef
import it.finanze.app.data.remote.picturesList
import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.images.PictureMissing
import it.finanze.app.ui.images.PictureThumb
import it.finanze.app.ui.images.pictureThumbs
import it.finanze.ezb.SignedUrls
import it.finanze.app.domain.DayGroup
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.domain.RowStatus
import it.finanze.app.domain.TxFilter
import it.finanze.app.domain.TxRow
import it.finanze.app.domain.categoryNodes
import it.finanze.app.domain.filterRows
import it.finanze.app.domain.groupByDay
import it.finanze.app.domain.rowStatusOf
import it.finanze.app.ui.amount.whenText
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.edit.editResultMessage
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.formatHour
import it.finanze.app.ui.theme.colors
import it.finanze.ezb.dto.TxType
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** Ordine delle transazioni di uno scontrino come nel piano: prima le spese, poi i trasferimenti verso le persone. */
internal val ORDINE_SCONTRINO = compareBy<TransactionEntity>({ it.type != TxType.EXPENSE.code }, { it.localId })

/** Dati di riferimento di Movimenti e dettaglio, come stanno nel database locale. */
data class DetailRefs(
    val categories: List<CategoryEntity>,
    val accounts: List<AccountEntity>,
    val tags: List<TagEntity>,
    val groups: List<TagGroupEntity>,
)

/** [DetailRefs] già indicizzati per nome e id, da costruire una volta per tutte le righe. */
internal class Riferimenti(val refs: DetailRefs) {
    val categorie = refs.categories.associateBy { it.id }
    val nomiCategoria = refs.categories.associate { it.id to it.name }
    val conti = refs.accounts.associate { it.id to it.name }
    val nomiTag = refs.tags.associate { it.id to it.name }
    val luoghi: Set<String> = Places.groupId(refs.groups).let { gruppo ->
        refs.tags.filter { it.groupId == gruppo }.map { it.id }.toSet()
    }
    val nodi = categoryNodes(refs.categories)
}

/** Una transazione con tutti i dati da mostrare nel dettaglio; i campi assenti sono null o vuoti. */
data class TxDetail(
    val row: TxRow,
    /** "Principale › Figlia"; null per i trasferimenti e le categorie sconosciute. */
    val categoryPath: String?,
    val place: String?,
    val account: String,
    /** Conto di arrivo di un trasferimento. */
    val destination: String?,
    /** Importo di arrivo di un trasferimento, solo se diverso da quello di partenza. */
    val destinationAmountText: String?,
    val whenText: String,
    /** Nomi dei tag, senza il negozio. */
    val tags: List<String>,
    /** Nota: il testo dopo il separatore della descrizione. */
    val note: String?,
    val pictures: List<PictureThumb>,
    /** Giorni di conservazione delle foto (0 = sempre), per il testo "Oltre i N giorni". */
    val retentionDays: Int = 0,
    /** Le transazioni dello stesso scontrino, questa compresa, ognuna con il suo stato; vuoto fuori da uno scontrino. */
    val receipt: List<TxRow> = emptyList(),
)

/** Cosa serve a sapere se le foto di un dettaglio sono sul telefono: percorsi salvati, sessione, conservazione. */
internal data class ImageContext(
    val saved: Set<String> = emptySet(),
    val session: SessionStatus = SessionStatus.None,
    val retentionDays: Int = 0,
)

/**
 * Riga dell'elenco: titolo = "Cosa" se c'è, altrimenti categoria; sottotitolo = "negozio · conto"
 * (solo il conto senza negozio; trasferimenti: "Da → A"). [nodi] dà icona e colore della categoria.
 */
internal fun buildTxRow(
    t: TransactionEntity,
    categorie: Map<String, String>,
    conti: Map<String, String>,
    nomiTag: Map<String, String>,
    luoghi: Set<String>,
    error: String? = null,
    sending: Boolean = false,
    maybeOnServer: Boolean = false,
    nodi: Map<String, CategoryNode> = emptyMap(),
): TxRow {
    val categoria = categorie[t.categoryId]
    val articolo = Items.itemOf(t.comment)
    val trasferimento = t.type == TxType.TRANSFER.code
    val negozio = Places.placeOf(t, luoghi)?.let { nomiTag[it] }
    val sottotitolo = when {
        trasferimento -> "${conti[t.sourceAccountId] ?: "—"} → ${conti[t.destinationAccountId] ?: "—"}"
        else -> listOfNotNull(negozio, conti[t.sourceAccountId]).joinToString(" · ")
    }
    val (testo, positivo) = when (t.type) {
        TxType.EXPENSE.code -> formatCents(-t.sourceAmount, signed = true) to false
        TxType.INCOME.code -> formatCents(t.sourceAmount, signed = true) to true
        else -> formatCents(t.sourceAmount) to false
    }
    val stato = rowStatusOf(t.syncStatus)
    val nodo = nodi[t.categoryId]
    val esitoNoto = !maybeOnServer && stato != RowStatus.REVIEW
    return TxRow(
        tx = t,
        title = articolo ?: categoria ?: if (trasferimento) "Trasferimento" else "—",
        subtitle = sottotitolo,
        categoryIcon = if (trasferimento) EzbIcons.TRANSFER else nodo?.icon,
        categoryColor = if (trasferimento) TxKind.TRANSFER.colors().text.toArgb().toLong() and 0xFFFFFFFFL else nodo?.color,
        timeText = formatHour(t.time, t.utcOffset),
        amountText = testo,
        positive = positivo,
        status = stato,
        error = error,
        sending = sending,
        maybeOnServer = maybeOnServer,
        canEdit = t.editable && t.type != TxType.MODIFY_BALANCE.code && !sending && esitoNoto &&
            stato != RowStatus.CONFLICT && t.localChange != LocalChange.DELETE,
        canDelete = t.editable && !sending,
        pendingChange = t.localChange,
        categoryName = categoria.orEmpty(),
    )
}

/**
 * Dettaglio di [t]; la riga non ha motivo d'errore né stato d'invio (li aggiunge il ViewModel dalla coda).
 * La data è relativa a [now] (secondi epoch) nel fuso [zone]: "Oggi, 09:30", "Ieri, 20:14", "15 lug, 21:00".
 */
internal fun buildTxDetail(t: TransactionEntity, refs: DetailRefs, now: Long, zone: ZoneId): TxDetail {
    val rif = Riferimenti(refs)
    return buildTxDetail(t, rif, buildTxRow(t, rif.nomiCategoria, rif.conti, rif.nomiTag, rif.luoghi, nodi = rif.nodi), now, zone)
}

internal fun buildTxDetail(
    t: TransactionEntity,
    rif: Riferimenti,
    row: TxRow,
    now: Long,
    zone: ZoneId,
    images: ImageContext = ImageContext(),
    receipt: List<TxRow> = emptyList(),
): TxDetail {
    val trasferimento = t.type == TxType.TRANSFER.code
    val categoria = rif.categorie[t.categoryId]?.takeUnless { trasferimento }
    val padre = categoria?.takeIf { it.parentId != "0" }?.let { rif.categorie[it.parentId] }
    val luogo = Places.placeOf(t, rif.luoghi)
    return TxDetail(
        row = row,
        categoryPath = categoria?.let { c -> padre?.let { "${it.name} › ${c.name}" } ?: c.name },
        place = luogo?.let { rif.nomiTag[it] },
        account = rif.conti[t.sourceAccountId] ?: "—",
        destination = t.destinationAccountId?.takeIf { trasferimento }?.let { rif.conti[it] ?: "—" },
        destinationAmountText = t.destinationAmount
            ?.takeIf { trasferimento && it != t.sourceAmount }
            ?.let { formatCents(it) },
        whenText = whenText(t.time, now, zone),
        tags = t.tagIds.split(',').filter { it.isNotEmpty() && it != luogo }.mapNotNull { rif.nomiTag[it] },
        note = Items.noteOf(t.comment),
        pictures = pictureThumbs(
            t.picturesList().mapNotNull { SignedUrls.path(it.originalUrl) },
            images.saved, images.session, t.time, now, images.retentionDays,
        ),
        retentionDays = images.retentionDays,
        receipt = receipt,
    )
}

/**
 * Elenco Movimenti: ultime $RECENTI transazioni del database locale, per giorno, con filtro per tipo e ricerca.
 * [clock] in millisecondi epoch; i giorni sono quelli di [zone]. [onQueued] chiede un invio; [onReverted], dopo
 * "Annulla la modifica" o "Annulla l'eliminazione", un download subito (senza attendere che i dati invecchino).
 */
class TransactionsViewModel(
    private val db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val clock: () -> Long,
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
    private val onQueued: () -> Unit = {},
    private val onReverted: () -> Unit = {},
    private val session: StateFlow<SessionStatus> = MutableStateFlow(SessionStatus.None),
    private val retentionDays: () -> Int = { DEFAULT_RETENTION_DAYS },
    private val fetchPicture: suspend (PictureRef) -> Boolean = { false },
) : ViewModel() {

    private val filter = MutableStateFlow(TxFilter.ALL)
    private val azioni = DetailActions(writer, viewModelScope, onQueued, onReverted)

    /** Messaggio breve da mostrare (es. eliminazione non riuscita); null se non c'è. */
    val message: StateFlow<String?> = azioni.message

    /** Il messaggio è stato mostrato. */
    fun messageShown() = azioni.messageShown()
    private val query = MutableStateFlow("")
    private val adesso = MutableStateFlow(clock())

    private val riferimenti = combine(
        db.categoryDao().observeAll(),
        db.accountDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
    ) { cats, accs, tags, groups -> Riferimenti(DetailRefs(cats, accs, tags, groups)) }

    // Riga di coda di ogni transazione con un invio da fare o fermo (creazione, modifica, eliminazione), per localId
    // Percorsi delle immagini salvate e sessione: dicono quali foto si vedono e perché le altre no
    private val immagini = combine(db.cachedImageDao().observePaths(), session) { salvate, sessione ->
        ImageContext(salvate.toSet(), sessione, retentionDays())
    }

    /** Foto già chieste al server in questa apertura: una volta sola ciascuna. */
    private val richieste = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    private val code = db.outboxDao().observeTransactionRows().map { righe -> righe.associateBy { it.entityId } }

    private fun rigaDi(t: TransactionEntity, rif: Riferimenti, out: OutboxEntity?): TxRow = rowWithQueue(t, rif, out)

    private val righe = combine(db.transactionDao().observeVisible(RECENTI), riferimenti, code) { txs, rif, coda ->
        txs.map { t -> rigaDi(t, rif, coda[t.localId]) }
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

    /**
     * Il dettaglio di una transazione; null se non c'è (o non c'è più tra quelle visibili). Chi lo mostra
     * lo tiene con remember(localId): ogni chiamata apre un nuovo flusso.
     */
    fun detail(localId: String): StateFlow<TxDetail?> =
        combine(db.transactionDao().observeVisible(RECENTI), riferimenti, code, adesso, immagini) { txs, rif, coda, ora, img ->
            txs.firstOrNull { it.localId == localId }
                ?.let { t ->
                    // Le altre transazioni dello scontrino, dalla stessa lista: niente letture in più
                    val scontrino = t.groupId?.let { g -> txs.filter { it.groupId == g }.sortedWith(ORDINE_SCONTRINO) }.orEmpty()
                    buildTxDetail(
                        t, rif, rigaDi(t, rif, coda[t.localId]), ora / 1000, zone, img,
                        receipt = scontrino.map { rigaDi(it, rif, coda[it.localId]) },
                    )
                        .also { scaricaFuoriFinestra(t, it, img.session) }
                }
        }.catch {
            // Database chiuso dal blocco mentre la schermata se ne va
            emit(null)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Aprendo un dettaglio con una sessione valida, le foto fuori dalla finestra di conservazione si scaricano
     * una per una (il giro delle immagini non le cerca). Una sola richiesta per foto.
     */
    private fun scaricaFuoriFinestra(t: TransactionEntity, d: TxDetail, sessione: SessionStatus) {
        val remoteId = t.remoteId
        if (sessione !is SessionStatus.Valid || remoteId == null) return
        d.pictures.filter { it.missing == PictureMissing.OUT_OF_WINDOW && it.path.isNotEmpty() && richieste.add(it.path) }
            .forEach { foto ->
                viewModelScope.launch { fetchPicture(PictureRef(foto.path, remoteId, t.time)) }
            }
    }

    /** Vedi [DetailActions.delete]. */
    fun delete(localId: String) = azioni.delete(localId)

    /** Vedi [DetailActions.revert]. */
    fun revert(localId: String) = azioni.revert(localId)

    /** Vedi [DetailActions.retry]. */
    fun retry(localId: String) = azioni.retry(localId)

    /** Vedi [DetailActions.sendAnyway]. */
    fun sendAnyway(localId: String) = azioni.sendAnyway(localId)

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(
            db: FinanzeDatabase,
            writer: LocalWriter,
            clock: () -> Long = { System.currentTimeMillis() },
            zone: ZoneId = ZoneId.of("Europe/Rome"),
            onQueued: () -> Unit = {},
            onReverted: () -> Unit = {},
            session: StateFlow<SessionStatus> = MutableStateFlow(SessionStatus.None),
            retentionDays: () -> Int = { DEFAULT_RETENTION_DAYS },
            fetchPicture: suspend (PictureRef) -> Boolean = { false },
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { TransactionsViewModel(db, writer, clock, zone, onQueued, onReverted, session, retentionDays, fetchPicture) }
        }

        private const val DEFAULT_RETENTION_DAYS = 60
    }
}

/** La riga dell'elenco con lo stato d'invio preso dalla riga di coda [out]. */
internal fun rowWithQueue(t: TransactionEntity, rif: Riferimenti, out: OutboxEntity?): TxRow {
    // Il motivo si mostra solo per le righe ferme (errore o da controllare)
    val fermo = out?.status == OutboxStatus.FAILED || out?.status == OutboxStatus.NEEDS_REVIEW
    return buildTxRow(
        t, rif.nomiCategoria, rif.conti, rif.nomiTag, rif.luoghi,
        error = out?.lastError?.takeIf { fermo },
        sending = out?.status == OutboxStatus.PROCESSING,
        // Solo una creazione può essere già sul server senza saperlo: modifiche ed eliminazioni rileggono prima
        maybeOnServer = out?.op == OutboxOp.CREATE_TRANSACTION && out.ambiguousSince != null,
        nodi = rif.nodi,
    )
}

private const val NIENTE_DA_ANNULLARE = "Non c'è niente da annullare adesso: riprova tra poco"

/**
 * Le azioni del dettaglio di un movimento, uguali in Movimenti e nella pagina della persona. [onQueued] chiede un
 * invio; [onReverted] un download subito. Un'azione non riuscita lo dice in [message].
 */
internal class DetailActions(
    private val writer: LocalWriter,
    private val scope: CoroutineScope,
    private val onQueued: () -> Unit,
    private val onReverted: () -> Unit,
) {
    private val messaggio = MutableStateFlow<String?>(null)

    /** Messaggio breve da mostrare (es. eliminazione non riuscita); null se non c'è. */
    val message: StateFlow<String?> = messaggio.asStateFlow()

    fun messageShown() {
        messaggio.value = null
    }

    /**
     * Elimina la transazione: una mai arrivata sul server sparisce, una sincronizzata resta nascosta
     * in coda finché il server non conferma. Poi chiede l'invio; se non si può, lo dice in [message].
     */
    fun delete(localId: String) {
        scope.launch {
            val esito = writer.delete(localId)
            if (esito == EditResult.OK) onQueued() else messaggio.value = editResultMessage(esito)
        }
    }

    /**
     * "Annulla la modifica" / "Annulla l'eliminazione": toglie la modifica locale e chiede subito un download,
     * che riporta la versione del server. Se non si può (es. in invio adesso), lo dice in [message].
     */
    fun revert(localId: String) {
        scope.launch {
            if (writer.revertChange(localId)) onReverted() else messaggio.value = NIENTE_DA_ANNULLARE
        }
    }

    /** Rimette in coda una spesa in errore e chiede subito un invio. */
    fun retry(localId: String) {
        scope.launch { if (writer.retry(localId)) onQueued() }
    }

    /** "Invia comunque" per una spesa da controllare: riparte senza cercarla sul server. */
    fun sendAnyway(localId: String) {
        scope.launch { if (writer.sendAnyway(localId)) onQueued() }
    }
}
