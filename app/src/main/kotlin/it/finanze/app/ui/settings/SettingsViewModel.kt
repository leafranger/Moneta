package it.finanze.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.MetaKeys
import it.finanze.app.data.local.OutboxOp
import it.finanze.app.data.local.OutboxStatus
import it.finanze.app.data.local.StoppedRow
import it.finanze.app.data.local.SyncStatus
import it.finanze.app.data.local.TagEntity
import it.finanze.app.data.local.TagGroupEntity
import it.finanze.app.data.local.TemplateEntity
import it.finanze.app.domain.Places
import it.finanze.app.domain.QuickEntries
import it.finanze.app.domain.QuickEntry
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.sync.PullSync
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.shell.ERROR_STATUSES
import it.finanze.app.ui.transactions.DetailRefs
import it.finanze.app.ui.transactions.Riferimenti as TxRiferimenti
import it.finanze.app.ui.transactions.buildTxRow
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Stato delle Impostazioni. [entries] sono le abituali di tutti i tipi, nell'ordine di Inserisci;
 * [lastPull] in secondi Unix; [problems] sono le transazioni in errore o in conflitto.
 */
data class SettingsUi(
    val lockSeconds: Int,
    val undoSeconds: Int,
    val reducedMotion: Boolean,
    /** Riga del fuso orario nei moduli (spenta di serie). */
    val showTimeZone: Boolean = false,
    val entries: List<QuickEntry> = emptyList(),
    val accounts: List<AccountEntity> = emptyList(),
    val defaultAccountId: String? = null,
    val lastPull: Long? = null,
    val pending: Int = 0,
    val problems: Int = 0,
    /** Le transazioni ferme in coda (errore, da controllare, conflitto), nell'ordine della coda. */
    val problemList: List<SyncProblem> = emptyList(),
    /** Negozi nuovi ancora da creare sul server. */
    val pendingPlaces: Int = 0,
    /** Ultimo errore di invio, "spesa: motivo"; null se l'ultimo giro è andato bene. */
    val lastPushError: String? = null,
)

/** Una transazione ferma in coda: [reason] è il motivo dell'errore, "Conflitto" per i conflitti. */
data class SyncProblem(val localId: String, val title: String, val reason: String, val conflict: Boolean)

private data class Preferenze(val lock: Int, val undo: Int, val ridotte: Boolean, val fuso: Boolean)

private data class Riferimenti(
    val categories: List<CategoryEntity>,
    val tags: List<TagEntity>,
    val groups: List<TagGroupEntity>,
    val templates: List<TemplateEntity>,
    val accounts: List<AccountEntity>,
)

private data class Sync(
    val lastPull: Long?,
    val pending: Int,
    val problems: Int,
    val pendingPlaces: Int,
    val lastPushError: String?,
    val ferme: List<StoppedRow> = emptyList(),
)

private fun csv(s: String?) = s.orEmpty().split(',').filter { it.isNotEmpty() }

/**
 * Impostazioni (spec §8.8): le scelte del telefono vanno in [UserPrefs], quelle che citano conti
 * o abituali nei metadati cifrati del database. [clock] in millisecondi epoch.
 */
