package it.finanze.app.ui.draft

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import it.finanze.app.data.local.LocalWriter
import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftField
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.DraftRepository
import it.finanze.app.draft.OpenDrafts
import it.finanze.app.draft.Kind
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.ReceiptPlan
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.DraftEngine
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.EngineOffline
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.OllamaException
import it.finanze.app.draft.engine.PcUnreachable
import it.finanze.app.draft.engine.toDraft
import it.finanze.app.draft.planReceipt
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

enum class DraftPhase { Reading, Thinking, Ready }

/** Una riga del diario dell'analisi: `running` finché il motore non passa al passo dopo. */
data class DiaryLine(val text: String, val running: Boolean)

/**
 * Stato della bozza. [diary] tiene gli ultimi 3 passi; [ocrLines] sono le righe lette dalla foto e [lit] gli indici di
 * quelle già capite; [lines] sono le righe capite finora, poi quelle della bozza. [draft] e [plan] ci sono solo a
 * analisi finita ([DraftPhase.Ready]). [notice] è un avviso per l'utente; [catalog] dà i nomi di conti, categorie,
 * persone e tag della bozza. [waiting]: il PC di casa non risponde e la bozza è salvata in attesa. [askCategory]: la
 * conferma ha trovato una spesa senza categoria, e la pagina apre Modifica.
 */
data class DraftUi(
    val phase: DraftPhase = DraftPhase.Thinking,
    val percent: Int = 0,
    val diary: List<DiaryLine> = emptyList(),
    val ocrLines: List<OcrLine> = emptyList(),
    val lit: Set<Int> = emptySet(),
    val lines: List<DraftLine> = emptyList(),
    val plan: ReceiptPlan? = null,
    val draft: Draft? = null,
    val notice: String? = null,
    val catalog: Catalog? = null,
    val waiting: Boolean = false,
    val askCategory: Boolean = false,
)

/**
 * Sessione di una bozza: fa girare il motore scelto da [engineFor] e, se fallisce un motore diverso da [fallback]
 * (Gemini senza rete, con un errore o senza chiave; il PC di casa con un errore vero), passa al motore del telefono.
 * Se il PC di casa non risponde la bozza si salva in attesa, senza passare al telefono: la riprova la coda o l'utente.
 * La bozza si salva a ogni riga capita e a ogni modifica; il risultato finale del motore sostituisce le righe capite
 * strada facendo. La bozza aperta sta in [open], così la coda non la tocca.
 * Al blocco la sessione svuota il ViewModel e l'analisi si ferma: [resume] la riprende dall'inizio, o mostra la bozza
 * se era già finita. Nulla si scrive fra le transazioni senza [confirm]. [clock] è in millisecondi.
 */
