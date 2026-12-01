package it.finanze.app.ui.amount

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
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.Places
import it.finanze.app.domain.QuickEntry
import it.finanze.app.domain.iconFor
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.formatCents
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Chip della riga sotto l'importo: un negozio (Uscita), una categoria di entrata (Entrata)
 * o una coppia di conti "Da → A" (Trasferimento).
 */
data class PlaceChip(val id: String, val name: String, val icon: IconKey)

/**
 * Stato di "+ Importo". [selectedPlaceId] è il chip scelto fra [places]; [time] in secondi epoch,
 * null = adesso. [missingData] è vero se nel database mancano i conti o le categorie.
 */
data class AmountUi(
    val kind: TxKind,
    val input: AmountInput,
    val places: List<PlaceChip>,
    val selectedPlaceId: String?,
    val categoryId: String?,
    val categoryName: String?,
    val accountId: String?,
    val accountName: String?,
    val destinationAccountId: String?,
    val time: Long?,
    val comment: String,
    val canSave: Boolean,
    val missingData: Boolean,
)

/** Voce selezionabile nei Dettagli (conto o categoria). */
data class Option(val id: String, val name: String)

/** Categoria padre con le sue figlie: si scelgono solo le figlie. */
data class CategoryGroup(val name: String, val children: List<Option>)

/** Elenchi per i Dettagli (del tipo scelto) e per la ricerca "Altro…" fra i negozi. */
data class AmountChoices(
    val accounts: List<Option> = emptyList(),
    val categories: List<CategoryGroup> = emptyList(),
    val places: List<PlaceChip> = emptyList(),
)

/** Testo della conferma dopo il salvataggio, come in Inserisci: "Caffè · 2,50 €". */
fun saveMessage(ui: AmountUi): String = "${ui.categoryName.orEmpty()} · ${formatCents(ui.input.cents)}"

/** Cosa manca per salvare un importo già digitato; null se non manca nulla (o manca solo l'importo). */
fun missingHint(ui: AmountUi): String? = when {
    ui.missingData || ui.input.isZero -> null
    ui.accountId == null -> "Scegli il conto nei Dettagli"
    ui.categoryId == null -> "Scegli la categoria nei Dettagli"
    ui.kind == TxKind.TRANSFER && (ui.destinationAccountId == null || ui.destinationAccountId == ui.accountId) ->
        "Scegli il conto di arrivo nei Dettagli"
    else -> null
}

private const val MAX_COMMENTO = 255
private const val MAX_CHIP = 4
private const val SEPARATORE_COPPIA = '>'
private val ORA_MINUTI = DateTimeFormatter.ofPattern("H:mm")

private fun idCoppia(da: String, a: String) = "$da$SEPARATORE_COPPIA$a"

/**
 * Scelte dell'utente. [luogo] vale solo per le uscite; [altriTag] sono i tag non-luogo di un'abituale.
 * [categoriaScelta] è vero se la categoria l'ha scelta l'utente (Dettagli) o viene da un'abituale:
 * allora resta quando cambia il negozio; altrimenti segue il negozio (o la coppia di conti).
 */
private data class Scelte(
    val kind: TxKind,
    val input: AmountInput = AmountInput(),
    val luogo: String? = null,
    val categoryId: String? = null,
    val accountId: String? = null,
    val destinationId: String? = null,
    val time: Long? = null,
    val comment: String = "",
    val altriTag: List<String> = emptyList(),
    val categoriaScelta: Boolean = false,
)

