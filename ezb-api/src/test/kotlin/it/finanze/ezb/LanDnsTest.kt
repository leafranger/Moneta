package it.finanze.ezb

import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

// A casa l'host LAN va sempre su 192.168.1.59, senza usare il DNS del telefono
class LanDnsTest {

    private val server = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 59))
    private val dns = LanDns("finanze.leafhomelab.duckdns.org", server)

    @Test
    fun risolveSoloHostLan() {
        assertEquals(listOf(server), dns.lookup("finanze.leafhomelab.duckdns.org"))
        assertFalse(dns.lookup("localhost").contains(server))
    }

    @Test
    fun configLanUsaIndirizzoDiCasa() {
        val cfg = EzbConfigs.lan("t")
        assertEquals("finanze.leafhomelab.duckdns.org", cfg.baseUrl.host)
        assertEquals("finanze.leafhomelab.duckdns.org" to server, cfg.lanOverride)
        assertEquals("finanze.taile13f20.ts.net", EzbConfigs.tailnet("t").baseUrl.host)
    }
}
