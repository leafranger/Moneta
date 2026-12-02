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
import it.finanze.app.data.local.NewPlace
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.IconKey
import it.finanze.app.domain.Items
import it.finanze.app.domain.Places
import it.finanze.app.domain.QuickEntry
import it.finanze.app.domain.buildTree
import it.finanze.app.domain.categoryTypeFor
import it.finanze.app.domain.iconFor
import it.finanze.app.domain.recentCategories
import it.finanze.app.domain.recentNodes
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
 * Stato di "+ Importo". [selectedPlaceId] è il chip scelto fra [places] ([placeName] il suo nome,
 * [placeUses] le volte che è stato usato negli ultimi 90 giorni); [time] in secondi epoch, null =
 * adesso, oppure ieri alla stessa ora se [yesterday]. [item] è il "Cosa", [note] la nota dei Dettagli:
 * insieme fanno la descrizione. [category] è la categoria scelta come nodo dell'albero (icona e
 * colore), [categoryParentName] la sua principale. [missingData] è vero se nel database mancano
 * i conti o le categorie.
 */
data class AmountUi(
    val kind: TxKind,
    val input: AmountInput,
    val places: List<PlaceChip>,
    val selectedPlaceId: String?,
    val placeName: String?,
    val placeUses: Int,
    val item: String,
    val itemSuggestions: List<String>,
    val note: String,
    val categoryId: String?,
    val categoryName: String?,
    val category: CategoryNode?,
    val categoryParentName: String?,
    val accountId: String?,
    val accountName: String?,
    val destinationAccountId: String?,
    val time: Long?,
    val yesterday: Boolean,
    val canSave: Boolean,
    val missingData: Boolean,
)

/** Voce selezionabile nei Dettagli (un conto). */
data class Option(val id: String, val name: String)

/**
 * Elenchi per i Dettagli, per il selettore di categoria (albero e recenti del tipo scelto) e per
 * la ricerca fra i negozi. [placeGroupId] è il gruppo Luogo (null se manca: allora non si possono
 * creare negozi nuovi).
 */
data class AmountChoices(
    val accounts: List<Option> = emptyList(),
    val tree: List<CategoryNode> = emptyList(),
    val recent: List<CategoryNode> = emptyList(),
    val places: List<PlaceChip> = emptyList(),
    val placeGroupId: String? = null,
)

/** Testo della conferma dopo il salvataggio: l'articolo, se c'è, altrimenti la categoria ("Caffè · 2,50 €"). */
fun saveMessage(ui: AmountUi): String =
    "${ui.item.trim().ifEmpty { ui.categoryName.orEmpty() }} · ${formatCents(ui.input.cents)}"

/** Id del chip del negozio nuovo, creato con la spesa: non è un tag, non va mai fra i tagIds. */
const val NEW_PLACE_ID = "nuovo"

private const val MAX_NOME_NEGOZIO = 32
private const val MAX_CHIP = 4
private const val SEPARATORE_COPPIA = '>'
private val ORA_MINUTI = DateTimeFormatter.ofPattern("H:mm")

private fun idCoppia(da: String, a: String) = "$da$SEPARATORE_COPPIA$a"

/**
 * Scelte dell'utente. [luogo] vale solo per le uscite ([NEW_PLACE_ID] = negozio nuovo, di nome
 * [nuovoNome]); [altriTag] sono i tag non-luogo di un'abituale.
 * [categoriaScelta] è vero se la categoria l'ha scelta l'utente (selettore) o viene da un'abituale:
 * allora non la cambiano né l'articolo né il negozio (o la coppia di conti); altrimenti li segue. [ieri] = ieri alla stessa ora del salvataggio.
 */
private data class Scelte(
    val kind: TxKind,
    val input: AmountInput = AmountInput(),
    val luogo: String? = null,
    val nuovoNome: String? = null,
    val categoryId: String? = null,
    val accountId: String? = null,
    val destinationId: String? = null,
    val time: Long? = null,
    val ieri: Boolean = false,
    val item: String = "",
    val note: String = "",
    val altriTag: List<String> = emptyList(),
    val categoriaScelta: Boolean = false,
)

