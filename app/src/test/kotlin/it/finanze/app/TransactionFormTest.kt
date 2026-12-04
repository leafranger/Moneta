package it.finanze.app

import it.finanze.app.data.local.EditResult
import it.finanze.app.ui.edit.editResultMessage
import it.finanze.app.ui.form.DETAILS_ROWS
import it.finanze.app.ui.form.EDIT_ROWS
import it.finanze.app.ui.form.FormRow
import it.finanze.app.ui.form.UTC_OFFSETS
import it.finanze.app.ui.form.utcOffsetText
import it.finanze.app.ui.form.withTimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Modulo unico: righe per posto, fusi proposti e messaggi di un salvataggio non riuscito
class TransactionFormTest {

    @Test
    fun righeDelModulo() {
        assertFalse(FormRow.TIME_ZONE in EDIT_ROWS)
        assertEquals(FormRow.entries.toSet(), EDIT_ROWS.withTimeZone(true))
        assertEquals(EDIT_ROWS, EDIT_ROWS.withTimeZone(false))
        // I Dettagli non ripetono le righe già sulla schermata di "+ Importo"
        assertTrue(DETAILS_ROWS.none { it == FormRow.ITEM || it == FormRow.CATEGORY || it == FormRow.PLACE })
        assertTrue(FormRow.TIME_ZONE in DETAILS_ROWS.withTimeZone(true))
    }

    @Test
    fun fusiDaMenoDodiciAPiuQuattordiciOgniQuartoDora() {
        assertEquals(-720, UTC_OFFSETS.first())
        assertEquals(840, UTC_OFFSETS.last())
        assertEquals(105, UTC_OFFSETS.size)
        assertTrue(UTC_OFFSETS.zipWithNext().all { (a, b) -> b - a == 15 })
        assertEquals("UTC+01:00", utcOffsetText(60))
        assertEquals("UTC+00:00", utcOffsetText(0))
        assertEquals("UTC-09:30", utcOffsetText(-570))
        assertEquals("UTC+05:45", utcOffsetText(345))
    }

    @Test
    fun messaggioSoloSeNonRiesce() {
        assertNull(editResultMessage(EditResult.OK))
        EditResult.entries.filter { it != EditResult.OK }.forEach { assertTrue(!editResultMessage(it).isNullOrBlank()) }
    }
}