/** Dati letti una volta all'apertura. [storico] sono gli ultimi 90 giorni, dal più recente. */
private class Dati(
    conti: List<AccountEntity>,
    private val categorie: List<CategoryEntity>,
    luoghi: List<TagEntity>,
    private val storico: List<TransactionEntity>,
    private val predefinito: String?,
    private val ora: Int,
    private val zone: ZoneId,
    private val adesso: Long,
) {
    val vuoto = conti.isEmpty() || categorie.isEmpty()

    // I conti padre (con sotto-conti) non ricevono transazioni
    private val padri = conti.map { it.parentId }.toSet()
    val contiUsabili = conti.filter { !it.hidden && it.id !in padri }.map { Option(it.id, it.name) }
    private val nomeConto = contiUsabili.associate { it.id to it.name }
    private val categoriaPerId = categorie.associateBy { it.id }
    private val nomeLuogo = luoghi.filterNot { it.hidden }.associate { it.id to it.name }
    val idLuoghi: Set<String> = nomeLuogo.keys

    private val suggeriti = mutableMapOf<TxKind, List<PlaceChip>>()

    fun nomeConto(id: String?): String? = id?.let { nomeConto[it] }

    /** La categoria [id] se è una figlia visibile del tipo [kind]. */
    fun categoria(id: String?, kind: TxKind): CategoryEntity? =
        id?.let { categoriaPerId[it] }?.takeIf { it.parentId != "0" && !it.hidden && it.type == kind.code }

    fun gruppi(kind: TxKind): List<CategoryGroup> = categorie
        .filter { categoria(it.id, kind) != null }
        .groupBy { it.parentId }
        .entries
        .sortedBy { categoriaPerId[it.key]?.displayOrder ?: Int.MAX_VALUE }
        .map { (padre, figlie) ->
            CategoryGroup(categoriaPerId[padre]?.name ?: "Altre", figlie.sortedBy { it.displayOrder }.map { Option(it.id, it.name) })
        }

    fun luoghi(): List<PlaceChip> = idLuoghi.mapNotNull(::chipLuogo)

    /** Conto predefinito nelle preferenze, altrimenti il più usato negli ultimi 90 giorni. */
    fun contoPredefinito(): String? =
        predefinito?.takeIf { it in nomeConto } ?: storico
            .filter { it.sourceAccountId in nomeConto }
            .groupingBy { it.sourceAccountId }.eachCount()
            .maxByOrNull { it.value }?.key

    /** Ultima categoria di uscita usata nel negozio [luogo]. */
    fun categoriaDelLuogo(luogo: String): String? = storico
        .firstOrNull { it.type == TxKind.EXPENSE.code && Places.placeOf(it, idLuoghi) == luogo }
        ?.categoryId?.takeIf { categoria(it, TxKind.EXPENSE) != null }

    /** Categoria dell'ultimo trasferimento con la stessa coppia di conti. */
    fun categoriaDellaCoppia(da: String, a: String): String? = storico
        .firstOrNull { it.type == TxKind.TRANSFER.code && it.sourceAccountId == da && it.destinationAccountId == a }
        ?.categoryId?.takeIf { categoria(it, TxKind.TRANSFER) != null }

    fun coppia(id: String?): Pair<String, String>? {
        val parti = id?.split(SEPARATORE_COPPIA) ?: return null
        if (parti.size != 2 || parti.any { it !in nomeConto } || parti[0] == parti[1]) return null
        return parti[0] to parti[1]
    }

    /** Icona del negozio: dalla categoria usata lì, altrimenti dal nome. */
    private fun chipLuogo(id: String): PlaceChip? {
        val nome = nomeLuogo[id] ?: return null
        val icona = categoriaDelLuogo(id)?.let { iconFor(categoriaPerId.getValue(it).name) } ?: iconFor(nome)
        return PlaceChip(id, nome, icona)
    }

    /** Chip con l'id [id] per il tipo [kind], anche se non è fra i suggeriti; null se non esiste. */
    fun chip(kind: TxKind, id: String): PlaceChip? = when (kind) {
        TxKind.EXPENSE -> chipLuogo(id)
        TxKind.INCOME -> categoria(id, kind)?.let { PlaceChip(it.id, it.name, iconFor(it.name)) }
        TxKind.TRANSFER -> coppia(id)?.let { (da, a) -> PlaceChip(id, "${nomeConto[da]} → ${nomeConto[a]}", IconKey.TRANSFER) }
    }

    /** Uscita: negozi per l'ora; Entrata: categorie più usate; Trasferimento: coppie più usate. */
    fun suggeriti(kind: TxKind): List<PlaceChip> = suggeriti.getOrPut(kind) {
        val delTipo = storico.filter { it.type == kind.code }
        val ids = when (kind) {
            TxKind.EXPENSE -> Places.suggest(delTipo, idLuoghi, ora, zone, adesso, MAX_CHIP)
            TxKind.INCOME -> piuUsati(delTipo) { it.categoryId }
            TxKind.TRANSFER -> piuUsati(delTipo.filter { it.destinationAccountId != null }) {
                idCoppia(it.sourceAccountId, it.destinationAccountId!!)
            }
        }
        ids.mapNotNull { chip(kind, it) }.take(MAX_CHIP)
    }

    /** Chiavi per numero di usi e poi per uso più recente ([storico] è già dal più recente). */
    private fun piuUsati(txs: List<TransactionEntity>, chiave: (TransactionEntity) -> String): List<String> =
        txs.groupBy(chiave).entries
            .sortedWith(
                compareByDescending<Map.Entry<String, List<TransactionEntity>>> { it.value.size }
                    .thenByDescending { it.value.first().time },
            )
            .map { it.key }

    /** Valori iniziali per il tipo di [s]: primo chip suggerito con la sua categoria (e i conti, nei trasferimenti). */
    fun predefinite(s: Scelte): Scelte {
        val primo = suggeriti(s.kind).firstOrNull()?.id
        return when (s.kind) {
            TxKind.EXPENSE -> s.copy(luogo = primo, categoryId = primo?.let(::categoriaDelLuogo), destinationId = null)
            TxKind.INCOME -> s.copy(luogo = null, categoryId = primo, destinationId = null)
            TxKind.TRANSFER -> {
                val c = coppia(primo)
                s.copy(
                    luogo = null,
                    accountId = c?.first ?: s.accountId,
                    destinationId = c?.second,
                    categoryId = c?.let { categoriaDellaCoppia(it.first, it.second) },
                )
            }
        }
    }

    /** Scelte iniziali da un'abituale: tipo, negozio, categoria e conti; l'importo resta da digitare. */
    fun daAbituale(q: QuickEntry, kind: TxKind): Scelte = Scelte(
        kind = kind,
        luogo = q.tagIds.firstOrNull { it in idLuoghi }.takeIf { kind == TxKind.EXPENSE },
        categoryId = categoria(q.categoryId, kind)?.id,
        accountId = q.sourceAccountId.takeIf { it in nomeConto } ?: contoPredefinito(),
        destinationId = q.destinationAccountId.takeIf { kind == TxKind.TRANSFER },
        altriTag = q.tagIds.filterNot { it in idLuoghi },
        categoriaScelta = categoria(q.categoryId, kind) != null,
    )
}

