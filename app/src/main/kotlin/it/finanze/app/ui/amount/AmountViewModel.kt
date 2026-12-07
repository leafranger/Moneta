package it.finanze.app.ui.amount

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.EditResult
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.data.local.NewPlace
import it.finanze.app.data.local.NewTransaction
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TransactionEdit
import it.finanze.app.data.local.TransactionEntity
import it.finanze.app.data.remote.picturesList
import it.finanze.ezb.SignedUrls
import it.finanze.app.domain.AmountInput
import it.finanze.app.domain.CategoryNode
import it.finanze.app.domain.IconKey
import it.finanze.app.data.local.PersonData
import it.finanze.app.data.local.PersonResult
import it.finanze.app.domain.PERSON_ACCOUNT_CATEGORY
import it.finanze.app.domain.PeopleOrder
import it.finanze.app.domain.PersonRow
import it.finanze.app.domain.people
import it.finanze.app.draft.engine.foldText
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
 *
 * Modulo ([editing] = modifica di una transazione esistente): [selectedTags] sono i tag scelti fra le
 * sezioni di [AmountChoices.tagSections]; [destinationInput] è l'importo di arrivo, solo per i
 * trasferimenti tra valute diverse; [utcOffset] il fuso in minuti che verrà salvato; [dirty] è vero se
 * qualcosa è cambiato rispetto all'apertura; [tagLimitReached] se l'ultimo tag non è entrato (massimo 10);
 * [notFound] se la transazione da modificare non c'è (o non si è potuta leggere): la pagina va chiusa;
 * [pictureCount] le foto già sul server della transazione che si modifica (0 in creazione).
 * In modifica [shopId] e [shopName] sono il negozio fra i tag, per ogni tipo; [showShop] è vero se la
 * transazione aveva un negozio all'apertura: la riga Negozio resta anche cambiando tipo, per toglierlo.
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
    val editing: Boolean,
    val selectedTags: Set<String>,
    val hideAmount: Boolean,
    val destinationInput: AmountInput?,
    val utcOffset: Int?,
    val dirty: Boolean,
    val tagLimitReached: Boolean,
    val notFound: Boolean = false,
    val pictureCount: Int = 0,
    /** Percorsi delle foto già sul server (vuoto in creazione o se un indirizzo non si riconosce). */
    val picturePaths: List<String> = emptyList(),
    val showShop: Boolean = false,
    val shopId: String? = null,
    val shopName: String? = null,
    /** Chip Debito: la persona che ha pagato (null = nessuna; solo uscite). Con lei [accountId] è il suo conto. */
    val debtPersonName: String? = null,
    val debtPersonId: String? = null,
    /** Le persone (non nascoste) da scegliere nel chip Debito, A–Z. */
    val debtPeople: List<PersonRow> = emptyList(),
    /** Le più usate come conto di spesa negli ultimi 90 giorni, dalla più usata. */
    val debtRecent: List<PersonRow> = emptyList(),
)

/** Voce selezionabile nei Dettagli (un conto, un tag). [person] è vero per il conto di una persona. */
data class Option(val id: String, val name: String, val person: Boolean = false)

/** Un gruppo di tag del server con i suoi tag visibili; "Altri tag" raccoglie quelli senza gruppo. */
data class TagSection(val groupId: String, val name: String, val tags: List<Option>)

/**
 * Elenchi per i Dettagli, per il selettore di categoria (albero e recenti del tipo scelto) e per
 * la ricerca fra i negozi. [placeGroupId] è il gruppo Luogo (null se manca: allora non si possono
 * creare negozi nuovi). [tagSections] sono i tag da scegliere, per gruppo (Luogo escluso: è il negozio);
 * [destinationCurrencyDiffers] è vero per un trasferimento tra conti di valuta diversa. [placeUses] sono le volte che
 * ogni negozio (per id del tag) è stato usato negli ultimi 90 giorni; un negozio assente non è stato usato.
 */
data class AmountChoices(
    val accounts: List<Option> = emptyList(),
    val tree: List<CategoryNode> = emptyList(),
    val recent: List<CategoryNode> = emptyList(),
    val places: List<PlaceChip> = emptyList(),
    val placeGroupId: String? = null,
    val tagSections: List<TagSection> = emptyList(),
    val destinationCurrencyDiffers: Boolean = false,
    val placeUses: Map<String, Int> = emptyMap(),
)

