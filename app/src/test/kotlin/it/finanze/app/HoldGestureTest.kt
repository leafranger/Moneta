package it.finanze.app

import it.finanze.app.ui.draft.HoldPhase
import it.finanze.app.ui.draft.nextHoldPhase
import org.junit.Assert.assertEquals
import org.junit.Test

class HoldGestureTest {
    private fun prossima(fase: HoldPhase, su: Float, sinistra: Float) =
        nextHoldPhase(fase, dragUpPx = su, dragLeftPx = sinistra, lockPx = 200f, cancelPx = 250f)

    @Test
    fun bloccaOltreLaSoglia() {
        assertEquals(HoldPhase.LOCKED, prossima(HoldPhase.HOLDING, su = 200f, sinistra = 0f))
    }

    @Test
    fun annullaVersoSinistra() {
        assertEquals(HoldPhase.CANCELLED, prossima(HoldPhase.HOLDING, su = 0f, sinistra = 260f))
    }

    @Test
    fun sottoLeSoglieResta() {
        assertEquals(HoldPhase.HOLDING, prossima(HoldPhase.HOLDING, su = 150f, sinistra = 200f))
        assertEquals(HoldPhase.HOLDING, prossima(HoldPhase.HOLDING, su = -300f, sinistra = -300f))
    }

    @Test
    fun bloccatoNonTornaIndietro() {
        assertEquals(HoldPhase.LOCKED, prossima(HoldPhase.LOCKED, su = 0f, sinistra = 0f))
        assertEquals(HoldPhase.LOCKED, prossima(HoldPhase.LOCKED, su = 0f, sinistra = 400f))
    }
}
