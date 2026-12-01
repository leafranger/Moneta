package it.finanze.ezb

import okhttp3.Dns
import java.net.InetAddress

/**
 * Risolve [host] sempre ad [address], senza chiedere al DNS del telefono (che a casa può essere
 * un DNS privato pubblico e restituirebbe l'IP pubblico). Gli altri host usano il DNS di sistema.
 * SNI e header Host restano quelli del nome, quindi il certificato Let's Encrypt è valido.
 */
class LanDns(private val host: String, private val address: InetAddress) : Dns {
    override fun lookup(hostname: String): List<InetAddress> =
        if (hostname.equals(host, ignoreCase = true)) listOf(address) else Dns.SYSTEM.lookup(hostname)
}