/** Testo della conferma dopo il salvataggio: l'articolo, se c'è, altrimenti la categoria ("Caffè · 2,50 €"). */
fun saveMessage(ui: AmountUi): String =
    "${ui.item.trim().ifEmpty { ui.categoryName.orEmpty() }} · ${formatCents(ui.input.cents)}"

/** Id del chip del negozio nuovo, creato con la spesa: non è un tag, non va mai fra i tagIds. */
const val NEW_PLACE_ID = "nuovo"

private const val MAX_NOME_NEGOZIO = 32

/** Limite del server per transazione, negozio compreso. */
private const val MAX_TAG = 10

/** Id di gruppo dei tag senza gruppo (come sul server). */
private const val NESSUN_GRUPPO = "0"
private const val ALTRI_TAG = "Altri tag"

/** Fuso predefinito delle transazioni (spec §5). */
private val FUSO_PREDEFINITO = ZoneId.of("Europe/Rome")
private const val MAX_CHIP = 4
private const val SEPARATORE_COPPIA = '>'
private val ORA_MINUTI = DateTimeFormatter.ofPattern("H:mm")

private fun idCoppia(da: String, a: String) = "$da$SEPARATORE_COPPIA$a"

/** Importo in centesimi come se l'avesse digitato l'utente: 250 → "2,50", 300 → "3". */
private fun inputDi(cents: Long): AmountInput =
    AmountInput(if (cents % 100 == 0L) "${cents / 100}" else "${cents / 100},${"%02d".format(cents % 100)}")

/** Scarto da UTC del fuso [zone] all'istante [epochSeconds], in minuti. */
private fun offsetMinuti(zone: ZoneId, epochSeconds: Long): Int =
    zone.rules.getOffset(Instant.ofEpochSecond(epochSeconds)).totalSeconds / 60

/**
 * Scelte dell'utente. [luogo] vale solo per le uscite ([NEW_PLACE_ID] = negozio nuovo, di nome
 * [nuovoNome]); [altriTag] sono i tag non-luogo di un'abituale.
 * [categoriaScelta] è vero se la categoria l'ha scelta l'utente (selettore) o viene da un'abituale:
 * allora non la cambiano né l'articolo né il negozio (o la coppia di conti); altrimenti li segue. [ieri] = ieri alla stessa ora del salvataggio.
 * [tagScelti] sono i tag delle sezioni del modulo ([limiteTag]: l'ultimo non è entrato); [altriTag]
 * quelli che il modulo non mostra e che restano. [arrivo] è l'importo di arrivo digitato. [fuso] in
 * minuti: null = quello del telefono all'ora salvata; con [fusoAuto] segue l'ora scelta (Europe/Rome).
 */
internal data class Scelte(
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
    val tagScelti: Set<String> = emptySet(),
    val limiteTag: Boolean = false,
    val nascondi: Boolean = false,
    val arrivo: AmountInput? = null,
    val fuso: Int? = null,
    val fusoAuto: Boolean = false,
    val foto: Int = 0,
    val fotoPercorsi: List<String> = emptyList(),
    /** Chip Debito: id della persona che ha pagato (solo uscite); l'origine della spesa è il suo conto. */
    val debtPersonId: String? = null,
)

/**
 * I conti dell'utente che ricevono movimenti: non nascosti, senza sotto-conti (i padri non ne ricevono), niente persone
 * tranne quelle in [tenuti]. Le persone non sono conti di "+ Importo": si scelgono dal chip Debito (spec 3b.2 §5.6).
 */
internal fun userAccounts(conti: List<AccountEntity>, tenuti: Set<String> = emptySet()): List<AccountEntity> {
    val padri = conti.map { it.parentId }.toSet()
    return conti.filter { !it.hidden && it.id !in padri && (it.category != PERSON_ACCOUNT_CATEGORY || it.id in tenuti) }
}

/**
 * Il conto predefinito fra [usable]: quello scelto nelle preferenze ([preferred]), altrimenti il più usato come origine
 * in [recent] (gli ultimi 90 giorni); null se nessuno dei due c'è.
 */
internal fun defaultAccountId(preferred: String?, usable: Set<String>, recent: List<TransactionEntity>): String? =
    preferred?.takeIf { it in usable } ?: recent
        .filter { it.sourceAccountId in usable }
        .groupingBy { it.sourceAccountId }.eachCount()
        .maxByOrNull { it.value }?.key

