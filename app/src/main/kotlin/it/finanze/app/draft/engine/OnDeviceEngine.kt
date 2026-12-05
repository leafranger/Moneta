package it.finanze.app.draft.engine

import android.util.Log
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Un modello di testo: dal prompt, la risposta a pezzi man mano che la genera. */
interface LlmRuntime {
    suspend fun generate(prompt: String): Flow<String>
}

/** Dove gira il modello: la GPU (OpenCL) è molto più veloce, il processore va sempre. */
enum class LlmBackend { GPU, CPU }

/**
 * Prova i backend nell'ordine e restituisce il primo che si carica, con il suo nome. Se nessuno si carica rilancia
 * l'ultimo errore, con i precedenti allegati. Cancellazione e memoria esaurita passano subito.
 */
internal fun <E> loadFirst(order: List<LlmBackend>, load: (LlmBackend) -> E): Pair<E, LlmBackend> {
    require(order.isNotEmpty()) { "Nessun backend da provare" }
    val errors = mutableListOf<Throwable>()
    for (backend in order) {
        try {
            return load(backend) to backend
        } catch (e: Throwable) {
            // Anche gli Error: una libreria nativa che manca (UnsatisfiedLinkError) non deve impedire il ripiego
            rethrowIfFatal(e)
            errors += e
        }
    }
    throw errors.last().apply { errors.dropLast(1).forEach { addSuppressed(it) } }
}

/** Errori da non trattenere: la cancellazione delle coroutine e la memoria esaurita. */
private fun rethrowIfFatal(t: Throwable) {
    if (t is CancellationException || t is OutOfMemoryError) throw t
}

/**
 * LiteRT-LM: carica il modello alla prima richiesta e apre una conversazione nuova per ognuna. Con [preferred] GPU
 * prova la GPU e, se non si carica, il processore. [cacheDir] tiene i file preparati al primo caricamento.
 */
class LiteRtRuntime(
    private val modelPath: String,
    private val cacheDir: String? = null,
    private val preferred: LlmBackend = LlmBackend.GPU,
    private val generationTimeoutMs: Long = 120_000,
) : LlmRuntime, AutoCloseable {
    private var engine: Engine? = null

    /** Il backend in uso, dopo il caricamento. */
    @Volatile
    var backend: LlmBackend? = null
        private set

    /** Carica il modello se non è già caricato e dice dove gira. Blocca per qualche secondo: fuori dal thread principale. */
    suspend fun load(): LlmBackend {
        engine()
        return backend!!
    }

    private suspend fun engine(): Engine = withContext(Dispatchers.Default) {
        synchronized(this@LiteRtRuntime) {
            engine ?: run {
                val order = if (preferred == LlmBackend.GPU) listOf(LlmBackend.GPU, LlmBackend.CPU) else listOf(LlmBackend.CPU)
                val (loaded, used) = loadFirst(order) { b ->
                    val native = if (b == LlmBackend.GPU) Backend.GPU() else Backend.CPU()
                    Engine(EngineConfig(modelPath = modelPath, backend = native, maxNumTokens = MAX_TOKENS, cacheDir = cacheDir))
                        .also { e ->
                            try {
                                e.initialize()
                            } catch (t: Throwable) {
                                rethrowIfFatal(t)
                                runCatching { e.close() }
                                Log.w(TAG, "Modello non caricato su $b", t)
                                throw t
                            }
                        }
                }
                Log.i(TAG, "Modello caricato su $used")
                backend = used
                engine = loaded
                loaded
            }
        }
    }

    /** I token dell'ultima conversazione (prompt più risposta), se il runtime li ha dati. */
    @Volatile
    var lastTokenCount: Int? = null
        private set

    /** Una conversazione alla volta: la nuova si apre solo dopo la chiusura della precedente. */
    private val gate = Semaphore(1)

    /** Interruzione e chiusura delle conversazioni, fuori da chi legge la risposta. */
    private val cleanup = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override suspend fun generate(prompt: String): Flow<String> {
        val engine = engine()
        lastTokenCount = null
        // topK 1: sempre il token più probabile, così la stessa domanda dà la stessa risposta
        val config = ConversationConfig(
            samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0),
            maxOutputToken = MAX_OUTPUT_TOKENS,
        )
        return streamChat(
            open = { LiteRtChat(engine.createConversation(config)) },
            prompt = prompt,
            gate = gate,
            timeoutMs = generationTimeoutMs,
            cleanup = cleanup,
            onFinished = { lastTokenCount = it },
            log = { text, error -> if (error == null) Log.i(TAG, text) else Log.w(TAG, text, error) },
        ).flowOn(Dispatchers.Default)
    }

    /** Aspetta che l'ultima conversazione sia chiusa, al massimo [timeoutMs]; false se non lo è ancora. */
    suspend fun awaitIdle(timeoutMs: Long = 5_000): Boolean = withTimeoutOrNull(timeoutMs) {
        gate.acquire()
        gate.release()
    } != null

    override fun close() {
        // Prima la conversazione in corso, se c'è; il motore si chiude comunque
        runBlocking { awaitIdle() }
        synchronized(this) {
            engine?.close()
            engine = null
            backend = null
        }
        cleanup.cancel()
    }

    private companion object {
        const val TAG = "LiteRtRuntime"

        /** Prompt (istruzioni, elenco, esempi, righe) più risposta; il banco registra quanti ne usa davvero. */
        const val MAX_TOKENS = 4096

        /** Una bozza di 20 righe sta in circa 800 token: oltre, la risposta è andata fuori strada. */
        const val MAX_OUTPUT_TOKENS = 1536
    }
}