class DraftViewModel(
    private val engineFor: () -> DraftEngine,
    private val fallback: DraftEngine,
    private val catalog: suspend () -> Catalog,
    private val repo: DraftRepository,
    private val writer: LocalWriter,
    private val clock: () -> Long,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val open: OpenDrafts = OpenDrafts(),
) : ViewModel() {

    private val state = MutableStateFlow(DraftUi())
    val ui: StateFlow<DraftUi> = state.asStateFlow()

    /** La bozza aperta: id, frase, foto, l'elenco con cui è stata analizzata e quando è stata iniziata. */
    private class Session(val id: String, val phrase: String, val photoPath: String?, val catalog: Catalog, val now: Long)

    private var session: Session? = null

    /**
     * Id della bozza di questa sessione, noto da subito (anche prima che la foto sia salvata): serve a scartarla.
     * Finché è qui la bozza è in [open].
     */
    private var currentId: String? = null
        set(value) {
            field?.let(open::remove)
            value?.let(open::add)
            field = value
        }
    private var analysis: Job? = null
    private var saving: Job? = null

    /** Vero da quando parte una conferma: le modifiche si ignorano e una seconda conferma non fa nulla. */
    private var confirming = false

    private var started = false

    /**
     * Avvia la bozza solo la prima volta per questo ViewModel (uno per apertura della pagina): dopo una rotazione
     * la pagina riparte ma l'analisi in corso non si scarta né si rifà.
     */
    fun startOnce(photo: ByteArray?, phrase: String) {
        if (started) return
        started = true
        start(photo, phrase)
    }

    /** Riprende la bozza in sospeso [id] solo la prima volta per questo ViewModel, come [startOnce]. */
    fun resumeOnce(id: String, onPhone: Boolean = false) {
        if (started) return
        started = true
        resume(id, onPhone)
    }

    /** Scarta la bozza in corso, se c'è e non aspetta il PC, e ne inizia una nuova. */
    fun start(photo: ByteArray?, phrase: String) {
        val previous = takeOver(discard = !state.value.waiting)
        val id = newId()
        val now = clock()
        currentId = id
        analysis = viewModelScope.launch {
            previous()
            val path = photo?.let {
                try {
                    repo.savePhoto(id, it)
                } catch (e: IllegalStateException) {
                    Log.w(TAG, "Foto della bozza non salvata", e)
                    null
                } catch (e: IOException) {
                    Log.w(TAG, "Foto della bozza non salvata", e)
                    null
                }
            }
            analyze(id, photo, phrase, path, now)
        }
    }

    /**
     * Riprende la bozza [id]: la mostra se era finita, altrimenti rifà l'analisi dall'inizio con il motore scelto o,
     * con [onPhone], con quello del telefono.
     */
    fun resume(id: String, onPhone: Boolean = false) {
        analysis?.cancel()
        val pendingSave = saving
        currentId = id
        analysis = viewModelScope.launch {
            safely {
                // La bozza appena messa in attesa potrebbe non essere ancora salvata
                pendingSave?.join()
                val pending = repo.load(id) ?: return@safely
                val d = pending.draft
                val now = pending.startedAt ?: clock()
                if (pending.complete) {
                    session = Session(id, pending.phrase, d.photoPath, catalog(), now)
                    show(d, DraftUi(phase = DraftPhase.Ready, percent = 100))
                } else {
                    analyze(id, d.photoPath?.let(repo::photo), pending.phrase, d.photoPath, now, if (onPhone) fallback else null)
                }
            }
        }
    }

    /** "Riprova ora" sulla bozza in attesa del PC. */
    fun retry() {
        currentId?.let { resume(it) }
    }

    /** "Analizza sul telefono" sulla bozza in attesa del PC. */
    fun analyzeOnPhone() {
        currentId?.let { resume(it, onPhone = true) }
    }

    /** Ferma l'analisi e scarta bozza e foto. */
    fun cancel() {
        val discard = takeOver(discard = true)
        state.value = DraftUi()
        viewModelScope.launch { discard() }
    }

    /** Chiude la pagina lasciando la bozza com'è: una bozza in attesa del PC resta in attesa. */
    fun leave() {
        val close = takeOver(discard = false)
        state.value = DraftUi()
        viewModelScope.launch { close() }
    }

    override fun onCleared() {
        currentId = null
    }

    /**
     * Stacca la sessione in corso e restituisce come chiuderla: fermare l'analisi, aspettare i salvataggi e, con
     * [discard], scartare bozza e foto, anche se la foto si stava ancora salvando.
     */
    private fun takeOver(discard: Boolean): suspend () -> Unit {
        val running = analysis
        val pendingSave = saving
        val id = currentId
        session = null
        currentId = null
        analysis = null
        return {
            running?.cancelAndJoin()
            pendingSave?.join()
            if (id != null && discard) repo.discard(id)
        }
    }

    fun setRole(lineIdx: Int, role: LineRole, people: List<PersonRef>, shares: List<Int>, paidBy: PersonRef?) = edit { d ->
        d.copy(
            lines = d.lines.mapIndexed { i, l ->
                if (i == lineIdx) l.copy(role = role, people = people, shares = shares, paidBy = paidBy) else l
            },
        )
    }

    /** Modifica la bozza pronta e la salva; durante una conferma non fa nulla. */
    fun edit(transform: (Draft) -> Draft) {
        if (confirming) return
        val s = session ?: return
        val d = state.value.draft ?: return
        val next = transform(d)
        // Una modifica risponde all'avviso della conferma (per esempio la categoria scelta)
        show(next, state.value.copy(notice = null, askCategory = false))
        persist(next, s, complete = true)
    }

    /**
     * Registra la bozza: le transazioni del piano vanno in coda e la bozza si cancella. Restituisce l'id del gruppo,
     * o null se non c'è una bozza pronta, una conferma è già in corso, l'app è bloccata, il salvataggio non riesce o
     * manca la categoria (allora [DraftUi.askCategory]).
     */
    suspend fun confirm(): String? {
        if (confirming) return null
        val s = state.value
        val d = s.draft ?: return null
        val plan = s.plan ?: return null
        // Una spesa senza categoria non si può registrare: lo si dice e si apre Modifica
        if (plan.txs.any { it.kind == Kind.EXPENSE && it.categoryId == null }) {
            state.update { it.copy(notice = CHOOSE_CATEGORY, askCategory = true) }
            return null
        }
        confirming = true
        try {
            analysis?.cancelAndJoin()
            saving?.join()
            // Da qui la sessione non esiste più: nessun salvataggio può riscrivere la bozza che saveReceipt cancella
            val open = session
            val id = currentId
            session = null
            currentId = null
            val timeMs = d.time ?: clock()
            val offset = ZoneId.systemDefault().rules.getOffset(Instant.ofEpochMilli(timeMs)).totalSeconds / 60
            val groupId = try {
                writer.saveReceipt(plan, d, timeMs / 1000, offset)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Bozza non registrata", e)
                state.update { it.copy(notice = NOT_SAVED) }
                null
            }
            if (groupId == null) {
                // Niente scritto: la bozza resta aperta e si può riprovare
                session = open
                currentId = id
                return null
            }
            state.value = DraftUi()
            return groupId
        } finally {
            confirming = false
        }
    }

    /** Analizza con [engine], o con il motore scelto se null; [now] è quando la bozza è stata iniziata. */
    private suspend fun analyze(
        id: String,
        photo: ByteArray?,
        phrase: String,
        photoPath: String?,
        now: Long,
        engine: DraftEngine? = null,
    ) = safely {
        val cat = catalog()
        val s = Session(id, phrase, photoPath, cat, now)
        session = s
        state.value = DraftUi(phase = if (photo != null) DraftPhase.Reading else DraftPhase.Thinking)
        // Salvata subito, con foto e frase: se l'app si blocca prima della prima riga capita, la bozza si riprende
        persist(partial(s, emptyList()), s, complete = false)
        val primary = engine ?: engineFor()
        val failure = runEngine(primary, s, photo, now) ?: return@safely
        Log.w(TAG, "Motore ${primary.name} non riuscito", failure)
        if (primary === fallback) return@safely failed()
        if (failure is PcUnreachable) return@safely waitForPc(s)
        diary(
            when (failure) {
                is EngineOffline -> OFFLINE
                is OllamaException -> "PC di casa: ${failure.message}; analisi sul telefono"
                else -> "${primary.name} non disponibile: analisi sul telefono"
            },
        )
        state.update { it.copy(lines = emptyList(), lit = emptySet(), percent = 0) }
        runEngine(fallback, s, photo, now)?.let {
            Log.w(TAG, "Motore ${fallback.name} non riuscito", it)
            failed()
        }
    }

    /** [block], con ogni errore che non sia del motore (elenco, foto, bozza illeggibile, conti) chiuso in [failed]. */
    private suspend fun safely(block: suspend () -> Unit) = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Log.w(TAG, "Analisi della bozza interrotta", e)
        failed()
    }

    /**
     * Fa girare [engine] fino in fondo; restituisce l'errore del motore, o null se è andato bene. Gli errori nel
     * trattare gli eventi non sono del motore e passano, come la cancellazione.
     */
    private suspend fun runEngine(engine: DraftEngine, s: Session, photo: ByteArray?, now: Long): Throwable? {
        var failure: Throwable? = null
        engine.run(photo, s.phrase, now, s.catalog)
            .catch { e -> if (e is CancellationException || e !is Exception) throw e else failure = e }
            .collect { on(it, s, now) }
        return failure
    }

    private fun on(event: EngineEvent, s: Session, now: Long) {
        if (event !is EngineEvent.LineRead) {
            state.update {
                val reading = it.phase == DraftPhase.Reading
                if (reading && (it.ocrLines.isNotEmpty() || event is EngineEvent.LineParsed)) it.copy(phase = DraftPhase.Thinking) else it
            }
        }
        when (event) {
            is EngineEvent.LineRead -> state.update { it.copy(ocrLines = it.ocrLines + event.line) }
            is EngineEvent.Diary -> diary(event.text)
            is EngineEvent.Progress -> state.update { it.copy(percent = maxOf(it.percent, event.percent)) }
            is EngineEvent.LineParsed -> {
                state.update { ui ->
                    val match = ui.ocrLines.indices.firstOrNull { i ->
                        i !in ui.lit && ui.ocrLines[i].text.contains(event.line.text, ignoreCase = true)
                    }
                    ui.copy(lines = ui.lines + event.line, lit = if (match == null) ui.lit else ui.lit + match)
                }
                persist(partial(s, state.value.lines), s, complete = false)
            }
            is EngineEvent.Done -> {
                val d = event.output.toDraft(s.catalog, s.id, s.photoPath, now)
                show(d, state.value.copy(phase = DraftPhase.Ready, percent = 100, diary = state.value.diary.map { it.copy(running = false) }))
                persist(d, s, complete = true)
            }
        }
    }

    private fun diary(text: String) = state.update { ui ->
        ui.copy(diary = (ui.diary.map { it.copy(running = false) } + DiaryLine(text, running = true)).takeLast(MAX_DIARY))
    }

    /** Il PC non risponde: la bozza, con foto e frase, si salva in attesa e la pagina lo dice. */
    private fun waitForPc(s: Session) {
        diary(WAITING)
        state.update { ui ->
            ui.copy(
                phase = DraftPhase.Ready,
                waiting = true,
                percent = 0,
                lines = emptyList(),
                lit = emptySet(),
                diary = ui.diary.map { it.copy(running = false) },
            )
        }
        persist(partial(s, emptyList()), s, complete = false, waiting = true)
    }

    private fun failed() = state.update { ui ->
        ui.copy(phase = DraftPhase.Ready, diary = ui.diary.map { it.copy(running = false) }, notice = FAILED)
    }

    /** Mostra [d] con il suo piano sopra [base]. */
    private fun show(d: Draft, base: DraftUi) {
        val userAccount = d.accountId ?: session?.catalog?.defaultAccountId ?: return
        state.value = base.copy(draft = d, lines = d.lines, plan = planReceipt(d, userAccount), catalog = session?.catalog)
    }

    /** La bozza a metà analisi: le righe capite finora, tutto il resto incerto. */
    private fun partial(s: Session, lines: List<DraftLine>) = Draft(
        id = s.id,
        place = null,
        placeTagId = null,
        time = null,
        receiptTotalCents = null,
        lines = lines,
        categoryId = null,
        accountId = s.catalog.defaultAccountId,
        tagIds = emptyList(),
        uncertain = setOf(DraftField.PLACE, DraftField.TIME, DraftField.CATEGORY),
        photoPath = s.photoPath,
    )

    /** Salva in ordine: ogni salvataggio aspetta il precedente. */
    private fun persist(d: Draft, s: Session, complete: Boolean, waiting: Boolean = false) {
        val previous = saving
        saving = viewModelScope.launch {
            previous?.join()
            repo.save(d, s.phrase, complete, waiting, startedAt = s.now)
        }
    }

    private companion object {
        const val TAG = "Bozza"
        const val MAX_DIARY = 3
        const val OFFLINE = "Senza rete: analisi sul telefono"
        const val WAITING = "PC di casa non raggiungibile: la bozza aspetta"
        const val FAILED = "Analisi non riuscita"
        const val NOT_SAVED = "Non è stato possibile salvare la bozza: riprova"
        const val CHOOSE_CATEGORY = "Scegli la categoria"
    }
}