/** Dati letti una volta all'apertura (vedi [leggiDati]). [storico] sono gli ultimi 90 giorni, dal più recente. */
internal class Dati(
    conti: List<AccountEntity>,
    private val categorie: List<CategoryEntity>,
    tag: List<TagEntity>,
    gruppi: List<TagGroupEntity>,
    val gruppoLuogo: String?,
    private val storico: List<TransactionEntity>,
    private val predefinito: String?,
    private val ora: Int,
    private val zone: ZoneId,
    private val adesso: Long,
    /** Conti della transazione in modifica: restano fra le scelte anche se sono persone. */
    tenuti: Set<String> = emptySet(),
) {
    val vuoto = conti.isEmpty() || categorie.isEmpty()

    val contiUsabili = userAccounts(conti, tenuti).map { Option(it.id, it.name, it.category == PERSON_ACCOUNT_CATEGORY) }
    private val persone = conti.filter { it.category == PERSON_ACCOUNT_CATEGORY }
    val idPersone: Set<String> = persone.map { it.id }.toSet()
    private val usiPersona: Map<String, Int> = storico
        .filter { it.type == TxKind.EXPENSE.code && it.sourceAccountId in idPersone }
        .groupingBy { it.sourceAccountId }.eachCount()

    /** Le persone non nascoste (più [extra], create dal chip) A–Z, e le più usate come conto di spesa, dalla più usata. */
    fun persone(extra: List<AccountEntity>): Pair<List<PersonRow>, List<PersonRow>> {
        val tutte = people(persone + extra, PeopleOrder.ALPHA)
        val recenti = tutte.filter { (usiPersona[it.id] ?: 0) > 0 }
            .sortedByDescending { usiPersona.getValue(it.id) }.take(MAX_CHIP)
        return tutte to recenti
    }
    private val nomeConto = contiUsabili.associate { it.id to it.name }
    private val valuta = conti.associate { it.id to it.currency }
    private val categoriaPerId = categorie.associateBy { it.id }
    private val nomeLuogo = tag.filter { it.groupId == gruppoLuogo && !it.hidden }.associate { it.id to it.name }
    val idLuoghi: Set<String> = nomeLuogo.keys

    /** Un gruppo per volta nell'ordine del server, Luogo escluso, solo tag visibili; poi "Altri tag". */
    val sezioniTag: List<TagSection> = tag.filterNot { it.hidden }.let { visibili ->
        fun sezione(id: String, nome: String) = visibili.filter { it.groupId == id }
            .takeIf { it.isNotEmpty() }
            ?.let { tags -> TagSection(id, nome, tags.map { Option(it.id, it.name) }) }
        gruppi.filter { it.id != gruppoLuogo }.mapNotNull { sezione(it.id, it.name) } +
            listOfNotNull(sezione(NESSUN_GRUPPO, ALTRI_TAG))
    }
    private val idTagSezioni: Set<String> = sezioniTag.flatMap { s -> s.tags.map { it.id } }.toSet()

    /** Elenchi del modulo per il tipo [kind]: conti usabili, albero e recenti, negozi, gruppo Luogo, sezioni dei tag. */
    fun choices(kind: TxKind): AmountChoices = AmountChoices(
        contiUsabili, albero(kind), recenti(kind), luoghi(), gruppoLuogo, sezioniTag,
        placeUses = idLuoghi.associateWith(::usiLuogo).filterValues { it > 0 },
    )

    /** Trasferimento tra conti di valuta diversa: serve l'importo di arrivo. */
    fun valuteDiverse(s: Scelte): Boolean {
        if (s.kind != TxKind.TRANSFER) return false
        val da = valuta[s.accountId] ?: return false
        val a = valuta[s.destinationId] ?: return false
        return da != a
    }

    private val suggeriti = mutableMapOf<TxKind, List<PlaceChip>>()

    fun nomeConto(id: String?): String? = id?.let { nomeConto[it] }

    /** Il nome della persona [id] (anche nascosta, anche creata dal chip); null se non è una persona. */
    fun nomePersona(id: String?, extra: List<AccountEntity>): String? =
        (persone + extra).firstOrNull { it.id == id }?.name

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
    fun contoPredefinito(): String? = defaultAccountId(predefinito, nomeConto.keys, storico)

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
        altriTag = q.tagIds.filterNot { it in idLuoghi || it in idTagSezioni },
        tagScelti = q.tagIds.filter { it in idTagSezioni }.toSet(),
        categoriaScelta = categoria(q.categoryId, kind) != null,
        item = q.item.orEmpty(),
    )

    /**
     * Scelte iniziali per modificare [r]: tutto dalla riga, categoria come scelta dall'utente (nessuna
     * deduzione). Il negozio è il primo tag Luogo; i tag delle sezioni si possono togliere, gli altri
     * (altri negozi, nascosti, di gruppi sconosciuti) restano come sono.
     */
    fun daRiga(r: TransactionEntity): Scelte {
        val tag = r.tagIds.split(',').filter { it.isNotEmpty() }
        val luogo = tag.firstOrNull { it in idLuoghi }
        val (sezioni, altri) = tag.filterNot { it == luogo }.partition { it in idTagSezioni }
        return Scelte(
            kind = TxKind.entries.firstOrNull { it.code == r.type } ?: TxKind.EXPENSE,
            input = inputDi(r.sourceAmount),
            luogo = luogo,
            categoryId = r.categoryId,
            accountId = r.sourceAccountId,
            destinationId = r.destinationAccountId,
            time = r.time,
            item = Items.itemOf(r.comment).orEmpty(),
            note = Items.noteOf(r.comment).orEmpty(),
            altriTag = altri,
            categoriaScelta = true,
            tagScelti = sezioni.toSet(),
            nascondi = r.hideAmount,
            arrivo = r.destinationAmount?.let(::inputDi),
            fuso = r.utcOffset,
            debtPersonId = r.sourceAccountId.takeIf { r.type == TxKind.EXPENSE.code && it in idPersone },
            fusoAuto = r.utcOffset == offsetMinuti(FUSO_PREDEFINITO, r.time),
            foto = r.picturesList().size,
            fotoPercorsi = r.picturesList().mapNotNull { SignedUrls.path(it.originalUrl) },
        )
    }
}

