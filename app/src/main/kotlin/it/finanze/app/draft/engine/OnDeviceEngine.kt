package it.finanze.app.draft.engine

import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Un modello di testo: dal prompt, la risposta a pezzi man mano che la genera. */
interface LlmRuntime {
    suspend fun generate(prompt: String): Flow<String>
}

/** LiteRT-LM sul processore: carica il modello alla prima richiesta e apre una conversazione nuova per ognuna. */
class LiteRtRuntime(private val modelPath: String, private val cacheDir: String? = null) : LlmRuntime, AutoCloseable {
    private val lock = Mutex()
    private var engine: Engine? = null

    private suspend fun engine(): Engine = lock.withLock {
        engine ?: withContext(Dispatchers.Default) {
            Engine(EngineConfig(modelPath = modelPath, backend = Backend.CPU(), maxNumTokens = MAX_TOKENS, cacheDir = cacheDir))
                .also { it.initialize() }
        }.also { engine = it }
    }

    override suspend fun generate(prompt: String): Flow<String> {
        val engine = engine()
        // topK 1: sempre il token più probabile, così la stessa domanda dà la stessa risposta
        val config = ConversationConfig(samplerConfig = SamplerConfig(topK = 1, topP = 1.0, temperature = 1.0))
        return flow {
            engine.createConversation(config).use { conversation ->
                conversation.sendMessageAsync(prompt).collect { message ->
                    val text = message.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
                    if (text.isNotEmpty()) emit(text)
                }
            }
        }.flowOn(Dispatchers.Default)
    }

    override fun close() {
        engine?.close()
        engine = null
    }

    private companion object {
        /** Prompt (istruzioni, elenco, esempi, righe) più risposta. */
        const val MAX_TOKENS = 4096
    }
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
            var parsed = 0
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
                        parsed++
                        emit(EngineEvent.Diary("Ho capito ${draftLine.text}"))
                        emit(EngineEvent.LineParsed(draftLine))
                        progress(25 + 70 * minOf(parsed, expected) / (expected + 1))
                    }
                }
            }.takeIf { !failed }?.let { lenientDecode(text.toString()) }
        }

        if (output != null) {
            progress(100)
            emit(EngineEvent.Done(output))
        } else {
            emit(EngineEvent.Diary(FALLBACK))
            rules.run(photo, phrase, now, catalog).collect { event ->
                if (event is EngineEvent.Progress) progress(event.percent) else emit(event)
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
 * principale. Ignora il testo prima della prima graffa e tutto quello che segue la fine dell'oggetto.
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
    private var finished = false

    fun feed(chunk: String): List<String> {
        val found = mutableListOf<String>()
        val from = buffer.length
        buffer.append(chunk)
        for (i in from until buffer.length) {
            if (finished) break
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
                    if (c == '[' && stack.size == 1 && lastKey == "lines") linesLevel = 2
                    stack.addLast(c)
                }
                '}', ']' -> if (stack.isNotEmpty()) {
                    stack.removeLast()
                    if (c == '}' && stack.size == linesLevel && objectStart >= 0) {
                        found += buffer.substring(objectStart, i + 1)
                        objectStart = -1
                    }
                    if (c == ']' && stack.size == 1) linesLevel = -1
                    if (stack.isEmpty()) finished = true
                }
            }
        }
        return found
    }
}
