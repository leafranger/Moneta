package it.finanze.app

import it.finanze.app.draft.LineRole
import it.finanze.app.draft.PersonRef
import it.finanze.app.draft.engine.Catalog
import it.finanze.app.draft.engine.EngineEvent
import it.finanze.app.draft.engine.LlmRuntime
import it.finanze.app.draft.engine.Named
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.OnDeviceEngine
import it.finanze.app.draft.engine.RuleParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

// Motore sul telefono: righe lette, righe interpretate man mano che il JSON arriva, e il parser se il modello manca
class OnDeviceEngineTest {
    private val catalog = Catalog(
        categories = listOf(Named("10", "Bar e caffè")),
        accounts = listOf(Named("1", "Carta")),
        people = listOf(Named("50", "Nicola")),
        places = emptyList(),
        tags = emptyList(),
        defaultAccountId = "1",
    )
    private val now = ZonedDateTime.of(2026, 7, 15, 12, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val ocrLines = listOf(OcrLine("BAR CENTRALE", null), OcrLine("PANINO 3,00", null), OcrLine("SPRITZ 5,00", null))
    private val ocr: suspend (ByteArray) -> List<OcrLine> = { ocrLines }

    private val json = """Ecco: {"place":"Bar Centrale","lines":[{"text":"Panino","amountCents":300,"role":"MINE"},""" +
        """{"text":"Spritz {grande}","amountCents":500,"role":"OF_PERSON","people":[{"accountId":"50","name":"Nicola"}]}],""" +
        """"categoryId":"10","date":"2026-07-15"}"""

    private class FakeRuntime(private val chunks: List<String>, private val pauseMs: Long = 0) : LlmRuntime {
        var prompts = 0
        override suspend fun generate(prompt: String): Flow<String> {
            prompts++
            return flow { chunks.forEach { delay(pauseMs); emit(it) } }
        }
    }

    private suspend fun ruleDone(phrase: String) =
        RuleParser().run(null, phrase, now, catalog).toList().last() as EngineEvent.Done

    @Test
    fun eventiInOrdine() = runTest {
        val runtime = FakeRuntime(json.chunked(7))
        val events = OnDeviceEngine(ocr, { runtime }, RuleParser()).run(byteArrayOf(1), "", now, catalog).toList()

        val main = events.filter { it !is EngineEvent.Diary && it !is EngineEvent.Progress }
        assertEquals(List(3) { EngineEvent.LineRead::class } + List(2) { EngineEvent.LineParsed::class } + EngineEvent.Done::class, main.map { it::class })
        assertEquals(ocrLines, main.take(3).map { (it as EngineEvent.LineRead).line })
        assertEquals(listOf(0, 1, 2), main.take(3).map { (it as EngineEvent.LineRead).index })
        val parsed = main.drop(3).take(2).map { (it as EngineEvent.LineParsed).line }
        assertEquals(listOf("Panino", "Spritz {grande}"), parsed.map { it.text })
        assertEquals(listOf(LineRole.MINE, LineRole.OF_PERSON), parsed.map { it.role })
        assertEquals(listOf(PersonRef("50", "Nicola")), parsed[1].people)
        assertEquals(2, (events.last() as EngineEvent.Done).output.lines.size)
        assertEquals("10", (events.last() as EngineEvent.Done).output.categoryId)

        val progress = events.filterIsInstance<EngineEvent.Progress>().map { it.percent }
        assertEquals(progress.sorted().distinct(), progress)
        assertEquals(100, progress.last())
        assertTrue(events.indexOfLast { it is EngineEvent.Progress } < events.size - 1)
        assertEquals(1, runtime.prompts)
    }

    @Test
    fun senzaModelloConFotoLeRigheRestanoMie() = runTest {
        val rows = listOf(
            OcrLine("BAR CENTRALE", null), OcrLine("PANINO 3,00", null), OcrLine("SPRITZ 5,00 €", null),
            OcrLine("SUBTOTALE 8,00", null), OcrLine("IVA 10% 0,73", null), OcrLine("TOTALE EURO 8,00", null),
            OcrLine("CONTANTI 10,00", null), OcrLine("RESTO 2,00", null), OcrLine("SCONTO -1,00", null),
        )
        val events = OnDeviceEngine({ rows }, { null }, RuleParser()).run(byteArrayOf(1), "ieri con la carta", now, catalog).toList()
        val out = (events.last() as EngineEvent.Done).output
        assertEquals(listOf("PANINO" to 300L, "SPRITZ" to 500L), out.lines.map { it.text to it.amountCents })
        assertTrue(out.lines.all { it.role == "MINE" })
        assertEquals(800L, out.receiptTotalCents)
        assertEquals("2026-07-14", out.date)
        assertEquals("1", out.accountId)
    }

    @Test
    fun prezziColPuntoEMigliaia() = runTest {
        val rows = listOf(
            OcrLine("GRANITA SPECIALE 5.00", null), OcrLine("CENA 1.200,50", null),
            OcrLine("DATA 05.12.26", null), OcrLine("TOTALE 1205.50", null),
        )
        val out = (OnDeviceEngine({ rows }, { null }, RuleParser()).run(byteArrayOf(1), "", now, catalog).toList().last() as EngineEvent.Done).output
        assertEquals(listOf("GRANITA SPECIALE" to 500L, "CENA" to 120050L), out.lines.map { it.text to it.amountCents })
        assertEquals(120550L, out.receiptTotalCents)
    }

    @Test
    fun rispostaTroncataTieneLeRigheChiuse() = runTest {
        val cut = json.substringBefore("],\"categoryId\"")
        val runtime = FakeRuntime(cut.chunked(7))
        val events = OnDeviceEngine(ocr, { runtime }, RuleParser()).run(byteArrayOf(1), "", now, catalog).toList()
        assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") !in events)
        val out = (events.last() as EngineEvent.Done).output
        assertEquals(listOf("Panino", "Spritz {grande}"), out.lines.map { it.text })
    }

    @Test
    fun jsonSenzaRigheParser() = runTest {
        val empty = FakeRuntime(listOf("""{"categoryId":"10","lines":[]}"""))
        val events = OnDeviceEngine(ocr, { empty }, RuleParser()).run(null, "panino 3 €", now, catalog).toList()
        assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") in events)
        assertEquals(ruleDone("panino 3 €"), events.last())
    }

    @Test
    fun graffeNelPreambolo() = runTest {
        val runtime = FakeRuntime(("Uso lo schema {\"lines\":\"...\"} e {x}. " + json).chunked(5))
        val events = OnDeviceEngine(ocr, { runtime }, RuleParser()).run(byteArrayOf(1), "", now, catalog).toList()
        assertEquals(2, events.count { it is EngineEvent.LineParsed })
        val done = events.last() as EngineEvent.Done
        assertEquals(2, done.output.lines.size)
        assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") !in events)
    }

    @Test
    fun senzaModelloParser() = runTest {
        val phrase = "caffè 1,20 contanti"
        val events = OnDeviceEngine(ocr, { null }, RuleParser()).run(null, phrase, now, catalog).toList()
        assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") in events)
        assertEquals(ruleDone(phrase), events.last())
        val progress = events.filterIsInstance<EngineEvent.Progress>().map { it.percent }
        assertEquals(progress.sorted().distinct(), progress)
        assertEquals(100, progress.last())
    }

    @Test
    fun oltreIlTempoParser() = runTest {
        val slow = FakeRuntime(json.chunked(7), pauseMs = 10_000)
        val events = OnDeviceEngine(ocr, { slow }, RuleParser()).run(null, "panino 3 €", now, catalog).toList()
        assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") in events)
        assertEquals(ruleDone("panino 3 €"), events.last())
    }

    @Test
    fun rispostaIlleggibileOErroreParser() = runTest {
        val garbage = FakeRuntime(listOf("non so ", "rispondere"))
        val failing = object : LlmRuntime {
            override suspend fun generate(prompt: String): Flow<String> = flow { emit("{\"lines\":["); error("memoria finita") }
        }
        for (runtime in listOf(garbage, failing)) {
            val events = OnDeviceEngine(ocr, { runtime }, RuleParser()).run(null, "panino 3 €", now, catalog).toList()
            assertTrue(EngineEvent.Diary("Modello non disponibile: bozza semplice") in events)
            assertEquals(ruleDone("panino 3 €"), events.last())
        }
    }
}
