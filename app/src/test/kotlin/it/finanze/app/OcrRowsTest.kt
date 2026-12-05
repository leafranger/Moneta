package it.finanze.app

import android.graphics.Rect
import androidx.test.ext.junit.runners.AndroidJUnit4
import it.finanze.app.draft.engine.OcrLine
import it.finanze.app.draft.engine.mergeRows
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

// Lettura dello scontrino: nome e prezzo, che ML Kit dà in blocchi separati, tornano sulla stessa riga
@RunWith(AndroidJUnit4::class)
class OcrRowsTest {
    @Test
    fun nomiEPrezziSullaStessaRiga() {
        val parts = listOf(
            OcrLine("PANINO", Rect(10, 100, 200, 130)),
            OcrLine("SPRITZ", Rect(10, 140, 200, 170)),
            OcrLine("5,00", Rect(400, 143, 480, 172)),
            OcrLine("3,00", Rect(400, 98, 480, 128)),
            OcrLine("BAR CENTRALE", Rect(100, 20, 380, 60)),
        )
        val rows = mergeRows(parts)
        assertEquals(listOf("BAR CENTRALE", "PANINO 3,00", "SPRITZ 5,00"), rows.map { it.text })
        assertEquals(Rect(10, 98, 480, 130), rows[1].box)
    }
}
