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
    token: String,
    val timezone: String = "Europe/Rome",
    val lanOverride: Pair<String, InetAddress>? = null,
) {
    /** Token senza spazi o a capo incollati per sbaglio. */
    val token: String = token.trim()

    init {
        // Un carattere non valido farebbe fallire OkHttp sul thread di rete (crash su Android).
        // Il messaggio non contiene il token.
        require(this.token.isNotEmpty() && this.token.all { it in '!'..'~' }) {
            "Token API non valido: deve contenere solo caratteri ASCII stampabili, senza spazi"
        }
    }

    override fun toString(): String =
        "EzbConfig(baseUrl=$baseUrl, timezone=$timezone, lanOverride=${lanOverride?.first})"
}

/** Server senza token: serve al login, che avviene prima di avere un token. */
data class EzbBase(
    val baseUrl: HttpUrl,
    val timezone: String = "Europe/Rome",
    val lanOverride: Pair<String, InetAddress>? = null,
)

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

    fun lanBase() = EzbBase(baseUrl = "https://$LAN_HOST/".toHttpUrl(), lanOverride = LAN_HOST to LAN_ADDRESS)

    fun tailnet(token: String) = EzbConfig(baseUrl = "https://$TAILNET_HOST/".toHttpUrl(), token = token)
}
