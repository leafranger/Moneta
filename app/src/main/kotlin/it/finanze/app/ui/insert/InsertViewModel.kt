package it.finanze.app.ui.insert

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
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.domain.QuickEntries
import it.finanze.app.domain.QuickEntry
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.formatCents
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Stato della schermata Inserisci. Importi in centesimi: [todayCents] sono le uscite di oggi,
 * [monthCents] quelle dal primo del mese a oggi, [prevMonthSameSpanCents] lo stesso tratto del mese prima.
 * [hasData] è falso finché nel database non ci sono almeno un conto e una categoria.
 * [loaded] è falso finché il database non ha risposto: fino ad allora la schermata non annuncia nulla.
 */
data class InsertUi(
    val kind: TxKind,
    val entries: List<QuickEntry>,
    val todayCents: Long,
    val monthCents: Long,
    val prevMonthSameSpanCents: Long,
    val pending: Int,
    val hasData: Boolean,
    val loaded: Boolean = true,
)

/** Come si avvia una bozza da Inserisci: scrivendo, fotografando lo scontrino o dettando. */
enum class InsertInput { PHRASE, PHOTO, VOICE }

sealed interface InsertEvent {
    /** Abituale salvata con un tocco; [entryKey] è la tessera da far lampeggiare. */
    data class Saved(val localId: String, val message: String, val entryKey: String? = null) : InsertEvent

    /** Aprire "+ Importo", eventualmente precompilato dall'abituale. */
    data class OpenAmount(val prefill: QuickEntry?) : InsertEvent
}

/** Testo della riga di stato: "offline", "N in coda" o entrambi; null se non c'è nulla da dire. */
fun statusText(offline: Boolean, pending: Int): String? = when {
    offline && pending > 0 -> "offline · $pending in coda"
    offline -> "offline"
    pending > 0 -> "$pending in coda"
    else -> null
}

/** Variazione del mese sul precedente, arrotondata: "−6%", "+25%", "0%"; null se il mese prima è vuoto. */
fun monthChangeText(month: Long, previous: Long): String? {
    if (previous <= 0) return null
    val p = ((month - previous) * 100.0 / previous).roundToInt()
    return when {
        p < 0 -> "−${-p}%"
        p > 0 -> "+$p%"
        else -> "0%"
    }
}

/** Intervalli (secondi epoch, estremi inclusi) dei totali; dipendono solo dal giorno corrente. */
private data class Intervalli(
    val oggiDa: Long,
    val oggiA: Long,
    val meseDa: Long,
    val mesePrimaDa: Long,
    val mesePrimaA: Long,
    val storicoDa: Long,
)

private fun intervalli(adessoSec: Long, zone: ZoneId): Intervalli {
    val oggi = Instant.ofEpochSecond(adessoSec).atZone(zone).toLocalDate()
    fun inizio(d: LocalDate) = d.atStartOfDay(zone).toEpochSecond()
    // minusMonths accorcia il giorno se serve (31 marzo → 28/29 febbraio)
    val mesePrima = oggi.minusMonths(1)
    return Intervalli(
        oggiDa = inizio(oggi),
        oggiA = inizio(oggi.plusDays(1)) - 1,
        meseDa = inizio(oggi.withDayOfMonth(1)),
        mesePrimaDa = inizio(mesePrima.withDayOfMonth(1)),
        mesePrimaA = inizio(mesePrima.plusDays(1)) - 1,
        storicoDa = inizio(oggi) - Places.GIORNI_FINESTRA * 86_400L,
    )
}

private data class Riferimenti(
    val accounts: List<AccountEntity>,
    val categories: List<CategoryEntity>,
    val tags: List<TagEntity>,
    val groups: List<TagGroupEntity>,
    val templates: List<TemplateEntity>,
)

private data class Totali(val oggi: Long, val mese: Long, val mesePrima: Long)

private fun csv(s: String?) = s.orEmpty().split(',').filter { it.isNotEmpty() }

/**
 * Schermata iniziale: abituali del tipo scelto, totali di oggi e del mese, transazioni in coda.
 * [clock] in millisecondi epoch (serve ai doppi tocchi entro 800 ms); i giorni sono quelli di [zone].
 */
