package it.finanze.app.domain

/** Font di Line Awesome con cui ezBookkeeping disegna le icone: `las` = [SOLID], `lab` (marchi) = [BRANDS]. */
enum class EzbIconFont { SOLID, BRANDS }

/** Glifo Line Awesome: font, codepoint e nome della classe CSS senza "la-" (es. "fish"). */
data class EzbGlyph(val font: EzbIconFont, val codepoint: Int, val name: String)

/**
 * Icone e colori di categorie e conti come nella web UI di ezBookkeeping: l'id dell'icona indica un
 * glifo di Line Awesome ([EzbIconTable], generata da scripts/genera-icone-ezb.sh; vedi
 * docs/superpowers/specs/ezb-category-icons.md).
 */
object EzbIcons {

    /**
     * Ripiego per id sconosciuti e icone personalizzate: "shapes" (id 561), lo stesso glifo che il server
     * dà alle categorie create automaticamente. Le icone personalizzate (iconType 1) hanno id generati
     * dal server, numeri enormi che non stanno mai nella tabella; le immagini non si scaricano perché il
     * server rifiuta il token API dell'app.
     */
    val FALLBACK: EzbGlyph = EzbIconTable.categorie.getValue("561")

    /** Trasferimenti: "exchange-alt" (id 4000). */
    val TRANSFER: EzbGlyph = EzbIconTable.categorie.getValue("4000")

    /** Glifo dell'icona di una categoria; [FALLBACK] se l'id manca o è sconosciuto. */
    fun category(iconId: String): EzbGlyph = EzbIconTable.categorie[iconId.trim()] ?: FALLBACK

    /** Glifo dell'icona di un conto; [FALLBACK] se l'id manca o è sconosciuto. */
    fun account(iconId: String): EzbGlyph = EzbIconTable.conti[iconId.trim()] ?: FALLBACK

    private val esadecimale = Regex("[0-9a-fA-F]{6}")

    /**
     * Colore ARGB opaco da un esadecimale `RRGGBB` senza #; null se non è valido o se è
     * `000000`, il valore predefinito di ezBookkeeping per "colore non scelto".
     */
    fun color(hex: String): Long? {
        val pulito = hex.trim()
        if (!pulito.matches(esadecimale) || pulito == "000000") return null
        return 0xFF000000L or pulito.toLong(16)
    }
}