/**
 * Schermata "+ Importo": tastierino, chip suggeriti, Adesso · conto · Dettagli.
 * [clock] in **secondi** epoch (qui non servono i millisecondi: niente doppi tocchi a tempo);
 * [zone] è il fuso del telefono: decide l'ora dei suggerimenti e l'utcOffset salvato.
 */
class AmountViewModel(
    db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val clock: () -> Long,
    val zone: ZoneId,
    prefill: QuickEntry?,
    initialKind: TxKind,
) : ViewModel() {

    private val tipoIniziale = prefill?.let { q -> TxKind.entries.firstOrNull { it.code == q.type } } ?: initialKind
    private val apertura = clock()
    private val dati = MutableStateFlow<Dati?>(null)
    private val scelte = MutableStateFlow(Scelte(tipoIniziale))
    private var salvato = false

    /** Ora dei suggerimenti, per l'etichetta "suggeriti per le 9:41". */
    val suggestedAt: String = ORA_MINUTI.format(Instant.ofEpochSecond(apertura).atZone(zone))

    val ui: StateFlow<AmountUi> = combine(dati, scelte, ::risolvi)
        .stateIn(viewModelScope, SharingStarted.Eagerly, risolvi(null, scelte.value))

    val choices: StateFlow<AmountChoices> = combine(dati, scelte) { d, s ->
        if (d == null) AmountChoices() else AmountChoices(d.contiUsabili, d.gruppi(s.kind), d.luoghi())
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AmountChoices())

    init {
        viewModelScope.launch {
            try {
                carica(db, prefill)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Database chiuso dal blocco mentre la pagina si apriva: niente dati, niente salvataggio
            }
        }
    }

    private suspend fun carica(db: FinanzeDatabase, prefill: QuickEntry?) {
        val dalle = apertura - Places.GIORNI_FINESTRA * 86_400L
        val gruppi = db.tagDao().observeGroups().first()
        val gruppoLuogo = Places.groupId(gruppi)
        val d = Dati(
            conti = db.accountDao().observeAll().first(),
            categorie = db.categoryDao().observeAll().first(),
            luoghi = db.tagDao().observeAll().first().filter { it.groupId == gruppoLuogo },
            storico = db.transactionDao().since(dalle).filter { it.time <= apertura },
            predefinito = db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT),
            ora = Instant.ofEpochSecond(apertura).atZone(zone).hour,
            zone = zone,
            adesso = apertura,
        )
        // Ciò che è stato digitato nel frattempo resta
        scelte.update { s ->
            val base = if (prefill != null) d.daAbituale(prefill, s.kind) else d.predefinite(Scelte(s.kind, accountId = d.contoPredefinito()))
            base.copy(input = s.input, time = s.time, comment = s.comment)
        }
        dati.value = d
    }

    private fun risolvi(d: Dati?, s: Scelte): AmountUi {
        val categoria = d?.categoria(s.categoryId, s.kind)
        val conto = d?.nomeConto(s.accountId)?.let { s.accountId }
        val arrivo = d?.nomeConto(s.destinationId)?.let { s.destinationId }
        val scelto = when (s.kind) {
            TxKind.EXPENSE -> s.luogo
            TxKind.INCOME -> categoria?.id
            TxKind.TRANSFER -> if (conto != null && arrivo != null) idCoppia(conto, arrivo) else null
        }
        val suggeriti = d?.suggeriti(s.kind).orEmpty()
        // Il chip scelto (da un'abituale, dalla ricerca o dai Dettagli) si vede sempre
        val chip = if (d == null || scelto == null || suggeriti.any { it.id == scelto }) {
            suggeriti
        } else {
            listOfNotNull(d.chip(s.kind, scelto)) + suggeriti
        }
        val destinazioneOk = s.kind != TxKind.TRANSFER || (arrivo != null && arrivo != conto)
        return AmountUi(
            kind = s.kind,
            input = s.input,
            places = chip,
            selectedPlaceId = scelto?.takeIf { id -> chip.any { it.id == id } },
            categoryId = categoria?.id,
            categoryName = categoria?.name,
            accountId = conto,
            accountName = d?.nomeConto(conto),
            destinationAccountId = arrivo,
            time = s.time,
            comment = s.comment,
            canSave = d != null && !d.vuoto && !s.input.isZero && categoria != null && conto != null && destinazioneOk,
            missingData = d?.vuoto == true,
        )
    }

    fun key(c: Char) = scelte.update { it.copy(input = it.input.press(c)) }

    fun backspace() = scelte.update { it.copy(input = it.input.backspace()) }

    /** Cambia tipo: importo, data e descrizione restano; chip, categoria e conti ripartono dai suggerimenti. */
    fun selectKind(k: TxKind) {
        val d = dati.value
        scelte.update { s ->
            if (s.kind == k) return@update s
            val nuovo = Scelte(k, input = s.input, time = s.time, comment = s.comment, accountId = d?.contoPredefinito())
            d?.predefinite(nuovo) ?: nuovo
        }
    }

    /**
     * Tocco su un chip. Uscita: sceglie il negozio e la sua ultima categoria (un secondo tocco lo toglie);
     * Entrata: sceglie la categoria; Trasferimento: sceglie i due conti e la categoria della coppia.
     * Senza storico (o togliendo il negozio) la categoria si azzera, salvo quella scelta dall'utente.
     */
    fun selectPlace(id: String) {
        val d = dati.value ?: return
        scelte.update { s ->
            when (s.kind) {
                TxKind.EXPENSE ->
                    if (s.luogo == id) s.copy(luogo = null).conCategoria(null)
                    else s.copy(luogo = id).conCategoria(d.categoriaDelLuogo(id))
                TxKind.INCOME -> s.copy(categoryId = id, categoriaScelta = false)
                TxKind.TRANSFER -> d.coppia(id)?.let { (da, a) ->
                    s.copy(accountId = da, destinationId = a).conCategoria(d.categoriaDellaCoppia(da, a))
                } ?: s
            }
        }
    }

    /** Solo categorie figlie del tipo scelto; le altre sono ignorate. */
    fun setCategory(id: String) {
        val d = dati.value ?: return
        scelte.update { s -> if (d.categoria(id, s.kind) != null) s.copy(categoryId = id, categoriaScelta = true) else s }
    }

    /** Categoria dallo storico (negozio o coppia); senza, resta solo quella scelta dall'utente. */
    private fun Scelte.conCategoria(dalloStorico: String?): Scelte = when {
        dalloStorico != null -> copy(categoryId = dalloStorico, categoriaScelta = false)
        categoriaScelta -> this
        else -> copy(categoryId = null)
    }

    fun setAccount(id: String) = scelte.update { it.copy(accountId = id) }

    fun setDestination(id: String) = scelte.update { it.copy(destinationId = id) }

    /** Data e ora in secondi epoch; null = adesso (al momento del salvataggio). */
    fun setTime(epochSeconds: Long?) = scelte.update { it.copy(time = epochSeconds) }

    fun setComment(s: String) = scelte.update { it.copy(comment = s.take(MAX_COMMENTO)) }

    /** Ora usata per "Adesso" e per i selettori di data e ora. */
    fun now(): Long = clock()

    /**
     * Salva la transazione (pending, solo locale) e restituisce il localId; null se mancano dati,
     * se il database è chiuso o se è già stata salvata (doppio tocco su "Salva").
     */
    suspend fun save(): String? {
        val d = dati.value ?: return null
        val s = scelte.value
        val ui = risolvi(d, s)
        if (!ui.canSave || salvato) return null
        salvato = true
        val quando = s.time ?: clock()
        val tag = buildList {
            addAll(s.altriTag)
            if (s.kind == TxKind.EXPENSE) ui.selectedPlaceId?.let(::add)
        }
        val localId = writer.save(
            NewTransaction(
                type = s.kind.code,
                categoryId = ui.categoryId!!,
                sourceAccountId = ui.accountId!!,
                destinationAccountId = ui.destinationAccountId.takeIf { s.kind == TxKind.TRANSFER },
                amountCents = s.input.cents,
                tagIds = tag.distinct(),
                comment = s.comment,
                time = quando,
                utcOffsetMinutes = zone.rules.getOffset(Instant.ofEpochSecond(quando)).totalSeconds / 60,
            ),
        )
        if (localId == null) salvato = false
        return localId
    }

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(
            db: FinanzeDatabase,
            writer: LocalWriter,
            prefill: QuickEntry?,
            initialKind: TxKind,
            clock: () -> Long = { System.currentTimeMillis() / 1000 },
            zone: ZoneId = ZoneId.systemDefault(),
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AmountViewModel(db, writer, clock, zone, prefill, initialKind) }
        }
    }
}
