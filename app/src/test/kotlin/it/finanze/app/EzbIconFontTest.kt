package it.finanze.app

import it.finanze.app.domain.EzbIconFont
import it.finanze.app.domain.EzbIconTable
import it.finanze.app.domain.EzbIcons
import java.io.File
import java.nio.ByteBuffer
import org.junit.Assert.assertTrue
import org.junit.Test

// Ogni glifo della tabella esiste davvero nel font in cui lo si cerca (solid o brands)
class EzbIconFontTest {

    private val fontDir = File("src/main/res/font")

    private val font = mapOf(
        EzbIconFont.SOLID to Cmap(File(fontDir, "la_solid_900.ttf").readBytes()),
        EzbIconFont.BRANDS to Cmap(File(fontDir, "la_brands_400.ttf").readBytes()),
    )

    @Test
    fun ogniGlifoStaNelSuoFont() {
        val glifi = EzbIconTable.categorie.values + EzbIconTable.conti.values + EzbIcons.FALLBACK + EzbIcons.TRANSFER
        val mancanti = glifi.filterNot { font.getValue(it.font).has(it.codepoint) }.map { it.name }
        assertTrue("Glifi assenti dal font: $mancanti", mancanti.isEmpty())
    }

    @Test
    fun ilControlloRiconosceUnGlifoAssente() {
        // il pesce non è un marchio: nel font brands non c'è
        assertTrue(!font.getValue(EzbIconFont.BRANDS).has(0xf578))
    }

    /** Lettore minimo della tabella cmap di un TrueType (sottotabella formato 4, Unicode BMP). */
    private class Cmap(bytes: ByteBuffer) {
        constructor(bytes: ByteArray) : this(ByteBuffer.wrap(bytes))

        private val b = bytes
        private val sub: Int

        init {
            val tabelle = b.getShort(4).toInt() and 0xFFFF
            val cmap = (0 until tabelle).map { 12 + it * 16 }
                .first { String(ByteArray(4) { i -> b.get(it + i) }, Charsets.US_ASCII) == "cmap" }
                .let { b.getInt(it + 8) }
            val n = b.getShort(cmap + 2).toInt() and 0xFFFF
            sub = (0 until n).map { cmap + 4 + it * 8 }
                .map { cmap + b.getInt(it + 4) }
                .first { b.getShort(it).toInt() == 4 }
        }

        private fun u16(at: Int) = b.getShort(at).toInt() and 0xFFFF

        fun has(c: Int): Boolean {
            val seg = u16(sub + 6) / 2
            val ends = sub + 14
            val starts = ends + seg * 2 + 2
            val deltas = starts + seg * 2
            val offsets = deltas + seg * 2
            for (i in 0 until seg) {
                if (c > u16(ends + i * 2)) continue
                val start = u16(starts + i * 2)
                if (c < start) return false
                val delta = u16(deltas + i * 2)
                val off = u16(offsets + i * 2)
                val glifo = if (off == 0) {
                    (c + delta) and 0xFFFF
                } else {
                    val g = u16(offsets + i * 2 + off + (c - start) * 2)
                    if (g == 0) 0 else (g + delta) and 0xFFFF
                }
                return glifo != 0
            }
            return false
        }
    }
}