/**
 * Schermata "+ Importo": tastierino, chip suggeriti, Adesso · conto · Dettagli.
 * [clock] in **secondi** epoch (qui non servono i millisecondi: niente doppi tocchi a tempo);
 * [zone] è il fuso del telefono: decide l'ora dei suggerimenti e l'utcOffset salvato.
 * Con [editLocalId] è il modulo di modifica di quella transazione (si salva con [saveEdit]).
 */
class AmountViewModel(
    private val db: FinanzeDatabase,
    private val writer: LocalWriter,
    private val clock: () -> Long,
    val zone: ZoneId,
    prefill: QuickEntry?,
    initialKind: TxKind,
    private val editLocalId: String? = null,
    /** "Segna debito": la spesa nasce pagata da questa persona. */
    private val personId: String? = null,
) : ViewModel() {

    private val editing = editLocalId != null

    /** Scelte all'apertura, per [AmountUi.dirty] e per sapere se l'ora è cambiata; null finché non c'è. */
    @Volatile private var caricate: Scelte? = null

    private val tipoIniziale = prefill?.let { q -> TxKind.entries.firstOrNull { it.code == q.type } } ?: initialKind
    private val apertura = clock()
    private val dati = MutableStateFlow<Dati?>(null)
    private val scelte = MutableStateFlow(Scelte(tipoIniziale))
    private var salvato = false

    /** Persone create dal chip Debito mentre il modulo è aperto: i dati si leggono una volta sola. */
    private val nuovePersone = MutableStateFlow<List<AccountEntity>>(emptyList())

    /** Ora dei suggerimenti, per l'etichetta "suggeriti per le 9:41". */
    val suggestedAt: String = ORA_MINUTI.format(Instant.ofEpochSecond(apertura).atZone(zone))

    /** In modifica: la riga da modificare non c'è o non si è potuta leggere. */
    private val nonTrovata = MutableStateFlow(false)

    val ui: StateFlow<AmountUi> = combine(dati, scelte, nonTrovata, nuovePersone) { d, s, n, p -> risolvi(d, s, p).copy(notFound = n) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, risolvi(null, scelte.value))

    val choices: StateFlow<AmountChoices> = combine(dati, scelte) { d, s ->
        if (d == null) {
            AmountChoices()
        } else {
            d.choices(s.kind).copy(destinationCurrencyDiffers = d.valuteDiverse(s))
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, AmountChoices())

    init {
        viewModelScope.launch {
            try {
                carica(db, prefill, editLocalId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Database chiuso dal blocco mentre la pagina si apriva: niente dati, niente salvataggio
                if (editing) nonTrovata.value = true
            }
        }
    }

    private suspend fun carica(db: FinanzeDatabase, prefill: QuickEntry?, editLocalId: String?) {
        val riga = editLocalId?.let { db.transactionDao().byLocalId(it) }
        // Senza la riga non si applicano i valori della creazione: la pagina si chiude
        if (editLocalId != null && riga == null) {
            nonTrovata.value = true
            return
        }
        val d = leggiDati(db, apertura, zone, tenuti = setOfNotNull(riga?.sourceAccountId, riga?.destinationAccountId))
        // Ciò che è stato digitato nel frattempo resta
        scelte.update { s ->
            if (riga != null) return@update d.daRiga(riga)
            val base = if (prefill != null) {
                d.daAbituale(prefill, s.kind).let { it.copy(item = s.item.ifEmpty { it.item }) }
            } else {
                d.predefinite(Scelte(s.kind, accountId = d.contoPredefinito(), item = s.item))
            }
            base.copy(input = s.input, time = s.time, ieri = s.ieri, note = s.note).let { b ->
                // "Segna debito": uscita pagata dalla persona
                if (personId != null && b.kind == TxKind.EXPENSE) b.copy(debtPersonId = personId, accountId = personId) else b
            }
        }
        caricate = scelte.value
        dati.value = d
    }

    private fun risolvi(d: Dati?, s: Scelte, extra: List<AccountEntity> = nuovePersone.value): AmountUi {
        val categoria = d?.categoria(s.categoryId, s.kind)
        // Con il chip Debito il conto è quello della persona (che non è fra i conti usabili)
        val nomePersona = s.debtPersonId?.takeIf { s.kind == TxKind.EXPENSE }?.let { d?.nomePersona(it, extra) }
        val conto = if (nomePersona != null) s.debtPersonId else d?.nomeConto(s.accountId)?.let { s.accountId }
        val (persone, recenti) = d?.persone(extra) ?: (emptyList<PersonRow>() to emptyList())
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
        val valuteDiverse = d?.valuteDiverse(s) == true
        val importoArrivo = if (valuteDiverse) s.arrivo ?: AmountInput() else null
        val chipScelto = chip.firstOrNull { it.id == scelto }
        val nodo = d?.nodo(categoria?.id, s.kind)
        val luogo = s.luogo.takeIf { s.kind == TxKind.EXPENSE && it != NEW_PLACE_ID }
        // In modifica il negozio resta fra i tag anche negli altri tipi (Scelte.negozio)
        val negozio = s.luogo.takeIf { editing }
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
            accountName = nomePersona ?: d?.nomeConto(conto),
            destinationAccountId = arrivo,
            time = s.time,
            yesterday = s.ieri,
            canSave = d != null && !d.vuoto && !s.input.isZero && categoria != null && conto != null && destinazioneOk &&
                importoArrivo?.isZero != true,
            missingData = d?.vuoto == true,
            editing = editing,
            selectedTags = s.tagScelti,
            hideAmount = s.nascondi,
            destinationInput = importoArrivo,
            utcOffset = if (editing && s.fuso == null) null else fusoDi(s, quando(s)),
            dirty = caricate.let { it != null && it.copy(limiteTag = false) != s.copy(limiteTag = false) },
            tagLimitReached = s.limiteTag,
            pictureCount = s.foto,
            picturePaths = s.fotoPercorsi,
            showShop = editing && caricate?.luogo != null,
            shopId = negozio,
            shopName = negozio?.let { if (it == NEW_PLACE_ID) s.nuovoNome else d?.chip(TxKind.EXPENSE, it)?.name },
            debtPersonName = nomePersona,
            debtPersonId = s.debtPersonId.takeIf { nomePersona != null },
            debtPeople = persone,
            debtRecent = recenti,
        )
    }

    /** Istante da salvare: l'ora scelta, oppure adesso (o ieri alla stessa ora). */
    private fun quando(s: Scelte): Long = s.time ?: clock().let { if (s.ieri) ieri(it) else it }

    /**
     * Fuso da salvare per l'istante [quando]: quello scelto a mano o della riga; se la riga aveva il fuso
     * di Europe/Rome e l'ora è cambiata, quello di Europe/Rome alla nuova ora; in creazione, del telefono.
     */
    private fun fusoDi(s: Scelte, quando: Long): Int = when {
        s.fuso == null -> offsetMinuti(zone, quando)
        s.fusoAuto && quando != caricate?.time -> offsetMinuti(FUSO_PREDEFINITO, quando)
        else -> s.fuso
    }

    /**
     * Il negozio fra i tag: in creazione solo per le uscite; in modifica resta anche cambiando tipo.
     * [NEW_PLACE_ID] non è un tag: lo crea il salvataggio.
     */
    private fun Scelte.negozio(): String? = luogo.takeIf { editing || kind == TxKind.EXPENSE }

    /** Tag da salvare (senza il negozio nuovo), senza doppioni. */
    private fun Scelte.tagIds(): List<String> =
        (altriTag + listOfNotNull(negozio()?.takeIf { it != NEW_PLACE_ID }) + tagScelti).distinct()

    private fun Scelte.numeroTag(): Int = tagIds().size + if (negozio() == NEW_PLACE_ID) 1 else 0

    fun key(c: Char) = scelte.update { it.copy(input = it.input.press(c)) }

    fun backspace() = scelte.update { it.copy(input = it.input.backspace()) }

    /**
     * Cambia tipo: importo, data, articolo, nota e tag scelti restano; chip, categoria e conti ripartono
     * dai suggerimenti. In modifica restano anche conti e negozio, e la categoria solo se è del tipo
     * nuovo; un trasferimento chiede poi il conto di arrivo. Fuori dalle uscite la persona del chip Debito si toglie, e
     * con lei il suo conto, che torna quello predefinito.
     */
    fun selectKind(k: TxKind) {
        val d = dati.value
        scelte.update { s ->
            if (s.kind == k) return@update s
            if (editing) {
                val categoria = s.categoryId?.takeIf { d?.categoria(it, k) != null }
                val togliPersona = k != TxKind.EXPENSE && s.debtPersonId != null && s.accountId == s.debtPersonId
                return@update s.copy(
                    kind = k, categoryId = categoria, categoriaScelta = categoria != null, limiteTag = false,
                    debtPersonId = s.debtPersonId.takeIf { k == TxKind.EXPENSE },
                    accountId = if (togliPersona) d?.contoPredefinito() else s.accountId,
                )
            }
            val nuovo = Scelte(
                k, input = s.input, time = s.time, ieri = s.ieri, item = s.item, note = s.note,
                accountId = d?.contoPredefinito(), tagScelti = s.tagScelti, nascondi = s.nascondi,
                fuso = s.fuso, fusoAuto = s.fusoAuto,
            )
            d?.predefinite(nuovo) ?: nuovo
        }
    }

    /**
     * Sceglie o toglie un tag delle sezioni. Oltre i 10 tag (negozio compreso) non entra:
     * [AmountUi.tagLimitReached] diventa vero e nulla cambia.
     */
    fun toggleTag(id: String) = scelte.update { s ->
        when {
            id in s.tagScelti -> s.copy(tagScelti = s.tagScelti - id, limiteTag = false)
            s.numeroTag() >= MAX_TAG -> s.copy(limiteTag = true)
            else -> s.copy(tagScelti = s.tagScelti + id, limiteTag = false)
        }
    }

    /**
     * Chip Debito (solo uscite): la spesa è pagata dalla persona [id] e l'origine è il suo conto; null toglie la persona
     * e torna il conto predefinito. Un id che non è una persona è ignorato.
     */
    fun selectDebtPerson(id: String?) {
        val d = dati.value ?: return
        scelte.update { s ->
            when {
                s.kind != TxKind.EXPENSE -> s
                id == null -> s.copy(
                    debtPersonId = null,
                    accountId = if (s.accountId == s.debtPersonId) d.contoPredefinito() else s.accountId,
                )
                d.nomePersona(id, nuovePersone.value) == null -> s
                else -> s.copy(debtPersonId = id, accountId = id)
            }
        }
    }

    /**
     * Crea la persona [name] con i valori predefiniti (come da "Nuova persona") e la sceglie. Se una persona con quel nome
     * c'è già, sceglie quella.
     */
    fun addDebtPerson(name: String) {
        val d = dati.value ?: return
        viewModelScope.launch {
            val id = try {
                when (val esito = writer.createPerson(PersonData(name.trim()))) {
                    is PersonResult.Saved -> esito.id.also { nuova ->
                        db.accountDao().byId(nuova)?.let { p -> nuovePersone.update { it + p } }
                    }
                    PersonResult.NameTaken -> d.persone(nuovePersone.value).first
                        .firstOrNull { foldText(it.name) == foldText(name.trim()) }?.id
                    PersonResult.Failed -> null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: IllegalStateException) {
                // Database chiuso dal blocco
                null
            }
            if (id != null) selectDebtPerson(id)
        }
    }

    fun setHideAmount(v: Boolean) = scelte.update { it.copy(nascondi = v) }

    /** Tastierino dell'importo di arrivo (trasferimenti tra valute diverse). */
    fun destinationKey(c: Char) = scelte.update { it.copy(arrivo = (it.arrivo ?: AmountInput()).press(c)) }

    fun destinationBackspace() = scelte.update { it.copy(arrivo = (it.arrivo ?: AmountInput()).backspace()) }

    /** Fuso scelto a mano, in minuti: resta anche cambiando l'ora. */
    fun setUtcOffset(minutes: Int) = scelte.update { it.copy(fuso = minutes, fusoAuto = false) }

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
     * Modulo di modifica: sceglie il negozio, o lo toglie con un secondo tocco, per ogni tipo; per le uscite
     * è [selectPlace]. Negli altri tipi la categoria non cambia.
     */
    fun selectShop(id: String) {
        if (scelte.value.kind == TxKind.EXPENSE) return selectPlace(id)
        scelte.update { s -> s.copy(luogo = if (s.luogo == id) null else id, nuovoNome = null) }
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

    /** Un conto scelto a mano toglie la persona del Debito: con la persona il conto sarebbe il suo. */
    fun setAccount(id: String) = scelte.update { it.copy(accountId = id, debtPersonId = null) }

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
        if (editing || !ui.canSave || salvato) return null
        salvato = true
        val quando = quando(s)
        val tag = buildList {
            addAll(s.altriTag)
            addAll(s.tagScelti)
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
                utcOffsetMinutes = fusoDi(s, quando),
                newPlace = nuovoNegozio,
                hideAmount = s.nascondi,
                destinationAmountCents = ui.destinationInput?.cents.takeIf { s.kind == TxKind.TRANSFER },
                personId = s.debtPersonId.takeIf { ui.debtPersonName != null },
            ),
        )
        if (localId == null) salvato = false
        return localId
    }

    /**
     * Salva la modifica (spec §6.2): tutti i tag, anche quelli che il modulo non mostra, e la descrizione
     * "Cosa — nota". Null se non si può salvare, se non è una modifica o se il salvataggio è già partito;
     * con un esito diverso da OK si può riprovare.
     */
    suspend fun saveEdit(): EditResult? {
        val id = editLocalId ?: return null
        val d = dati.value ?: return null
        val s = scelte.value
        val ui = risolvi(d, s)
        if (!ui.canSave || salvato) return null
        salvato = true
        val quando = quando(s)
        val trasferimento = s.kind == TxKind.TRANSFER
        val nuovoNegozio = s.nuovoNome?.takeIf { s.luogo == NEW_PLACE_ID }?.let { nome -> d.gruppoLuogo?.let { NewPlace(nome, it) } }
        val esito = writer.modify(
            id,
            TransactionEdit(
                type = s.kind.code,
                categoryId = ui.categoryId!!,
                sourceAccountId = ui.accountId!!,
                destinationAccountId = ui.destinationAccountId.takeIf { trasferimento },
                sourceAmount = s.input.cents,
                destinationAmount = if (trasferimento) (ui.destinationInput ?: s.input).cents else null,
                time = quando,
                utcOffset = fusoDi(s, quando),
                tagIds = s.tagIds(),
                comment = Items.compose(s.item, s.note),
                hideAmount = s.nascondi,
                newPlace = nuovoNegozio,
            ),
        )
        if (esito != EditResult.OK) salvato = false
        return esito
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
            editLocalId: String? = null,
            personId: String? = null,
        ): ViewModelProvider.Factory = viewModelFactory {
            initializer { AmountViewModel(db, writer, clock, zone, prefill, initialKind, editLocalId, personId) }
        }
    }
}
