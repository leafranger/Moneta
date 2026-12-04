package it.finanze.ezb

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SignedUrlsTest {
    @Test
    fun percorsoETokenDaUrlFirmato() {
        val u = "https://finanze.leafhomelab.duckdns.org/pictures/5.jpg?token=a%2Bb"
        assertEquals("pictures/5.jpg", SignedUrls.path(u))
        assertEquals("a+b", SignedUrls.token(u))
        assertEquals("pictures/5.jpg", SignedUrls.path("https://altro.host/pictures/5.jpg?token=a%2Bb"))
        assertEquals("icons/9.png", SignedUrls.path("https://x/icons/9.png?token=t"))
    }

    @Test
    fun prefissoDelPercorsoIgnorato() {
        assertEquals("pictures/5.jpg", SignedUrls.path("https://h/sub/pictures/5.jpg"))
    }

    @Test
    fun casiSenzaRisultato() {
        assertNull(SignedUrls.path("https://h/avatar/1.png"))
        assertNull(SignedUrls.path("https://h/pictures/"))
        assertNull(SignedUrls.path("non un url"))
        assertNull(SignedUrls.token("https://h/pictures/5.jpg"))
        assertNull(SignedUrls.token("non un url"))
    }
}
