package it.finanze.app

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import it.finanze.app.draft.Draft
import it.finanze.app.draft.bench.BenchCase
import it.finanze.app.draft.bench.benchCatalog
import it.finanze.app.draft.bench.checkCase
import it.finanze.app.draft.bench.loadBenchCases
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.GenerationTimeout
import it.finanze.app.draft.engine.LiteRtRuntime
import it.finanze.app.draft.engine.LlmBackend
import it.finanze.app.draft.engine.LlmRuntime
import it.finanze.app.draft.engine.ModelInfo
import it.finanze.app.draft.engine.ModelStore
import it.finanze.app.draft.engine.OnDeviceEngine
import it.finanze.app.draft.engine.RuleParser
import it.finanze.app.draft.engine.recognizeText
import it.finanze.app.draft.engine.toDraft
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Banco di prova del modello sul telefono. Si lancia solo a mano, con il telefono collegato:
 * `adb shell am instrument -w -e class it.finanze.app.ModelBenchTest [-e backend gpu|cpu] [-e model <file>.litertlm]
 *   it.finanze.app.debug.test/androidx.test.runner.AndroidJUnitRunner`
 *
 * I casi stanno in `/sdcard/Android/data/it.finanze.app.debug/files/bench/` (formato in `BenchCases.kt`).
 * Il modello: con `-e model` quel file di `files/`, importato se non è già quello installato; senza, quello installato
 * o il primo `.litertlm` di `files/`. Ogni modello da importare ha accanto un `<file>.sha256` con il suo hash.
 * `-e timeout <secondi>` (90 predefinito): oltre, la prova si interrompe e il risultato è TIMEOUT.
 * `-e backend` (gpu predefinito): con gpu si prova la GPU e, se non carica il modello, il processore.
 *
 * Ogni riga va su logcat (`adb logcat -s ModelBench`) e in coda a `files/bench-results.txt`; la risposta grezza del
 * modello di ogni prova va in `files/bench-raw/<caso>-<phrase|receipt>-<GPU|CPU>.txt`. Senza casi o senza modello il test si salta.
 */
