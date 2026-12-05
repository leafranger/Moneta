package it.finanze.app.images

import it.finanze.app.data.local.CachedImageEntity

/** Regole di conservazione delle immagini salvate. */
object ImagePolicy {

    /** Prima data (secondi Unix) delle foto da tenere; null con [days] == 0 ("sempre"). */
    fun windowStart(nowSec: Long, days: Int): Long? = if (days == 0) null else nowSec - days * 86_400L

    /** Percorsi delle immagini salvate che non sono più cercate. */
    fun toDelete(cached: List<CachedImageEntity>, wanted: Set<String>): List<String> =
        cached.map { it.path }.filter { it !in wanted }
}
