package it.finanze.app

import it.finanze.app.ui.draft.Dictation
import it.finanze.app.ui.draft.SpeechEngine
import it.finanze.app.ui.draft.SpeechEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Engine finto: conta le chiamate e lascia al test emettere gli eventi dell'ultimo ascolto. */
private class FakeSpeechEngine : SpeechEngine {
    var starts = 0
    var stops = 0
    var cancels = 0
    var destroyed = false
    private var listener: ((SpeechEvent) -> Unit)? = null

    override fun start(onEvent: (SpeechEvent) -> Unit) {
        starts++
        listener = onEvent
    }
    override fun stop() { stops++ }
    override fun cancel() { cancels++ }
    override fun destroy() { destroyed = true }

    fun emit(event: SpeechEvent) = listener!!.invoke(event)
}

class DictationTest {
    private val telefono = FakeSpeechEngine()
    private val serie = FakeSpeechEngine()
    /** Azioni rimandate: il test le esegue quando vuole, come se il tempo fosse passato. */
    private val rimandate = mutableListOf<Pair<Long, () -> Unit>>()

    private fun dettatura(conTelefono: Boolean = true) =
        Dictation(
            onDevice = if (conTelefono) ({ telefono }) else null,
            standard = { serie },
            after = { ms, action -> rimandate += ms to action },
        )

    private fun passaIlTempo() {
        val ora = rimandate.toList()
        rimandate.clear()
        ora.forEach { it.second() }
    }

