package it.finanze.app.ui.people

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.PersonMove
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.local.currentAccountId
import it.finanze.app.data.local.observeAccountId
import it.finanze.app.domain.categoryTypeFor
import it.finanze.app.data.local.observeAccountsWithPending
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.domain.shownBalance
import it.finanze.app.domain.txEffect
import it.finanze.app.images.pendingIconPathOf
import it.finanze.app.session.SessionStatus
import it.finanze.app.ui.amount.Option
import it.finanze.app.ui.amount.defaultAccountId
import it.finanze.app.ui.amount.userAccounts
import it.finanze.app.ui.formatCents
import it.finanze.app.ui.transactions.DetailActions
import it.finanze.app.ui.transactions.DetailRefs
import it.finanze.app.ui.transactions.ImageContext
import it.finanze.app.ui.transactions.ORDINE_SCONTRINO
import it.finanze.app.ui.transactions.Riferimenti
import it.finanze.app.ui.transactions.TxDetail
import it.finanze.app.ui.transactions.buildTxDetail
import it.finanze.app.ui.transactions.rowWithQueue
import it.finanze.ezb.dto.TxType
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Una riga dello storico della persona: [title] è "Debito", "Credito" (preceduti dall'articolo della nota se c'è, es.
 * "Gelato · Debito"), "Saldo iniziale", oppure l'articolo o la categoria; [accountName] il conto dell'utente di un
 * Debito o un Credito (null per gli altri movimenti); [shownEffect] l'effetto sul saldo mostrato, con il segno della
 * convenzione (negativo = ti deve di più). [showsDate] è falso per il saldo iniziale: la sua data è convenzionale
 * (2000-01-01, vedi PushSync.INITIAL_BALANCE_TIME).
 */
data class HistoryRow(
    val localId: String,
    val time: Long,
    val utcOffset: Int,
    val title: String,
    val accountName: String?,
    val shownEffect: Long,
    val syncStatus: String,
    val showsDate: Boolean = true,
)

/**
 * Lo storico della persona [personId] fra [txs]: i movimenti con il suo conto come origine o destinazione, dal più
 * recente. [names] sono i nomi dei conti, [categories] le categorie per id.
 */
fun personHistory(
    personId: String,
    txs: List<TransactionEntity>,
    names: Map<String, String>,
    categories: Map<String, CategoryEntity>,
): List<HistoryRow> = txs
    .filter { it.sourceAccountId == personId || it.destinationAccountId == personId }
    .sortedByDescending { it.time }
    .map { t ->
        val trasferimento = t.type == TxType.TRANSFER.code
        // Debito: i soldi vanno alla persona; Credito: arrivano da lei
        val debito = t.destinationAccountId == personId
        val effetto = txEffect(t.type, t.sourceAccountId, t.destinationAccountId, t.sourceAmount, t.destinationAmount)[personId] ?: 0L
        val articolo = Items.itemOf(t.comment)
        val saldoIniziale = t.type == TxType.MODIFY_BALANCE.code
        HistoryRow(
            localId = t.localId,
            time = t.time,
            utcOffset = t.utcOffset,
            title = when {
                // La nota non nasconde se è un Debito o un Credito (spec §5.2: "Gelato · Debito · Cash")
                trasferimento -> listOfNotNull(articolo, if (debito) "Debito" else "Credito").joinToString(" · ")
                saldoIniziale -> "Saldo iniziale"
                else -> articolo ?: categories[t.categoryId]?.name ?: "—"
            },
            accountName = if (trasferimento) names[if (debito) t.sourceAccountId else t.destinationAccountId] else null,
            shownEffect = shownBalance(effetto),
            syncStatus = t.syncStatus,
            showsDate = !saldoIniziale,
        )
    }

/**
 * La pagina della persona. [person] ha il saldo con i movimenti in coda (null se non c'è, o non c'è più);
 * [iconWaitsForSession]: l'icona personalizzata scelta aspetta in coda e senza sessione non parte.
 */
data class PersonUi(
    val loaded: Boolean = false,
    val person: AccountEntity? = null,
    val history: List<HistoryRow> = emptyList(),
    val iconWaitsForSession: Boolean = false,
) {
    /** Saldo mostrato (negativo = ti deve). */
    val shownCents: Long get() = person?.let { shownBalance(it.balanceCents) } ?: 0L
}

/**
 * Il foglio Debito o Credito: importo, conto dell'utente fra [accounts] (niente persone, niente conti nascosti o con
 * sotto-conti), quando ([time] null = adesso) e nota facoltativa.
 */