/** Una `Conversation` di LiteRT-LM come [ChatHandle]. */
private class LiteRtChat(private val conversation: Conversation) : ChatHandle {
    override fun start(prompt: String, onText: (String) -> Unit, onDone: () -> Unit, onError: (Throwable) -> Unit) {
        val finished = onDone
        val failed = onError
        conversation.sendMessageAsync(prompt, object : MessageCallback {
            override fun onMessage(message: Message) {
                val text = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                if (text.isNotEmpty()) onText(text)
            }

            override fun onDone() = finished()

            override fun onError(throwable: Throwable) = failed(throwable)
        })
    }

    override fun cancel() = conversation.cancelProcess()

    override fun tokenCount(): Int = conversation.getTokenCount()

    override fun close() = conversation.close()
}

/**
 * Il motore del telefono: ML Kit legge le righe della foto, poi il modello locale le interpreta insieme alla frase.
 * Senza modello, con un errore, una risposta illeggibile o oltre [timeoutMs], la bozza la fa il parser a regole.
 */
class OnDeviceEngine(
    private val ocr: suspend (ByteArray) -> List<OcrLine>,
    private val runtime: () -> LlmRuntime?,
    private val rules: RuleParser,
    private val timeoutMs: Long = 120_000,
) : DraftEngine {
    override val name = "Telefono"

    override fun run(photo: ByteArray?, phrase: String, now: Long, catalog: Catalog): Flow<EngineEvent> = flow {
        var percent = -1
        suspend fun FlowCollector<EngineEvent>.progress(p: Int) {
            if (p > percent) {
                percent = p
                emit(EngineEvent.Progress(p))
            }
        }

        val lines = if (photo == null) emptyList() else {
            progress(5)
            emit(EngineEvent.Diary("Leggo lo scontrino"))
            ocr(photo).also { read -> read.forEachIndexed { i, line -> emit(EngineEvent.LineRead(i, line)) } }
        }
        progress(20)

        emit(EngineEvent.Diary("Preparo il modello"))
        val llm = attempt { runtime() }
        val output = if (llm == null) null else {
            progress(25)
            emit(EngineEvent.Diary("Interpreto le righe"))
            // Righe che il modello dovrebbe restituire: quelle con un prezzo, o una per la sola frase
            val expected = lines.count { PRICE.containsMatchIn(it.text) }.coerceAtLeast(1)
            val text = StringBuilder()
            val scanner = LineObjects()
            val parsed = mutableListOf<EngineLine>()
            var failed = false
            withTimeoutOrNull(timeoutMs) {
                val stream = attempt { llm.generate(buildPrompt(lines, phrase, now, catalog)) }
                if (stream == null) {
                    failed = true
                    return@withTimeoutOrNull
                }
                stream.catch { failed = true }.collect { chunk ->
                    text.append(chunk)
                    for (obj in scanner.feed(chunk)) {
                        val line = lenientDecode("""{"lines":[$obj]}""")?.lines?.singleOrNull() ?: continue
                        val draftLine = EngineOutput(lines = listOf(line)).toDraft(catalog, "", null, now).lines.single()
                        parsed += line
                        emit(EngineEvent.Diary("Ho capito ${draftLine.text}"))
                        emit(EngineEvent.LineParsed(draftLine))
                        progress(25 + 70 * minOf(parsed.size, expected) / (expected + 1))
                    }
                }
            }.takeIf { !failed }?.let {
                val whole = lenientDecode(scanner.mainObject() ?: text.toString())
                when {
                    whole != null -> whole.takeIf { it.lines.isNotEmpty() }
                    // Risposta finita a metà: le righe già chiuse sono buone, gli altri campi restano incerti
                    parsed.isNotEmpty() -> EngineOutput(lines = parsed.toList()).also {
                        emit(EngineEvent.Diary("Risposta incompleta: tengo le righe lette"))
                    }
                    else -> null
                }
            }
        }

        if (output != null) {
            progress(100)
            emit(EngineEvent.Done(output))
        } else {
            emit(EngineEvent.Diary(FALLBACK))
            val receipt = receiptRows(lines)
            rules.run(photo, phrase, now, catalog).collect { event ->
                when (event) {
                    is EngineEvent.Progress -> progress(event.percent)
                    is EngineEvent.Done -> emit(EngineEvent.Done(event.output.withReceipt(receipt)))
                    else -> emit(event)
                }
            }
        }
    }

    private companion object {
        const val FALLBACK = "Modello non disponibile: bozza semplice"
        val PRICE = Regex("""\d+[.,]\d{2}\b""")
    }
}