@RunWith(AndroidJUnit4::class)
class ModelBenchTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val files = context.getExternalFilesDir(null)!!
    private val results = File(files, "bench-results.txt")
    private val raw = File(files, "bench-raw")

    @Test
    fun banco() = runBlocking {
        val preferred = if (args.getString("backend").equals("cpu", ignoreCase = true)) LlmBackend.CPU else LlmBackend.GPU
        val requested = args.getString("model")
        val timeoutMs = (args.getString("timeout")?.toLongOrNull() ?: 90) * 1000
        log("--- Banco ${java.util.Date()}, backend $preferred, modello ${requested ?: "installato"}, tempo limite ${timeoutMs / 1000} s")
        val cases = loadBenchCases(File(files, "bench"))
        assumeTrue("Nessun caso in ${File(files, "bench")}", cases.isNotEmpty())
        val store = ModelStore(ModelStore.appDir(context))
        val model = if (requested != null) modelFile(store, File(files, requested)) else store.installed() ?: importFrom(store, files)
        assumeTrue("Nessun modello installato né da importare in $files", model != null)
        log("Modello ${requested ?: model!!.file.name}: ${model!!.sizeBytes / 1_048_576} MB, sha256 ${model.sha256}")

        val catalog = benchCatalog(cases)
        // Il runtime ha un suo limite poco più lungo: interrompe il motore nativo anche se il motore della bozza non lo fa
        LiteRtRuntime(model.file.path, context.cacheDir.path, preferred, generationTimeoutMs = timeoutMs + 5_000).use { real ->
            val runtime = CountingRuntime(real)
            val engine = OnDeviceEngine({ recognizeText(it) }, { runtime }, RuleParser(), timeoutMs = timeoutMs)
            var start = System.nanoTime()
            val used = real.load()
            log("Backend chiesto $preferred, usato $used, caricamento ${ms(start)} ms")
            start = System.nanoTime()
            runtime.generate("Rispondi solo: ok").toList()
            log("Prima risposta: ${ms(start)} ms")
            raw.mkdirs()

            var correct = 0
            for (case in cases) {
                val phrase = if (case.phrase.isBlank()) null else run(engine, case, null, catalog, runtime, real, "phrase-$used")
                val receipt = case.photo?.let { run(engine, case, it.readBytes(), catalog, runtime, real, "receipt-$used") }
                val result = receipt ?: phrase ?: continue
                val problems = checkCase(case.expected, result.draft)
                if (problems.isEmpty()) correct++
                log(
                    "${case.name}: frase ${phrase?.let { "${it.ms} ms" } ?: "-"}, scontrino ${receipt?.let { "${it.ms} ms" } ?: "-"}, " +
                        "${result.tokensPerSecond} token/s, ${if (result.fallback) "PARSER" else "modello"}, " +
                        "memoria ${Debug.getPss() / 1024} MB, ${if (problems.isEmpty()) "CORRETTO" else "SBAGLIATO $problems"}",
                )
            }
            log("Corretti $correct su ${cases.size}")
        }
    }

    private class Run(val ms: Long, val tokensPerSecond: String, val fallback: Boolean, val draft: Draft)

    private suspend fun run(
        engine: OnDeviceEngine,
        case: BenchCase,
        photo: ByteArray?,
        catalog: Catalog,
        runtime: CountingRuntime,
        real: LiteRtRuntime,
        kind: String,
    ): Run {
        log("inizio ${case.name} $kind")
        val now = System.currentTimeMillis()
        runtime.reset()
        val start = System.nanoTime()
        // La risposta grezza si salva anche se la prova si interrompe: serve proprio a capire perché
        val events = try {
            engine.run(photo, case.phrase, now, catalog).toList()
        } finally {
            File(raw, "${case.name}-$kind.txt").writeText(runtime.text())
        }
        val elapsed = ms(start)
        // Il conteggio dei token arriva quando la conversazione è chiusa; se non si chiude, il motore nativo è bloccato
        val idle = real.awaitIdle()
        log(
            "${case.name} $kind: ${elapsed} ms, esito ${runtime.outcome}, prompt ${runtime.promptChars} caratteri, " +
                "${real.lastTokenCount ?: "?"} token tra prompt e risposta${if (idle) "" else ", conversazione non ancora chiusa"}",
        )
        if (runtime.outcome == "TIMEOUT") log("TIMEOUT ${case.name} $kind dopo ${elapsed} ms")
        val done = events.last() as EngineEvent.Done
        val fallback = events.any { it is EngineEvent.Diary && it.text.startsWith("Modello non disponibile") }
        return Run(elapsed, runtime.tokensPerSecond(), fallback, done.output.toDraft(catalog, case.name, null, now))
    }

    /** Il modello [file], importato se non è quello installato (stesso hash del suo `.sha256`). */
    private suspend fun modelFile(store: ModelStore, file: File): ModelInfo? {
        val sha = File(file.parentFile, "${file.name}.sha256").takeIf { it.isFile }?.readText()?.trim()?.take(64)
        if (!file.isFile || sha == null) {
            log("Manca ${file.name} o ${file.name}.sha256 in ${file.parent}")
            return null
        }
        store.installed()?.takeIf { it.sha256.equals(sha, ignoreCase = true) }?.let { return it }
        log("Importo ${file.name}")
        return store.import(file.inputStream(), sha).onFailure { log("Importazione non riuscita: ${it.message}") }.getOrNull()
    }

    /** Importa il primo `.litertlm` di [dir] che ha accanto il suo `.sha256`. */
    private suspend fun importFrom(store: ModelStore, dir: File): ModelInfo? {
        val file = dir.listFiles { f -> f.extension == "litertlm" }.orEmpty().firstOrNull() ?: return null
        val sha = File(dir, "${file.name}.sha256").takeIf { it.isFile }?.readText()?.trim()?.take(64) ?: return null
        log("Importo ${file.name}")
        return store.import(file.inputStream(), sha).onFailure { log("Importazione non riuscita: ${it.message}") }.getOrNull()
    }

    /** Conta i pezzi della risposta, ciascuno circa un token, dal primo all'ultimo. */
    private class CountingRuntime(private val inner: LlmRuntime) : LlmRuntime {
        private var chunks = 0
        var promptChars = 0
            private set

        /** Come è finita l'ultima risposta: finita, TIMEOUT, errore, o nessuna se il modello non è partito. */
        var outcome = "nessuna"
            private set
        private val received = StringBuilder()
        private var first = 0L
        private var last = 0L

        fun reset() {
            outcome = "nessuna"
            chunks = 0
            received.clear()
            first = 0L
            last = 0L
        }

        /** La risposta grezza dell'ultima prova. */
        fun text(): String = received.toString()

        fun tokensPerSecond(): String =
            if (chunks < 2) "-" else "%.1f".format((chunks - 1) * 1e9 / (last - first))

        override suspend fun generate(prompt: String): Flow<String> = inner.generate(prompt.also { promptChars = it.length }).onEach {
            last = System.nanoTime()
            received.append(it)
            if (chunks++ == 0) first = last
        }.onCompletion { cause ->
            outcome = when (cause) {
                null -> "finita"
                is GenerationTimeout, is CancellationException -> "TIMEOUT"
                else -> "errore ${cause.message}"
            }
        }
    }

    private fun ms(start: Long) = (System.nanoTime() - start) / 1_000_000

    /** Su logcat e in coda al file dei risultati, subito: se il test si interrompe resta tutto fino a lì. */
    private fun log(text: String) {
        Log.i("ModelBench", text)
        results.appendText(text + "\n")
    }
}
