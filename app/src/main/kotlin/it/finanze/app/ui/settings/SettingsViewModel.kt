package it.finanze.app.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import it.finanze.app.AppContainer
import it.finanze.app.data.local.AccountEntity
import it.finanze.app.data.local.CategoryEntity
import it.finanze.app.data.local.FinanzeDatabase
import it.finanze.app.data.local.ImageKind
import it.finanze.app.images.ImageStore
import it.finanze.app.session.SessionStatus
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlin.math.roundToLong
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
import it.finanze.app.draft.engine.OllamaEngine
import it.finanze.app.draft.engine.OllamaException
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.draft.engine.ollamaUrlProblem
import it.finanze.app.prefs.UserPrefs
import it.finanze.app.security.SecretError
import it.finanze.app.security.SecretStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import it.finanze.app.sync.PullSync
import it.finanze.app.ui.components.TxKind
import it.finanze.app.ui.shell.ERROR_STATUSES
import it.finanze.app.ui.transactions.DetailRefs
import it.finanze.app.ui.transactions.Riferimenti as TxRiferimenti
import it.finanze.app.ui.transactions.buildTxRow
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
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
    /** Sessione web: serve a foto e icone personalizzate. */
    val session: SessionStatus = SessionStatus.None,
    /** Giorni di foto tenuti sul telefono (0 = sempre). */
    val photoDays: Int = 60,
    /** Spazio occupato dalle foto salvate. */
    val photoBytes: Long = 0,
)

/**
 * Motore della bozza nelle impostazioni del modello: [engine] è quello in uso, [askWarning] chiede di accettare l'avviso
 * prima di passare a Gemini (solo la prima volta), [hasKey] dice se la chiave di Gemini è salvata.
 */
data class GeminiUi(val engine: String, val askWarning: Boolean = false, val hasKey: Boolean = false, val message: String? = null)

/**
 * Il PC di casa nelle impostazioni del modello: i campi salvati, se il valore dell'header è salvato, se il modello
 * legge le immagini (dall'ultima prova), una prova in corso e l'esito dell'ultima operazione.
 */
data class OllamaUi(
    val url: String,
    val model: String,
    val headerName: String,
    val hasHeader: Boolean,
    val vision: Boolean,
    val testing: Boolean = false,
    val message: String? = null,
)

/** Quello che serve alle impostazioni del PC di casa: il motore con le preferenze salvate e il valore dell'header. */
interface OllamaAccess {
    fun engine(): OllamaEngine?
    fun hasHeader(): Boolean

    /** Salva il valore dell'header; vuoto lo cancella. Può lanciare SecretError. */
    fun saveHeader(value: String)
}

private val FormatoScadenza = DateTimeFormatter.ofPattern("d MMM", Locale.ITALIAN)

/** Riga di stato dell'account web: "Accesso come Mirko · scade il 3 gen", "Non hai fatto l'accesso" o "Accesso scaduto". */
fun accountLine(status: SessionStatus, zone: ZoneId): String = when (status) {
    is SessionStatus.Valid -> {
        val nome = status.nickname.ifBlank { status.username }
        val scade = FormatoScadenza.format(Instant.ofEpochSecond(status.expiresAt).atZone(zone)).replace(".", "")
        "Accesso come $nome · scade il $scade"
    }
    SessionStatus.None -> "Non hai fatto l'accesso"
    SessionStatus.Expired -> "Accesso scaduto"
}

/** Spazio leggibile in MB (1 MB = 1.048.576 byte): una cifra decimale sotto i 10 MB, interi sopra. */
fun formatBytes(bytes: Long): String {
    val mb = bytes / 1_048_576.0
    return when {
        bytes == 0L -> "0 MB"
        mb < 9.95 -> String.format(Locale.ITALIAN, "%.1f MB", mb)
        else -> "${mb.roundToLong()} MB"
    }
}

/** Una transazione ferma in coda: [reason] è il motivo dell'errore, "Conflitto" per i conflitti. */
data class SyncProblem(val localId: String, val title: String, val reason: String, val conflict: Boolean)

private data class Preferenze(val lock: Int, val undo: Int, val ridotte: Boolean, val fuso: Boolean)