    @Test
    fun altroErroreSulTelefonoPassaAlServizioDiSerie() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Error(11))
        assertTrue(d.ui.value.askOnline)
        assertNull(d.ui.value.message)
        d.answerOnline(true)
        assertEquals(1, serie.starts)
        // Dopo il ripiego un guasto è un guasto
        serie.emit(SpeechEvent.Ready)
        serie.emit(SpeechEvent.Error(11))
        d.release()
        assertEquals("La dettatura non è riuscita.", d.ui.value.message)
    }

    @Test
    fun linguaMancanteDopoIlRilascioRipiegaSenzaErrore() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.release()
        telefono.emit(SpeechEvent.Error(13))
        assertNull(d.ui.value.message)
        assertFalse(d.ui.value.listening)
        // La pressione dopo usa il servizio di serie, col consenso
        d.press()
        assertTrue(d.ui.value.askOnline)
        d.answerOnline(true)
        assertEquals(1, serie.starts)
        assertEquals(1, telefono.starts)
    }

    @Test
    fun permessoMancanteNonRipiega() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Error(9))
        d.release()
        assertEquals("Serve il permesso del microfono.", d.ui.value.message)
        assertFalse(d.ui.value.askOnline)
        d.press()
        assertEquals(2, telefono.starts)
        assertEquals(0, serie.starts)
    }

    @Test
    fun erroreDelClientAMetaDettaturaRiparteSenzaRipiego() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Final("spritz"))
        // L'ascolto riaperto dopo la frase si chiude col client: si riapre, niente dialogo
        telefono.emit(SpeechEvent.Error(5))
        assertFalse(d.ui.value.askOnline)
        assertNull(d.ui.value.message)
        assertTrue(d.ui.value.listening)
        assertEquals(3, telefono.starts)
        assertEquals(0, serie.starts)
        assertEquals("spritz", d.ui.value.text)
    }

    @Test
    fun erroreDelClientAlPrimoAvvioRipiega() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Error(5))
        assertTrue(d.ui.value.askOnline)
    }

    @Test
    fun risultatoCheNonArrivaDopoLoStopSbloccaIlCampo() {
        val d = dettatura()
        d.setText("caffè")
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Partial("e brioche"))
        d.release()
        assertEquals("e brioche", d.ui.value.partial)
        passaIlTempo()
        assertEquals("", d.ui.value.partial)
        assertFalse(d.ui.value.listening)
        assertEquals(1, telefono.cancels)
        // Un risultato in ritardo non arriva più
        telefono.emit(SpeechEvent.Final("e brioche"))
        assertEquals("caffè", d.ui.value.text)
    }

    @Test
    fun risultatoInTempoNonVieneAnnullato() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.release()
        telefono.emit(SpeechEvent.Final("pizza"))
        d.press()
        telefono.emit(SpeechEvent.Ready)
        passaIlTempo()
        assertEquals(0, telefono.cancels)
        assertEquals("pizza", d.ui.value.text)
        assertTrue(d.ui.value.listening)
    }

    @Test
    fun rilascioFermaEAccodaIlTesto() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Partial("due euro"))
        d.release()
        assertEquals(1, telefono.stops)
        telefono.emit(SpeechEvent.Final("due euro per una monster"))
        assertEquals("due euro per una monster", d.ui.value.text)
        assertFalse(d.ui.value.listening)
        assertNull(d.ui.value.message)
    }

    @Test
    fun fineFraseConDitoGiuRiapreEAccoda() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Final("spritz"))
        assertEquals(2, telefono.starts)
        assertTrue(d.ui.value.listening)
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Final("con Nicola"))
        telefono.emit(SpeechEvent.Ready)
        d.release()
        telefono.emit(SpeechEvent.Final(""))
        assertEquals("spritz con Nicola", d.ui.value.text)
        assertFalse(d.ui.value.listening)
    }

    @Test
    fun bloccatoRestaAttivoDopoIlRilascio() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.lock()
        d.release()
        assertEquals(0, telefono.stops)
        assertTrue(d.ui.value.locked)
        assertTrue(d.ui.value.listening)
        d.stop()
        assertEquals(1, telefono.stops)
        assertFalse(d.ui.value.locked)
    }

    @Test
    fun annullaScartaSoloQuestaDettatura() {
        val d = dettatura()
        d.setText("caffè")
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Partial("e brioche"))
        d.cancel()
        assertEquals("caffè", d.ui.value.text)
        assertEquals("", d.ui.value.partial)
        assertEquals(1, telefono.cancels)
        assertFalse(d.ui.value.listening)
    }

    @Test
    fun linguaNonDisponibilePassaAlServizioDiSerie() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Error(13))
        assertTrue(d.ui.value.askOnline)
        assertNull(d.ui.value.message)
        assertEquals(0, serie.starts)
        d.answerOnline(true)
        assertFalse(d.ui.value.askOnline)
        assertEquals(1, serie.starts)
        assertTrue(d.ui.value.listening)
        // Il resto della vita dell'oggetto usa il servizio di serie, senza richiedere il consenso
        serie.emit(SpeechEvent.Ready)
        d.release()
        serie.emit(SpeechEvent.Final("pizza"))
        d.press()
        assertEquals(2, serie.starts)
        assertEquals(1, telefono.starts)
        assertEquals("pizza", d.ui.value.text)
    }

    @Test
    fun consensoDopoIlRilascioRiprendeBloccato() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Error(12))
        // Il dito si alza per toccare il dialogo: il dialogo resta
        d.release()
        assertTrue(d.ui.value.askOnline)
        d.answerOnline(true)
        assertEquals(1, serie.starts)
        assertTrue(d.ui.value.listening)
        assertTrue(d.ui.value.locked)
        serie.emit(SpeechEvent.Ready)
        d.stop()
        assertEquals(1, serie.stops)
    }

    @Test
    fun nuovaPressioneMentreArrivaIlRisultatoNonLoPerde() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.release()
        d.press()
        // Si aspetta il risultato della frase prima: nessun ascolto nuovo sopra quello che si sta chiudendo
        assertEquals(1, telefono.starts)
        telefono.emit(SpeechEvent.Final("a"))
        assertEquals("a", d.ui.value.text)
        assertEquals(2, telefono.starts)
        assertEquals(0, serie.starts)
        assertFalse(d.ui.value.askOnline)
        // Annullare questa pressione non toglie la frase di prima
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Partial("b"))
        d.cancel()
        assertEquals("a", d.ui.value.text)
    }

    @Test
    fun erroreDelClientDopoLoStopConDitoGiuRiparteSenzaRipiego() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.release()
        d.press()
        telefono.emit(SpeechEvent.Error(5))
        assertEquals(2, telefono.starts)
        assertEquals(0, serie.starts)
        assertFalse(d.ui.value.askOnline)
        assertNull(d.ui.value.message)
    }

    @Test
    fun senzaRiconoscimentoSulTelefonoChiedeIlConsenso() {
        val d = dettatura(conTelefono = false)
        d.press()
        assertTrue(d.ui.value.askOnline)
        assertEquals(0, serie.starts)
        d.answerOnline(false)
        assertFalse(d.ui.value.askOnline)
        assertEquals(0, serie.starts)
    }

    @Test
    fun nessunaParolaConDitoGiuNonEErrore() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Error(7))
        assertEquals(2, telefono.starts)
        assertNull(d.ui.value.message)
        assertTrue(d.ui.value.listening)
    }

    @Test
    fun nessunaParolaDopoRilascioDiceNonHoSentito() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        d.release()
        telefono.emit(SpeechEvent.Error(7))
        assertEquals("Non ho sentito nulla. Riprova.", d.ui.value.message)
        assertFalse(d.ui.value.listening)
    }

    @Test
    fun erroreDiReteConDitoGiuSiMostraAlRilascio() {
        val d = dettatura()
        d.press()
        telefono.emit(SpeechEvent.Ready)
        telefono.emit(SpeechEvent.Error(2))
        assertNull(d.ui.value.message)
        d.release()
        assertEquals("Senza rete la dettatura non funziona.", d.ui.value.message)
    }

    @Test
    fun rilascioPrimaDellAvvioNonLasciaAscoltoAperto() {
        val d = dettatura()
        d.press()
        d.release()
        assertEquals(1, telefono.stops + telefono.cancels)
        assertFalse(d.ui.value.listening)
        // Quello che il riconoscimento manda dopo non diventa un messaggio
        telefono.emit(SpeechEvent.Error(5))
        assertNull(d.ui.value.message)
        assertFalse(d.ui.value.listening)
        assertEquals(1, telefono.starts)
    }

    @Test
    fun ripiegoGiaAvvenutoParteDalServizioDiSerieSenzaChiedere() {
        val d = Dictation(
            onDevice = { telefono },
            standard = { serie },
            onlineAccepted = true,
            startWithStandard = true,
            after = { ms, action -> rimandate += ms to action },
        )
        d.press()
        assertFalse(d.ui.value.askOnline)
        assertEquals(1, serie.starts)
        assertEquals(0, telefono.starts)
        assertTrue(d.ui.value.listening)
    }

    @Test
    fun ripiegoGiaAvvenutoSenzaConsensoChiedeSubito() {
        var consensi = 0
        val d = Dictation(
            onDevice = { telefono },
            standard = { serie },
            startWithStandard = true,
            onOnlineAccepted = { consensi++ },
            after = { ms, action -> rimandate += ms to action },
        )
        d.press()
        assertTrue(d.ui.value.askOnline)
        assertEquals(0, telefono.starts)
        d.answerOnline(true)
        assertEquals(1, consensi)
        assertEquals(1, serie.starts)
    }

    @Test
    fun ripiegoEConsensoVengonoComunicati() {
        var ripieghi = 0
        var consensi = 0
        val d = Dictation(
            onDevice = { telefono },
            standard = { serie },
            onFellBack = { ripieghi++ },
            onOnlineAccepted = { consensi++ },
            after = { ms, action -> rimandate += ms to action },
        )
        d.press()
        telefono.emit(SpeechEvent.Error(13))
        assertEquals(1, ripieghi)
        assertEquals(0, consensi)
        d.answerOnline(true)
        assertEquals(1, consensi)
        // Un rifiuto non è un consenso
        val e = Dictation(onDevice = null, standard = { serie }, onOnlineAccepted = { consensi++ }, after = { _, _ -> })
        e.press()
        e.answerOnline(false)
        assertEquals(1, consensi)
    }

    @Test
    fun chiudiDistruggeGliEngine() {
        val d = dettatura()
        d.press()
        d.close()
        assertTrue(telefono.destroyed)
    }
}
