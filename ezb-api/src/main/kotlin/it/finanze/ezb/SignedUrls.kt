package it.finanze.ezb

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Estrae percorso e token dagli URL firmati che il server restituisce per foto e icone. */
object SignedUrls {
    private val radici = setOf("pictures", "icons")

    /**
     * Percorso relativo senza query e senza slash iniziale (`pictures/123.jpg`), a partire
     * dall'ultimo segmento `pictures` o `icons`: l'host e un eventuale prefisso non contano.
     */
    fun path(originalUrl: String): String? {
        val segmenti = originalUrl.toHttpUrlOrNull()?.pathSegments ?: return null
        val i = segmenti.indexOfLast { it in radici }
        if (i < 0) return null
        val resto = segmenti.drop(i)
        return if (resto.size >= 2 && resto.last().isNotEmpty()) resto.joinToString("/") else null
    }

    /** Valore decodificato del parametro `token`, o null. */
    fun token(originalUrl: String): String? = originalUrl.toHttpUrlOrNull()?.queryParameter("token")
}