class SettingsViewModel(
    private val db: FinanzeDatabase,
    private val prefs: UserPrefs,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
) : ViewModel() {

    private val meta = db.metadataDao()

    private val preferenze = prefs.changes.map { Preferenze(prefs.lockTimeoutSeconds, prefs.undoSeconds, prefs.reducedMotion, prefs.showTimeZone) }

    private val riferimenti = combine(
        db.categoryDao().observeAll(),
        db.tagDao().observeAll(),
        db.tagDao().observeGroups(),
        db.templateDao().observeAll(),
        db.accountDao().observeAll(),
        ::Riferimenti,
    )

    private val scelte = combine(
        meta.observe(MetaKeys.PINNED_QUICK),
        meta.observe(MetaKeys.NO_DIRECT_SAVE),
        meta.observe(MetaKeys.DEFAULT_ACCOUNT),
    ) { fissate, senzaTocco, predefinito -> Triple(csv(fissate), csv(senzaTocco).toSet(), predefinito) }

    // La finestra delle abituali si calcola alla creazione: il ViewModel vive nell'archivio della
    // pagina e si ricrea a ogni apertura delle Impostazioni
    private val storico = db.transactionDao()
        .observeBetween(clock() / 1000 - Places.GIORNI_FINESTRA * 86_400L, Long.MAX_VALUE)

    private val sync = combine(
        combine(
            meta.observe(PullSync.KEY_LAST_PULL),
            db.transactionDao().observePendingCount(),
            db.transactionDao().observeCountIn(ERROR_STATUSES + SyncStatus.CONFLICT),
            db.outboxDao().observeActiveCount(OutboxOp.CREATE_TAG),
            meta.observe(MetaKeys.LAST_PUSH_ERROR),
        ) { ultimo, inCoda, problemi, negozi, errore -> Sync(ultimo?.toLongOrNull(), inCoda, problemi, negozi, errore) },
        db.outboxDao().observeStopped(),
    ) { s, ferme -> s.copy(ferme = ferme) }

    val ui: StateFlow<SettingsUi> = combine(preferenze, riferimenti, scelte, storico, sync) { p, rif, (fissate, senzaTocco, predefinito), stor, s ->
        val adesso = clock() / 1000
        val gruppo = Places.groupId(rif.groups)
        val luoghi = rif.tags.filter { it.groupId == gruppo }.map { it.id }.toSet()
        val voci = TxKind.entries.flatMap { k ->
            QuickEntries.build(
                templates = rif.templates,
                history = stor,
                categories = rif.categories,
                tags = rif.tags,
                placeIds = luoghi,
                type = k.code,
                hour = Instant.ofEpochSecond(adesso).atZone(zone).hour,
                zone = zone,
                pinned = fissate,
                noDirectSave = senzaTocco,
                now = adesso,
            )
        }
        SettingsUi(
            lockSeconds = p.lock,
            undoSeconds = p.undo,
            reducedMotion = p.ridotte,
            showTimeZone = p.fuso,
            entries = voci,
            accounts = rif.accounts.filterNot { it.hidden },
            defaultAccountId = predefinito,
            lastPull = s.lastPull,
            pending = s.pending,
            problems = s.problems,
            problemList = elencoProblemi(s.ferme, rif),
            pendingPlaces = s.pendingPlaces,
            lastPushError = s.lastPushError,
        )
    }.catch {
        // Database chiuso dal blocco: resta l'ultimo stato, la pagina se ne sta andando
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        SettingsUi(prefs.lockTimeoutSeconds, prefs.undoSeconds, prefs.reducedMotion, prefs.showTimeZone),
    )

    private fun elencoProblemi(ferme: List<StoppedRow>, rif: Riferimenti): List<SyncProblem> {
        val refs = DetailRefs(rif.categories, rif.accounts, rif.tags, rif.groups)
        val ind = TxRiferimenti(refs)
        return ferme.map { f ->
            val conflitto = f.outStatus == OutboxStatus.CONFLICT
            val titolo = buildTxRow(f.tx, ind.nomiCategoria, ind.conti, ind.nomiTag, ind.luoghi, nodi = ind.nodi).title
            val motivo = when {
                conflitto -> "Conflitto"
                f.outError != null -> f.outError
                f.outStatus == OutboxStatus.NEEDS_REVIEW -> "Esito sconosciuto, da controllare"
                else -> "Non inviata"
            }
            SyncProblem(f.tx.localId, titolo, motivo, conflitto)
        }
    }

    fun setLockTimeout(seconds: Int) {
        prefs.lockTimeoutSeconds = seconds
    }

    fun setUndoSeconds(seconds: Int) {
        prefs.undoSeconds = seconds
    }

    fun setReducedMotion(enabled: Boolean) {
        prefs.reducedMotion = enabled
    }

    fun setShowTimeZone(v: Boolean) {
        prefs.showTimeZone = v
    }

    /** Fissa l'abituale in fondo alle fissate, o la sblocca se lo era già. */
    fun togglePinned(key: String) = aggiornaElenco(MetaKeys.PINNED_QUICK) { if (key in it) it - key else it + key }

    /** Salvataggio con un tocco sì/no: l'elenco salvato è quello delle abituali che aprono il tastierino. */
    fun setDirectSave(key: String, enabled: Boolean) =
        aggiornaElenco(MetaKeys.NO_DIRECT_SAVE) { if (enabled) it - key else (it - key) + key }

    fun setDefaultAccount(id: String) {
        viewModelScope.launch { meta.put(MetaKeys.DEFAULT_ACCOUNT, id) }
    }

    private fun aggiornaElenco(chiave: String, cambia: (List<String>) -> List<String>) {
        viewModelScope.launch {
            meta.put(chiave, cambia(csv(meta.get(chiave))).joinToString(","))
        }
    }

    companion object {
        /** Fabbrica per la shell, da passare a viewModel(factory = ...). */
        fun factory(db: FinanzeDatabase, prefs: UserPrefs): ViewModelProvider.Factory = viewModelFactory {
            initializer { SettingsViewModel(db, prefs) }
        }
    }
}
