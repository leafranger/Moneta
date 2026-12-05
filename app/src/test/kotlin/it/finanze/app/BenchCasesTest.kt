package it.finanze.app

import it.finanze.app.draft.Draft
import it.finanze.app.draft.DraftLine
import it.finanze.app.draft.LineRole
import it.finanze.app.draft.bench.ExpectedCase
import it.finanze.app.draft.bench.ExpectedLine
import it.finanze.app.draft.bench.benchCatalog
import it.finanze.app.draft.bench.checkCase
import it.finanze.app.draft.bench.loadBenchCases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// Banco di prova del modello: casi letti dalla cartella e confronto di ruoli e importi
class BenchCasesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun draft(vararg lines: DraftLine) =
        Draft("d", null, null, null, null, lines.toList(), null, null, emptyList(), emptySet(), null)

    private val expected = ExpectedCase(
        listOf(ExpectedLine(300, "MINE"), ExpectedLine(500, "OF_PERSON", listOf("Nicola"))),
    )

    @Test
    fun stessiRuoliEImportiInAltroOrdine() {
        val d = draft(DraftLine("Spritz", 500, LineRole.OF_PERSON), DraftLine("Panino", 300, LineRole.MINE))
        assertTrue(checkCase(expected, d).isEmpty())
    }

    @Test
    fun ruoloOImportoDiversi() {
        assertEquals(1, checkCase(expected, draft(DraftLine("Spritz", 500, LineRole.MINE), DraftLine("Panino", 300, LineRole.MINE))).size)
        assertEquals(1, checkCase(expected, draft(DraftLine("Panino", 300, LineRole.MINE))).size)
    }

    @Test
    fun righeIgnorateNonContanoNeAttesoNeBozza() {
        val withExtra = draft(
            DraftLine("Panino", 300, LineRole.MINE),
            DraftLine("Spritz", 500, LineRole.OF_PERSON),
            DraftLine("Coperto", 250, LineRole.IGNORED),
        )
        assertTrue(checkCase(expected, withExtra).isEmpty())

        val expectedWithIgnored = ExpectedCase(expected.lines + ExpectedLine(900, "IGNORED"))
        val withoutIgnored = draft(DraftLine("Panino", 300, LineRole.MINE), DraftLine("Spritz", 500, LineRole.OF_PERSON))
        assertTrue(checkCase(expectedWithIgnored, withoutIgnored).isEmpty())
    }

    @Test
    fun importoSbagliatoDiUnaRigaMiaSegnalato() {
        val result = checkCase(expected, draft(DraftLine("Panino", 350, LineRole.MINE), DraftLine("Spritz", 500, LineRole.OF_PERSON)))
        assertEquals(1, result.size)
        assertTrue(result[0].contains("MINE 300"))
        assertTrue(result[0].contains("MINE 350"))
    }

    @Test
    fun casiDallaCartella() {
        val dir = tmp.newFolder("bench")
        dir.resolve("sc1.json").writeText("""{"lines":[{"amountCents":300,"role":"MINE"},{"amountCents":500,"role":"OF_PERSON","people":["Nicola"]}]}""")
        dir.resolve("sc1.txt").writeText("lo spritz è di Nicola\n")
        dir.resolve("sc1.jpg").writeBytes(byteArrayOf(1, 2))
        dir.resolve("f1.json").writeText("""{"lines":[{"amountCents":120,"role":"PAID_BY_PERSON","people":["Luca"]}]}""")
        dir.resolve("f1.txt").writeText("caffè pagato da Luca 1,20")
        dir.resolve("appunti.txt").writeText("niente json, non è un caso")

        val cases = loadBenchCases(dir)
        assertEquals(listOf("f1", "sc1"), cases.map { it.name })
        assertNull(cases[0].photo)
        assertEquals("lo spritz è di Nicola", cases[1].phrase)
        assertEquals(expected, cases[1].expected)
        assertEquals(listOf("Luca", "Nicola"), benchCatalog(cases).people.map { it.name })
    }
}