private data class Account(val session: SessionStatus, val photoDays: Int, val photoBytes: Long)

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
    private val images: ImageStore,
    sessionStatus: StateFlow<SessionStatus>,
    private val uscita: suspend () -> Unit,
    private val requestImages: () -> Unit,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val zone: ZoneId = ZoneId.of("Europe/Rome"),
    private val secrets: SecretStore? = null,
    private val ollamaAccess: OllamaAccess? = null,
) : ViewModel() {

    private val meta = db.metadataDao()

    private val geminiState = MutableStateFlow(GeminiUi(prefs.engine, hasKey = hasGeminiKey()))

    /** Motore, avviso e chiave di Gemini; cambia solo con i metodi qui sotto. */
    val gemini: StateFlow<GeminiUi> = geminiState.asStateFlow()

    private val ollamaState = MutableStateFlow(
        OllamaUi(prefs.ollamaUrl, prefs.ollamaModel, prefs.ollamaHeaderName, ollamaAccess?.hasHeader() == true, prefs.ollamaVision),
    )

    /** Indirizzo, modello e header del PC di casa; cambia solo con i metodi qui sotto. */
    val ollama: StateFlow<OllamaUi> = ollamaState.asStateFlow()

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

    private val account = combine(
        sessionStatus,
        prefs.changes.map { prefs.photoRetentionDays },
        images.version.flatMapLatest { flow { emit(db.cachedImageDao().totalBytes(ImageKind.PICTURE)) } },
        ::Account,
    )

    val ui: StateFlow<SettingsUi> = combine(preferenze, riferimenti, scelte, storico, combine(sync, account, ::Pair)) { p, rif, (fissate, senzaTocco, predefinito), stor, (s, acc) ->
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
            session = acc.session,
            photoDays = acc.photoDays,
            photoBytes = acc.photoBytes,
        )
    }.catch {
        // Database chiuso dal blocco: resta l'ultimo stato, la pagina se ne sta andando
    }.stateIn(
        viewModelScope,
        SharingStarted.Eagerly,
        SettingsUi(prefs.lockTimeoutSeconds, prefs.undoSeconds, prefs.reducedMotion, prefs.showTimeZone, session = sessionStatus.value, photoDays = prefs.photoRetentionDays),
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

    /** Cambia la durata delle foto e fa partire un giro di immagini (il nuovo limite vale subito). */
    fun setRetention(days: Int) {
        prefs.photoRetentionDays = days
        requestImages()
    }

    /** Cancella le foto salvate (file e indice); le icone restano. Si riscaricano alla prossima sincronizzazione. */
    fun clearPictures() {
        viewModelScope.launch {
            // Prima le righe dell'indice, poi i file: il cambio di versione dell'archivio rilegge lo spazio a righe già tolte
            db.cachedImageDao().deleteKind(ImageKind.PICTURE)
            images.deleteAll(ImageKind.PICTURE)
        }
    }

    /** Esce dall'account web (le foto salvate restano) e poi chiama [onLoggedOut]. */
    fun logout(onLoggedOut: () -> Unit) {
        viewModelScope.launch {
            try {
                uscita()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // L'uscita sul server non riuscita non deve lasciare l'utente nelle Impostazioni
            }
            onLoggedOut()
        }
    }

    /** Sceglie il motore; Gemini, la prima volta, aspetta che l'utente accetti l'avviso. */
    fun setEngine(engine: String) {
        if (engine == UserPrefs.ENGINE_GEMINI && !prefs.geminiWarningAccepted) {
            geminiState.update { it.copy(askWarning = true) }
            return
        }
        prefs.engine = engine
        geminiState.update { it.copy(engine = engine, askWarning = false) }
    }

    /** L'utente ha letto l'avviso: da qui Gemini è il motore e l'avviso non si chiede più. */
    fun acceptGeminiWarning() {
        prefs.geminiWarningAccepted = true
        setEngine(UserPrefs.ENGINE_GEMINI)
    }

    fun dismissGeminiWarning() = geminiState.update { it.copy(askWarning = false) }

    /** Salva la chiave di Gemini cifrata; una chiave vuota la cancella. */
    fun saveGeminiKey(key: String) {
        val s = secrets ?: return
        val messaggio = try {
            if (key.isBlank()) s.clearGeminiKey() else s.saveGeminiKey(key.trim())
            null
        } catch (_: SecretError) {
            if (key.isBlank()) "Chiave non cancellata: riprova" else "Chiave non salvata: riprova"
        }
        geminiState.update { it.copy(hasKey = hasGeminiKey(), message = messaggio) }
    }

    private fun hasGeminiKey(): Boolean = try {
        secrets?.loadGeminiKey() != null
    } catch (_: SecretError) {
        false
    }

    /**
     * Salva indirizzo, modello e nome dell'header del PC di casa, e il valore dell'header se scritto. Un indirizzo non
     * ammesso o un modello mancante non salvano nulla. Con un indirizzo o un modello nuovi, "legge le immagini" torna
     * falso fino alla prossima prova. Restituisce se è andato tutto bene.
     */
    fun saveOllama(url: String, model: String, headerName: String, headerValue: String): Boolean {
        val problema = ollamaUrlProblem(url) ?: "Manca il modello".takeIf { model.isBlank() }
        if (problema != null) {
            ollamaState.update { it.copy(message = problema) }
            return false
        }
        if (url.trim() != prefs.ollamaUrl || model.trim() != prefs.ollamaModel) prefs.ollamaVision = false
        prefs.ollamaUrl = url.trim()
        prefs.ollamaModel = model.trim()
        prefs.ollamaHeaderName = headerName.trim()
        val errore = if (headerValue.isBlank()) null else saveHeader(headerValue)
        ollamaState.update {
            it.copy(
                url = prefs.ollamaUrl, model = prefs.ollamaModel, headerName = prefs.ollamaHeaderName,
                hasHeader = ollamaAccess?.hasHeader() == true, vision = prefs.ollamaVision, message = errore ?: "Salvato",
            )
        }
        return errore == null
    }

    /** Cancella il valore dell'header di accesso. */
    fun clearOllamaHeader() {
        val errore = saveHeader("")
        ollamaState.update { it.copy(hasHeader = ollamaAccess?.hasHeader() == true, message = errore ?: "Valore cancellato") }
    }

    private fun saveHeader(value: String): String? {
        val access = ollamaAccess ?: return null
        return try {
            access.saveHeader(value)
            null
        } catch (_: SecretError) {
            if (value.isBlank()) "Valore non cancellato: riprova" else "Valore non salvato: riprova"
        }
    }

    /**
     * "Prova collegamento": salva i campi, chiede al PC se il modello c'è e se legge le immagini, e se lo ricorda.
     * Restituisce se i campi sono stati salvati.
     */
    fun testOllama(url: String, model: String, headerName: String, headerValue: String): Boolean {
        if (ollamaState.value.testing || !saveOllama(url, model, headerName, headerValue)) return false
        val engine = ollamaAccess?.engine() ?: return true
        ollamaState.update { it.copy(testing = true, message = "Prova in corso…") }
        viewModelScope.launch {
            val esito = try {
                val r = engine.probe()
                if (r.modelFound) prefs.ollamaVision = r.vision
                when {
                    !r.modelFound -> "Modello non trovato sul PC"
                    r.vision -> "Collegato · il modello legge le immagini"
                    else -> "Collegato · il modello non legge le immagini"
                }
            } catch (_: PcUnreachable) {
                "PC non raggiungibile"
            } catch (e: OllamaException) {
                "PC di casa: ${e.message}"
            }
            ollamaState.update { it.copy(testing = false, vision = prefs.ollamaVision, message = esito) }
        }
        return true
    }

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
        fun factory(db: FinanzeDatabase, container: AppContainer): ViewModelProvider.Factory = viewModelFactory {
            initializer {
                SettingsViewModel(
                    db, container.prefs, container.images, container.sessions.status,
                    uscita = container.sessions::logout, requestImages = container::requestImages,
                    secrets = container.secrets,
                    ollamaAccess = container.ollamaAccess,
                )
            }
        }
    }
}