/** Il risultato di [block], o null se fallisce; la cancellazione passa. */
private inline fun <T> attempt(block: () -> T): T? = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    null
}

/**
 * Legge a pezzi il JSON del modello e restituisce, appena si chiudono, gli oggetti dell'array `lines` dell'oggetto
 * principale, il primo che ha `lines`. Ignora il testo e gli oggetti che lo precedono e tutto quello che lo segue.
 */
internal class LineObjects {
    private val buffer = StringBuilder()
    private val stack = ArrayDeque<Char>()
    private var inString = false
    private var escaped = false
    private var stringStart = -1
    private var lastKey: String? = null
    private var linesLevel = -1
    private var objectStart = -1
    private var mainStart = -1
    private var hasLines = false
    private var main: String? = null

    fun feed(chunk: String): List<String> {
        val found = mutableListOf<String>()
        val from = buffer.length
        buffer.append(chunk)
        for (i in from until buffer.length) {
            if (main != null) break
            val c = buffer[i]
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> {
                        inString = false
                        if (stack.size == 1) lastKey = buffer.substring(stringStart, i)
                    }
                }
                continue
            }
            when (c) {
                '"' -> if (stack.isNotEmpty()) {
                    inString = true
                    stringStart = i + 1
                }
                '{', '[' -> {
                    if (c == '{' && stack.size == linesLevel) objectStart = i
                    if (c == '[' && stack.size == 1 && lastKey == "lines") {
                        linesLevel = 2
                        hasLines = true
                    }
                    if (stack.isEmpty()) mainStart = i
                    stack.addLast(c)
                }
                '}', ']' -> if (stack.isNotEmpty()) {
                    stack.removeLast()
                    if (c == '}' && stack.size == linesLevel && objectStart >= 0) {
                        found += buffer.substring(objectStart, i + 1)
                        objectStart = -1
                    }
                    if (c == ']' && stack.size == 1) linesLevel = -1
                    // Un oggetto senza "lines" (un esempio nel preambolo) non è la risposta: si continua a cercare
                    if (stack.isEmpty()) {
                        if (hasLines) main = buffer.substring(mainStart, i + 1)
                        lastKey = null
                        linesLevel = -1
                        objectStart = -1
                    }
                }
            }
        }
        return found
    }

    /** L'oggetto principale, quello con `lines`, se si è già chiuso. */
    fun mainObject(): String? = main
}

/** Le righe di uno scontrino lette senza modello: le voci con un prezzo, tutte dell'utente, e il totale se c'è. */
internal data class ReceiptRows(val lines: List<EngineLine>, val totalCents: Long?)

// Ultimo prezzo della riga, con la virgola o col punto (5,00 · 5.00 · 1.200,50); non dentro una data come 05.12.26
private val ROW_PRICE = Regex("""(-\s*)?(?<![\d.,])(\d{1,3}(?:\.\d{3})+|\d+)[.,](\d{2})(?!\d|[.,]\d)""")
private val NOT_ITEM = Regex("""\b(totale|subtotale|iva|contante|contanti|pagamento|resto|importo pagato|carta|bancomat|non fiscale)\b""")
private val TOTAL = Regex("""\btotale\b""")

/** Dalle righe lette: le voci (testo e ultimo prezzo della riga), saltando totali, pagamenti, IVA e sconti. */
internal fun receiptRows(rows: List<OcrLine>): ReceiptRows {
    var total: Long? = null
    val items = mutableListOf<EngineLine>()
    for (row in rows) {
        val price = ROW_PRICE.findAll(row.text).lastOrNull() ?: continue
        val cents = price.groupValues[2].replace(".", "").toLong() * 100 + price.groupValues[3].toLong()
        val folded = foldText(row.text)
        if (TOTAL.containsMatchIn(folded)) {
            if (total == null) total = cents
            continue
        }
        if (NOT_ITEM.containsMatchIn(folded) || price.groupValues[1].isNotEmpty()) continue
        val text = row.text.removeRange(price.range).replace("€", "").trim()
        if (text.none { it.isLetter() }) continue
        items += EngineLine(text = text, amountCents = cents, role = "MINE")
    }
    return ReceiptRows(items, total)
}

/** Il risultato del parser con le voci dello scontrino: le righe della foto prendono il posto di quelle della frase. */
private fun EngineOutput.withReceipt(receipt: ReceiptRows): EngineOutput = copy(
    lines = receipt.lines.ifEmpty { lines },
    receiptTotalCents = receipt.totalCents ?: receiptTotalCents,
)
