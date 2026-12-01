package it.finanze.ezb

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetAddress

/**
 * Dove e come raggiungere ezBookkeeping.
 * @param baseUrl origine del server (es. `https://host/`); `api/v1/` viene aggiunto da [HttpCore].
 * @param token token API: non compare mai in [toString], log o URL.
 * @param lanOverride host da risolvere sempre a un indirizzo fisso (accesso da casa).
 */
class EzbConfig(
    val baseUrl: HttpUrl,
    val token: String,
    val timezone: String = "Europe/Rome",
    val lanOverride: Pair<String, InetAddress>? = null,
) {
    override fun toString(): String =
        "EzbConfig(baseUrl=$baseUrl, timezone=$timezone, lanOverride=${lanOverride?.first})"
}

/** Configurazioni dei due accessi esistenti del homelab (vedi documento di setup). */
object EzbConfigs {
    const val LAN_HOST = "finanze.leafhomelab.duckdns.org"
    const val TAILNET_HOST = "finanze.taile13f20.ts.net"

    /** Indirizzo del server di casa: Traefik su 443 instrada per nome host. */
    val LAN_ADDRESS: InetAddress = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 59))

    fun lan(token: String) = EzbConfig(
        baseUrl = "https://$LAN_HOST/".toHttpUrl(),
        token = token,
        lanOverride = LAN_HOST to LAN_ADDRESS,
    )

    fun tailnet(token: String) = EzbConfig(baseUrl = "https://$TAILNET_HOST/".toHttpUrl(), token = token)
}