@OptIn(ExperimentalCoroutinesApi::class)
class InsertViewModel(
    db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val prefs: UserPrefs,
    private val clock: () -> Long,
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
) : ViewModel() {

    private val kind = MutableStateFlow(TxKind.EXPENSE)
    private val _input = MutableStateFlow<InsertInput?>(null)
    private val _photo = MutableStateFlow<ByteArray?>(null)

    /** Ingresso aperto ora (fotocamera o foglio della frase), se c'è. Sopravvive alla rotazione. */
    val input: StateFlow<InsertInput?> = _input

    /** Scatto già compresso, in attesa della frase facoltativa. */
    val photo: StateFlow<ByteArray?> = _photo
    private val adesso = MutableStateFlow(clock())
    private val ultimoSalvataggio = mutableMapOf<String, Long>()
    private val _events = Channel<InsertEvent>(Channel.BUFFERED)

    /** Eventi da gestire una volta sola (conferma con Annulla, apertura di "+ Importo"). */
    val events: Flow<InsertEvent> = _events.receiveAsFlow()

    /** Secondi in cui si può annullare un salvataggio. */
    val undoSeconds: Int get() = prefs.undoSeconds

    /** La dettatura online è già stata accettata: il foglio della frase non la chiede più. */
    val dictationOnlineAccepted: Boolean get() = prefs.dictationOnlineAccepted

    /** Il riconoscimento sul telefono non va: la dettatura parte da quello di serie. */
    val onDeviceDictationFails: Boolean get() = prefs.onDeviceDictationFails

    fun rememberDictationOnline() {
        prefs.dictationOnlineAccepted = true
    }

    fun rememberOnDeviceDictationFails() {
        prefs.onDeviceDictationFails = true
    }

    private val tx = db.transactionDao()
    private val giorno = adesso.map { intervalli(it / 1000, zone) }.distinctUntilChanged()

    private val riferimenti = combine(
        db.accountDao().observeAll(),
        db.categoryDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
        db.templateDao().observeAll(),
        ::Riferimenti,
    )

    private val scelte = combine(
        db.metadataDao().observe(MetaKeys.PINNED_QUICK),
        db.metadataDao().observe(MetaKeys.NO_DIRECT_SAVE),
    ) { fissate, senzaTocco -> csv(fissate) to csv(senzaTocco).toSet() }

    private val storico = giorno.flatMapLatest { tx.observeBetween(it.storicoDa, Long.MAX_VALUE) }

    private val totali = giorno.flatMapLatest { g ->
        combine(
            tx.observeExpenseSum(g.oggiDa, g.oggiA),
            tx.observeExpenseSum(g.meseDa, g.oggiA),
            tx.observeExpenseSum(g.mesePrimaDa, g.mesePrimaA),
            ::Totali,
        )
    }

    private val abituali = combine(kind, adesso, riferimenti, scelte, storico) { k, ora, rif, (fissate, senzaTocco), stor ->
        val adessoSec = ora / 1000
        val gruppo = Places.groupId(rif.groups)
        val voci = QuickEntries.build(
            templates = rif.templates,
            history = stor,
            categories = rif.categories,
            tags = rif.tags,
            placeIds = rif.tags.filter { it.groupId == gruppo }.map { it.id }.toSet(),
            type = k.code,
            hour = Instant.ofEpochSecond(adessoSec).atZone(zone).hour,
            zone = zone,
            pinned = fissate,
            noDirectSave = senzaTocco,
            now = adessoSec,
        )
        Triple(k, voci, rif.accounts.isNotEmpty() && rif.categories.isNotEmpty())
    }

    val ui: StateFlow<InsertUi> = combine(abituali, totali, tx.observePendingCount()) { (k, voci, dati), t, inCoda ->
        InsertUi(k, voci, t.oggi, t.mese, t.mesePrima, inCoda, dati)
    }.catch {
        // Database chiuso dal blocco: resta l'ultimo stato, la schermata se ne sta andando
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        // Prima dei dati veri non si annuncia né "database vuoto" né "nessuna abituale"
        InsertUi(TxKind.EXPENSE, emptyList(), 0, 0, 0, 0, hasData = true, loaded = false),
    )

    fun open(ingresso: InsertInput) {
        _photo.value = null
        _input.value = ingresso
    }

    /** Lo scatto è fatto: si passa alla frase facoltativa ("Chi ha preso cosa?"). */
    fun photoTaken(jpeg: ByteArray) {
        _photo.value = jpeg
        _input.value = InsertInput.PHRASE
    }

    fun closeInput() {
        _input.value = null
        _photo.value = null
    }

    fun selectKind(k: TxKind) {
        kind.value = k
    }

    /** Rilegge l'orologio: "Oggi" e il mese cambiano a mezzanotte. La schermata lo chiama a intervalli. */
    fun refresh() {
        adesso.value = clock()
    }

    /** Nome del mese corrente in italiano ("novembre"). */
    fun monthName(): String =
        Instant.ofEpochMilli(clock()).atZone(zone).month.getDisplayName(TextStyle.FULL_STANDALONE, Locale.ITALIAN)

    /**
     * Tocco su un'abituale: con importo fisso e salvataggio diretto la salva subito (ora corrente),
     * altrimenti chiede il tastierino. Un secondo tocco sulla stessa tessera entro 800 ms è ignorato.
     */
    fun tap(entry: QuickEntry) {
        val importo = entry.amountCents
        if (!entry.directSave || importo == null) {
            _events.trySend(InsertEvent.OpenAmount(entry))
            return
        }
        val ora = clock()
        val precedente = ultimoSalvataggio[entry.key]
        if (precedente != null && ora - precedente < DOPPIO_TOCCO_MS) return
        ultimoSalvataggio[entry.key] = ora
        adesso.value = ora
        viewModelScope.launch {
            val sec = ora / 1000
            val localId = writer.save(
                NewTransaction(
                    type = entry.type,
                    categoryId = entry.categoryId,
                    sourceAccountId = entry.sourceAccountId,
                    destinationAccountId = entry.destinationAccountId,
                    amountCents = importo,
                    tagIds = entry.tagIds,
                    comment = Items.compose(entry.item, null),
                    time = sec,
                    utcOffsetMinutes = zone.rules.getOffset(Instant.ofEpochSecond(sec)).totalSeconds / 60,
                ),
            ) ?: return@launch
            _events.send(InsertEvent.Saved(localId, "${entry.label} · ${formatCents(importo)}", entry.key))
        }
    }

    fun undo(localId: String) {
        viewModelScope.launch { writer.undo(localId) }
    }

    companion object {
        private const val DOPPIO_TOCCO_MS = 800L

        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(
            db: FinanzeDatabase,
            writer: LocalWriter,
            prefs: UserPrefs,
            clock: () -> Long = { System.currentTimeMillis() },
            zone: ZoneId = ZoneId.of("Europe/Rome"),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { InsertViewModel(db, writer, prefs, clock, zone) }
        }
    }
}
