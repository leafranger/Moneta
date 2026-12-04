package it.finanze.app.ui.conflict

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.serverVersion
import it.finanze.app.data.remote.picturesList
import it.finanze.app.data.remote.toEntity
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.ui.transactions.DetailRefs
import it.finanze.app.ui.transactions.Riferimenti
import it.finanze.app.ui.transactions.TxDetail
import it.finanze.app.ui.transactions.buildTxDetail
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.ZoneId

/**
 * Le due versioni di una transazione in conflitto. [server] è null se il server l'ha cancellata
 * ([serverDeleted]). [differing] sono i campi diversi fra telefono e server: "amount", "item" (Cosa),
 * "category", "place", "account", "when", "tags", "note", "type", "pictures" (le foto, per id),
 * "hideAmount" e "position".
 */
data class ConflictUi(
    val local: TxDetail,
    val server: TxDetail?,
    val differing: Set<String>,
    val serverDeleted: Boolean,
)

/** I campi che differiscono fra la versione del telefono [a] e quella del server [b]; [luoghi] sono gli id dei tag negozio. */
internal fun differingFields(a: TransactionEntity, b: TransactionEntity, luoghi: Set<String>): Set<String> = buildSet {
    if (a.sourceAmount != b.sourceAmount || a.destinationAmount != b.destinationAmount) add("amount")
    if (Items.itemOf(a.comment) != Items.itemOf(b.comment)) add("item")
    if (a.categoryId != b.categoryId) add("category")
    if (Places.placeOf(a, luoghi) != Places.placeOf(b, luoghi)) add("place")
    if (a.sourceAccountId != b.sourceAccountId || a.destinationAccountId != b.destinationAccountId) add("account")
    if (a.time != b.time || a.utcOffset != b.utcOffset) add("when")
    if (tagsSenzaNegozio(a, luoghi) != tagsSenzaNegozio(b, luoghi)) add("tags")
    if (Items.noteOf(a.comment) != Items.noteOf(b.comment)) add("note")
    if (a.type != b.type) add("type")
    if (a.picturesList().map { it.pictureId }.toSet() != b.picturesList().map { it.pictureId }.toSet()) add("pictures")
    if (a.hideAmount != b.hideAmount) add("hideAmount")
    if (a.geoLatitude != b.geoLatitude || a.geoLongitude != b.geoLongitude) add("position")
}

private fun tagsSenzaNegozio(t: TransactionEntity, luoghi: Set<String>): Set<String> =
    t.tagIds.split(',').filter { it.isNotEmpty() && it !in luoghi }.toSet()

/**
 * Risoluzione di un conflitto: mostra la versione del telefono e quella del server di [localId];
 * [keepLocal] e [keepServer] scelgono e, a scelta fatta, chiamano [onQueued] (serve un nuovo invio).
 * [ui] torna null quando la transazione non è (più) in conflitto: la pagina si chiude. Le date sono relative
 * a [clock] (secondi epoch) nel fuso [zone].
 */
class ConflictViewModel(
    db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val localId: String,
    private val onQueued: () -> Unit = {},
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
) : ViewModel() {

    private val riferimenti = combine(
        db.categoryDao().observeAll(),
        db.accountDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
    ) { cats, accs, tags, groups -> DetailRefs(cats, accs, tags, groups) }

    val ui: StateFlow<ConflictUi?> = combine(db.transactionDao().observeByLocalId(localId), riferimenti) { t, refs ->
        if (t == null || t.syncStatus != SyncStatus.CONFLICT) return@combine null
        val server = t.serverVersion()?.toEntity(localId, 0)
        val ora = clock()
        ConflictUi(
            local = buildTxDetail(t, refs, ora, zone),
            server = server?.let { buildTxDetail(it, refs, ora, zone) },
            differing = server?.let { differingFields(t, it, Riferimenti(refs).luoghi) }.orEmpty(),
            serverDeleted = t.serverDeleted,
        )
    }.catch {
        // Database chiuso dal blocco mentre la schermata se ne va
        emit(null)
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** "Tieni questa" sul telefono; con il server che l'ha cancellata è "Ripristina dal telefono". */
    fun keepLocal() {
        viewModelScope.launch { if (writer.keepLocal(localId)) onQueued() }
    }

    /** "Tieni questa" sul server; con il server che l'ha cancellata è "Cancella anche qui". */
    fun keepServer() {
        viewModelScope.launch { if (writer.keepServer(localId)) onQueued() }
    }

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(db: FinanzeDatabase, writer: LocalWriter, localId: String, onQueued: () -> Unit = {}): ViewModelProvider.Factory =
            viewModelFactory { initializer { ConflictViewModel(db, writer, localId, onQueued) } }
    }
}
