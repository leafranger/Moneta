package it.finanze.app

import it.finanze.app.session.LoginGate
import it.finanze.app.session.LoginSkip
import it.finanze.app.session.SessionStatus
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// Quando mostrare il login: solo senza sessione valida, una volta per blocco, e a un punto sicuro
class LoginGateTest {

    @Test
    fun sessioneValidaNonMostraIlLogin() {
        assertFalse(LoginGate.mustShow(SessionStatus.Valid("m", "M", 1L), null, 1, true))
    }

    @Test
    fun accediSenzaLoginValeFinoAlProssimoBlocco() {
        assertFalse(LoginGate.mustShow(SessionStatus.None, 3, 3, true))
        assertTrue(LoginGate.mustShow(SessionStatus.None, 3, 4, true))
        assertTrue(LoginGate.mustShow(SessionStatus.None, null, 3, true))
    }

    @Test
    fun loSaltoSopravvivePerTuttoIlBlocco() {
        val salto = LoginSkip()
        assertTrue(LoginGate.mustShow(SessionStatus.None, salto.epoch.value, 2, true))
        salto.skip(2)
        // Girare il telefono ricrea l'Activity ma non il contenitore: il valore resta
        assertFalse(LoginGate.mustShow(SessionStatus.None, salto.epoch.value, 2, true))
        // Un nuovo blocco lo invalida da solo
        assertTrue(LoginGate.mustShow(SessionStatus.None, salto.epoch.value, 3, true))
        salto.clear()
        assertTrue(LoginGate.mustShow(SessionStatus.None, salto.epoch.value, 2, true))
    }

    @Test
    fun scadutaApparesoloAUnPuntoSicuro() {
        assertFalse(LoginGate.mustShow(SessionStatus.Expired, 1, 2, atSafePoint = false))
        assertTrue(LoginGate.mustShow(SessionStatus.Expired, 1, 2, atSafePoint = true))
    }
}