data class MoveUi(
    val move: PersonMove,
    val accounts: List<Option>,
    val input: AmountInput = AmountInput(),
    val accountId: String? = null,
    val time: Long? = null,
    val note: String = "",
    val saving: Boolean = false,
    val error: String? = null,
) {
    /** Salva solo con un importo maggiore di 0 e un conto dell'utente. */
    val canSave: Boolean get() = !input.isZero && accounts.any { it.id == accountId } && !saving
}

/** Un Debito o un Credito appena salvato, per la conferma con "Annulla". */
data class SavedMove(val localId: String, val message: String)

/**
 * Pagina della persona [personId]: saldo e storico dal database locale, il foglio Debito/Credito e le azioni del
 * dettaglio di un movimento come in Movimenti ([onQueued] chiede un invio, [onReverted] un download subito).
 * [clock] in secondi epoch; le date sono nel fuso [zone].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PersonViewModel(
    private val db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val personId: String,
    private val session: StateFlow<SessionStatus> = MutableStateFlow(SessionStatus.None),
    private val clock: () -> Long = { System.currentTimeMillis() / 1000 },
    val zone: ZoneId = ZoneId.of("Europe/Rome"),
    onQueued: () -> Unit = {},
    onReverted: () -> Unit = {},
    private val retentionDays: () -> Int = { DEFAULT_RETENTION_DAYS },
) : ViewModel() {

    private val azioni = DetailActions(writer, viewModelScope, onQueued, onReverted)

    /** Messaggio breve di un'azione del dettaglio non riuscita; null se non c'è. */
    val message: StateFlow<String?> = azioni.message

    fun messageShown() = azioni.messageShown()

    private val riferimenti = combine(
        db.categoryDao().observeAll(),
        db.accountDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
    ) { cats, accs, tags, groups -> Riferimenti(DetailRefs(cats, accs, tags, groups)) }

    /**
     * L'id della persona con i suoi movimenti: una persona creata sul telefono, quando l'invio la porta sul server,
     * prende l'id del server e la pagina la segue.
     */
    private val movimenti = observeAccountId(db, personId).flatMapLatest { id ->
        db.transactionDao().observeVisibleWithAccount(id).map { id to it }
    }

    val ui: StateFlow<PersonUi> = combine(observeAccountsWithPending(db), movimenti, riferimenti, session) { conti, (id, txs), rif, sessione ->
        val persona = conti.firstOrNull { it.id == id }
        val iconaInAttesa = persona != null && persona.iconType == 1 && pendingIconPathOf(persona.icon) != null
        PersonUi(
            loaded = true,
            person = persona,
            history = personHistory(id, txs, rif.conti, rif.categorie),
            iconWaitsForSession = iconaInAttesa && sessione !is SessionStatus.Valid,
        )
    }.catch {
        // Database chiuso dal blocco mentre la pagina se ne va
        emit(PersonUi(loaded = true))
    }.stateIn(viewModelScope, SharingStarted.Eagerly, PersonUi())

    private val code = db.outboxDao().observeTransactionRows().map { righe -> righe.associateBy { it.entityId } }

    private val immagini = combine(db.cachedImageDao().observePaths(), session) { salvate, sessione ->
        ImageContext(salvate.toSet(), sessione, retentionDays())
    }

    /**
     * Il dettaglio del movimento [localId] dello storico, come in Movimenti; null se non c'è (o non c'è più). Chi lo
     * mostra lo tiene con remember(localId): ogni chiamata apre un nuovo flusso.
     */
    fun detail(localId: String): StateFlow<TxDetail?> =
        combine(movimenti, riferimenti, code, immagini) { (_, txs), rif, coda, img ->
            txs.firstOrNull { it.localId == localId }?.let { t ->
                // Le altre transazioni dello scontrino non toccano per forza la persona: si leggono dal gruppo
                val scontrino = t.groupId?.let { db.transactionDao().inGroup(it).sortedWith(ORDINE_SCONTRINO) }.orEmpty()
                buildTxDetail(
                    t, rif, rowWithQueue(t, rif, coda[t.localId]), clock(), zone, img,
                    receipt = scontrino.map { rowWithQueue(it, rif, coda[it.localId]) },
                )
            }
        }.catch {
            emit(null)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun delete(localId: String) = azioni.delete(localId)
    fun revert(localId: String) = azioni.revert(localId)
    fun retry(localId: String) = azioni.retry(localId)
    fun sendAnyway(localId: String) = azioni.sendAnyway(localId)

    private val mossa = MutableStateFlow<MoveUi?>(null)

    /** Il foglio Debito/Credito aperto; null se è chiuso. */
    val move: StateFlow<MoveUi?> = mossa.asStateFlow()

    private val salvata = MutableStateFlow<SavedMove?>(null)

    /** L'ultimo Debito o Credito salvato, finché la pagina non lo conferma con [savedShown]. */
    val saved: StateFlow<SavedMove?> = salvata.asStateFlow()

    fun savedShown() {
        salvata.value = null
    }

    /** Apre il foglio [m] con il conto predefinito, come in "+ Importo", e l'ora di adesso. */
    fun openMove(m: PersonMove) {
        viewModelScope.launch {
            val adesso = clock()
            val dati = try {
                val conti = userAccounts(db.accountDao().all()).map { Option(it.id, it.name) }
                val storico = db.transactionDao().since(adesso - Places.GIORNI_FINESTRA * 86_400L).filter { it.time <= adesso }
                conti to defaultAccountId(db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT), conti.map { it.id }.toSet(), storico)
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco
                return@launch
            }
            mossa.value = MoveUi(m, dati.first, accountId = dati.second)
        }
    }

    fun closeMove() {
        mossa.value = null
    }

    fun moveKey(c: Char) = mossa.update { it?.copy(input = it.input.press(c), error = null) }
    fun moveBackspace() = mossa.update { it?.copy(input = it.input.backspace(), error = null) }
    fun setMoveAccount(id: String) = mossa.update { it?.copy(accountId = id) }
    fun setMoveTime(epochSeconds: Long) = mossa.update { it?.copy(time = epochSeconds) }
    fun setMoveNote(note: String) = mossa.update { it?.copy(note = note.take(Items.MAX_DESCRIZIONE)) }

    /** Salva il Debito o il Credito; riuscito, il foglio si chiude e [saved] porta la conferma. */
    fun saveMove() {
        val m = mossa.value ?: return
        val conto = m.accountId
        if (!m.canSave || conto == null) return
        mossa.value = m.copy(saving = true)
        viewModelScope.launch {
            val quando = m.time ?: clock()
            val offset = zone.rules.getOffset(Instant.ofEpochSecond(quando)).totalSeconds / 60
            // L'id locale va bene anche se nel frattempo l'invio ha creato la persona: il LocalWriter lo segue
            val localId = writer.savePersonMove(personId, m.move, conto, m.input.cents, quando, offset, m.note)
            if (localId == null) {
                mossa.value = m.copy(error = perchéNonSalvato())
                return@launch
            }
            mossa.value = null
            salvata.value = SavedMove(localId, "${moveName(m.move)} · ${formatCents(m.input.cents)}")
        }
    }

    /** Il motivo di un Debito o Credito non salvato: la persona sparita, nessuna categoria di trasferimento, o altro. */
    private suspend fun perchéNonSalvato(): String = try {
        when {
            db.accountDao().byId(currentAccountId(db, personId)) == null -> PERSONA_SPARITA
            db.categoryDao().firstSubcategory(categoryTypeFor(TxType.TRANSFER.code)) == null -> SENZA_CATEGORIA
            else -> NON_SALVATO
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: IllegalStateException) {
        // Database chiuso dal blocco
        NON_SALVATO
    }

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(
            db: FinanzeDatabase,
            writer: LocalWriter,
            personId: String,
            session: StateFlow<SessionStatus>,
            onQueued: () -> Unit = {},
            onReverted: () -> Unit = {},
            retentionDays: () -> Int = { DEFAULT_RETENTION_DAYS },
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                PersonViewModel(db, writer, personId, session, onQueued = onQueued, onReverted = onReverted, retentionDays = retentionDays)
            }
        }

        private const val DEFAULT_RETENTION_DAYS = 60
        private const val NON_SALVATO = "Non si è potuto salvare: riprova"
        private const val SENZA_CATEGORIA = "Non si è potuto salvare: serve una categoria di trasferimento"
        private const val PERSONA_SPARITA = "Questa persona non c'è più: riaprila dall'elenco dei debiti"
    }
}

/** "Debito" o "Credito", come i pulsanti. */
fun moveName(m: PersonMove): String = when (m) {
    PersonMove.DEBITO -> "Debito"
    PersonMove.CREDITO -> "Credito"
}