/** Dati letti una volta all'apertura. [storico] sono gli ultimi 90 giorni, dal più recente. */
private class Dati(
    conti: List<AccountEntity>,
    private val categorie: List<CategoryEntity>,
    luoghi: List<TagEntity>,
    val gruppoLuogo: String?,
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

    /**
     * La categoria [id] se è una figlia visibile del tipo [kind], con la principale visibile (come
     * nell'albero del selettore: una figlia di una principale nascosta non si può scegliere).
     */
    fun categoria(id: String?, kind: TxKind): CategoryEntity? =
        id?.let { categoriaPerId[it] }?.takeIf {
            it.parentId != "0" && !it.hidden && it.type == categoryTypeFor(kind.code) &&
                categoriaPerId[it.parentId]?.let { p -> !p.hidden && p.type == it.type } == true
        }

    private val alberi = mutableMapOf<TxKind, List<CategoryNode>>()
    private val recenti = mutableMapOf<TxKind, List<CategoryNode>>()
    private val delTipo = mutableMapOf<TxKind, List<TransactionEntity>>()
    private val articoli = mutableMapOf<Pair<TxKind, String?>, List<String>>()

    /** Categorie del tipo [kind] per il selettore. */
    fun albero(kind: TxKind): List<CategoryNode> =
        alberi.getOrPut(kind) { buildTree(categorie, categoryTypeFor(kind.code)) }

    fun recenti(kind: TxKind): List<CategoryNode> =
        recenti.getOrPut(kind) { recentNodes(recentCategories(storico, categorie, kind.code), albero(kind)) }

    /** La categoria [id] come nodo dell'albero, con il nome della sua principale. */
    fun nodo(id: String?, kind: TxKind): Pair<CategoryNode, String>? = albero(kind).firstNotNullOfOrNull { p ->
        p.children.firstOrNull { it.id == id }?.let { it to p.name }
    }

    private fun storicoDelTipo(kind: TxKind) = delTipo.getOrPut(kind) { storico.filter { it.type == kind.code } }

    /** "Cosa" più frequenti nel negozio [luogo] (o fra tutti i movimenti del tipo, senza negozio). */
    fun articoli(kind: TxKind, luogo: String?): List<String> = articoli.getOrPut(kind to luogo) {
        Items.suggest(storicoDelTipo(kind), luogo, idLuoghi, adesso, MAX_CHIP)
    }

    /** Volte che il negozio [luogo] è stato usato negli ultimi 90 giorni. */
    fun usiLuogo(luogo: String?): Int =
        if (luogo == null) 0 else storico.count { Places.placeOf(it, idLuoghi) == luogo }

    /**
     * Categoria dallo storico per le scelte [s]: articolo nel negozio, poi articolo ovunque, poi
     * negozio (uscite) o coppia di conti (trasferimenti); null se lo storico non dice nulla.
     */
    fun categoriaDedotta(s: Scelte): String? {
        // Un negozio nuovo non ha storico: non dà nessuna categoria
        val luogo = s.luogo.takeIf { s.kind == TxKind.EXPENSE && it != NEW_PLACE_ID }
        Items.categoryFor(storicoDelTipo(s.kind), s.item, luogo, idLuoghi)
            ?.takeIf { categoria(it, s.kind) != null }
            ?.let { return it }
        return when (s.kind) {
            TxKind.EXPENSE -> luogo?.let(::categoriaDelLuogo)
            TxKind.INCOME -> null
            TxKind.TRANSFER -> if (s.accountId != null && s.destinationId != null) categoriaDellaCoppia(s.accountId, s.destinationId) else null
        }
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

    /**
     * Valori iniziali per il tipo di [s]: primo chip suggerito (e i conti, nei trasferimenti), con la
     * categoria dedotta da articolo e negozio (nelle entrate, in mancanza, quella del chip).
     */
    fun predefinite(s: Scelte): Scelte {
        val primo = suggeriti(s.kind).firstOrNull()?.id
        val base = when (s.kind) {
            TxKind.EXPENSE -> s.copy(luogo = primo, destinationId = null)
            TxKind.INCOME -> s.copy(luogo = null, destinationId = null)
            TxKind.TRANSFER -> {
                val c = coppia(primo)
                s.copy(luogo = null, accountId = c?.first ?: s.accountId, destinationId = c?.second)
            }
        }
        val dedotta = categoriaDedotta(base) ?: primo.takeIf { s.kind == TxKind.INCOME }
        return base.copy(categoryId = dedotta, categoriaScelta = false)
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
        item = q.item.orEmpty(),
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
        if (d == null) AmountChoices() else AmountChoices(d.contiUsabili, d.albero(s.kind), d.recenti(s.kind), d.luoghi(), d.gruppoLuogo)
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
            gruppoLuogo = gruppoLuogo,
            storico = db.transactionDao().since(dalle).filter { it.time <= apertura },
            predefinito = db.metadataDao().get(MetaKeys.DEFAULT_ACCOUNT),
            ora = Instant.ofEpochSecond(apertura).atZone(zone).hour,
            zone = zone,
            adesso = apertura,
        )
        // Ciò che è stato digitato nel frattempo resta
        scelte.update { s ->
            val base = if (prefill != null) {
                d.daAbituale(prefill, s.kind).let { it.copy(item = s.item.ifEmpty { it.item }) }
            } else {
                d.predefinite(Scelte(s.kind, accountId = d.contoPredefinito(), item = s.item))
            }
            base.copy(input = s.input, time = s.time, ieri = s.ieri, note = s.note)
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
            val nuovo = s.nuovoNome.takeIf { scelto == NEW_PLACE_ID }?.let { PlaceChip(NEW_PLACE_ID, it, iconFor(it)) }
            listOfNotNull(nuovo ?: d.chip(s.kind, scelto)) + suggeriti
        }
        val destinazioneOk = s.kind != TxKind.TRANSFER || (arrivo != null && arrivo != conto)
        val chipScelto = chip.firstOrNull { it.id == scelto }
        val nodo = d?.nodo(categoria?.id, s.kind)
        val luogo = s.luogo.takeIf { s.kind == TxKind.EXPENSE && it != NEW_PLACE_ID }
        return AmountUi(
            kind = s.kind,
            input = s.input,
            places = chip,
            selectedPlaceId = chipScelto?.id,
            placeName = chipScelto?.name,
            placeUses = d?.usiLuogo(luogo) ?: 0,
            item = s.item,
            itemSuggestions = d?.articoli(s.kind, luogo).orEmpty(),
            note = s.note,
            categoryId = categoria?.id,
            categoryName = categoria?.name,
            category = nodo?.first,
            categoryParentName = nodo?.second,
            accountId = conto,
            accountName = d?.nomeConto(conto),
            destinationAccountId = arrivo,
            time = s.time,
            yesterday = s.ieri,
            canSave = d != null && !d.vuoto && !s.input.isZero && categoria != null && conto != null && destinazioneOk,
            missingData = d?.vuoto == true,
        )
    }

    fun key(c: Char) = scelte.update { it.copy(input = it.input.press(c)) }

    fun backspace() = scelte.update { it.copy(input = it.input.backspace()) }

    /** Cambia tipo: importo, data, articolo e nota restano; chip, categoria e conti ripartono dai suggerimenti. */
    fun selectKind(k: TxKind) {
        val d = dati.value
        scelte.update { s ->
            if (s.kind == k) return@update s
            val nuovo = Scelte(
                k, input = s.input, time = s.time, ieri = s.ieri, item = s.item, note = s.note,
                accountId = d?.contoPredefinito(),
            )
            d?.predefinite(nuovo) ?: nuovo
        }
    }

    /**
     * Tocco su un chip. Uscita: sceglie il negozio (un secondo tocco lo toglie); Entrata: sceglie la
     * categoria; Trasferimento: sceglie i due conti. La categoria segue articolo e negozio (o la coppia),
     * e senza storico si azzera; quella scelta dall'utente invece resta.
     */
    fun selectPlace(id: String) {
        val d = dati.value ?: return
        scelte.update { s ->
            when (s.kind) {
                TxKind.EXPENSE -> s.copy(luogo = if (s.luogo == id) null else id, nuovoNome = null).let { it.conCategoria(d.categoriaDedotta(it)) }
                TxKind.INCOME -> s.copy(categoryId = id, categoriaScelta = false)
                TxKind.TRANSFER -> d.coppia(id)?.let { (da, a) ->
                    s.copy(accountId = da, destinationId = a).let { it.conCategoria(d.categoriaDedotta(it)) }
                } ?: s
            }
        }
    }

    /**
     * Sceglie un negozio nuovo, creato con la spesa (solo uscite e solo se esiste il gruppo Luogo).
     * Il nome è ripulito (spazi ai bordi tolti, al massimo 32 caratteri); la categoria non si deduce.
     */
    fun addPlace(name: String) {
        val d = dati.value ?: return
        val nome = name.trim().take(MAX_NOME_NEGOZIO)
        if (nome.isEmpty() || d.gruppoLuogo == null) return
        scelte.update { s ->
            if (s.kind != TxKind.EXPENSE) return@update s
            s.copy(luogo = NEW_PLACE_ID, nuovoNome = nome).let { it.conCategoria(d.categoriaDedotta(it)) }
        }
    }

    /**
     * Il "Cosa". Se la categoria non l'ha scelta l'utente, la decide lo storico: articolo nel negozio,
     * articolo, negozio o coppia di conti (nelle entrate, senza riscontri, resta quella che c'è).
     */
    fun setItem(testo: String) {
        val d = dati.value
        scelte.update { s ->
            val nuovo = s.copy(item = testo.take(Items.MAX_DESCRIZIONE))
            if (d == null || nuovo.categoriaScelta) return@update nuovo
            val dedotta = d.categoriaDedotta(nuovo)
            if (dedotta == null && s.kind == TxKind.INCOME) nuovo else nuovo.copy(categoryId = dedotta)
        }
    }

    /** Nota dei Dettagli: nella descrizione va dopo l'articolo. */
    fun setNote(testo: String) = scelte.update { it.copy(note = testo.take(Items.MAX_DESCRIZIONE)) }

    /** Solo categorie figlie del tipo scelto; le altre sono ignorate. */
    fun setCategory(id: String) {
        val d = dati.value ?: return
        scelte.update { s -> if (d.categoria(id, s.kind) != null) s.copy(categoryId = id, categoriaScelta = true) else s }
    }

    /**
     * Categoria dallo storico (articolo, negozio o coppia), salvo quella scelta dall'utente, che resta
     * finché non ne sceglie un'altra nel selettore.
     */
    private fun Scelte.conCategoria(dalloStorico: String?): Scelte =
        if (categoriaScelta) this else copy(categoryId = dalloStorico)

    fun setAccount(id: String) = scelte.update { it.copy(accountId = id) }

    fun setDestination(id: String) = scelte.update { it.copy(destinationId = id) }

    /** Data e ora in secondi epoch; null = adesso (al momento del salvataggio). */
    fun setTime(epochSeconds: Long?) = scelte.update { it.copy(time = epochSeconds, ieri = false) }

    /** Ieri alla stessa ora: il giorno prima dell'istante del salvataggio. */
    fun setYesterday() = scelte.update { it.copy(time = null, ieri = true) }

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
        val quando = s.time ?: clock().let { if (s.ieri) ieri(it) else it }
        val tag = buildList {
            addAll(s.altriTag)
            if (s.kind == TxKind.EXPENSE) ui.selectedPlaceId?.takeIf { it != NEW_PLACE_ID }?.let(::add)
        }
        val nuovoNegozio = s.nuovoNome?.takeIf { s.kind == TxKind.EXPENSE && ui.selectedPlaceId == NEW_PLACE_ID }
            ?.let { nome -> d.gruppoLuogo?.let { NewPlace(nome, it) } }
        val localId = writer.save(
            NewTransaction(
                type = s.kind.code,
                categoryId = ui.categoryId!!,
                sourceAccountId = ui.accountId!!,
                destinationAccountId = ui.destinationAccountId.takeIf { s.kind == TxKind.TRANSFER },
                amountCents = s.input.cents,
                tagIds = tag.distinct(),
                comment = Items.compose(s.item, s.note),
                time = quando,
                utcOffsetMinutes = zone.rules.getOffset(Instant.ofEpochSecond(quando)).totalSeconds / 60,
                newPlace = nuovoNegozio,
            ),
        )
        if (localId == null) salvato = false
        return localId
    }

    /** Lo stesso orario del giorno prima nel fuso del telefono (anche a cavallo dell'ora legale). */
    private fun ieri(epochSeconds: Long): Long =
        Instant.ofEpochSecond(epochSeconds).atZone(zone).minusDays(1).toEpochSecond()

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
