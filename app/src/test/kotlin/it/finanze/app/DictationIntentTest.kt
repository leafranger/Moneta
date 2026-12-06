package it.finanze.app

import android.speech.RecognizerIntent
import it.finanze.app.ui.draft.dictationIntent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// La richiesta al riconoscimento vocale: italiano, risultati parziali e pause lunghe prima di chiudere l'ascolto
@RunWith(RobolectricTestRunner::class)
class DictationIntentTest {

    @Test
    fun chiedePauseLunghe() {
        val i = dictationIntent(onDevice = false)
        assertEquals(RecognizerIntent.ACTION_RECOGNIZE_SPEECH, i.action)
        assertEquals(5_000L, i.getLongExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 0))
        assertEquals(5_000L, i.getLongExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 0))
        assertEquals(10_000L, i.getLongExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 0))
    }

    @Test
    fun italianoConParzialiEOfflineSoloSulTelefono() {
        val serie = dictationIntent(onDevice = false)
        assertEquals("it", serie.getStringExtra(RecognizerIntent.EXTRA_LANGUAGE))
        assertTrue(serie.getBooleanExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false))
        assertFalse(serie.hasExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE))
        assertTrue(dictationIntent(onDevice = true).getBooleanExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false))
    }
}
