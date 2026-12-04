package it.finanze.app.domain

/** Font di Line Awesome con cui ezBookkeeping disegna le icone: `las` = [SOLID], `lab` (marchi) = [BRANDS]. */
enum class EzbIconFont { SOLID, BRANDS }

/** Glifo Line Awesome: font, codepoint e nome della classe CSS senza "la-" (es. "fish"). */
data class EzbGlyph(
    val font: EzbIconFont,
    val codepoint: Int,
    val name: String,
    /** Id dell'icona personalizzata (immagine in [EzbIcons.customIconPath]); null per i glifi normali. */
    val customIconId: String? = null,
)

/**
 * Icone e colori di categorie e conti come nella web UI di ezBookkeeping: l'id dell'icona indica un
 * glifo di Line Awesome ([EzbIconTable], generata da scripts/genera-icone-ezb.sh; vedi
 * docs/superpowers/specs/ezb-category-icons.md).
 */
object EzbIcons {

    /**
     * Ripiego per id sconosciuti e icone personalizzate: "shapes" (id 561), lo stesso glifo che il server
     * dà alle categorie create automaticamente. Le icone personalizzate (iconType 1) hanno id generati
     * dal server, numeri enormi che non stanno mai nella tabella: il glifo di ripiego porta il loro id
     * ([EzbGlyph.customIconId]) e l'immagine, scaricata con la sessione, si disegna al suo posto; senza
     * sessione o immagine resta il ripiego.
     */
    val FALLBACK: EzbGlyph = EzbIconTable.categorie.getValue("561")

    /** Trasferimenti: "exchange-alt" (id 4000). */
    val TRANSFER: EzbGlyph = EzbIconTable.categorie.getValue("4000")

    /** Percorso nell'archivio immagini dell'icona personalizzata [id]. */
    fun customIconPath(id: String) = "icons/$id.png"

    /**
     * Glifo dell'icona di una categoria; [FALLBACK] se l'id manca o è sconosciuto. Con [iconType] 1 (icona
     * personalizzata) e un id non vuoto è [FALLBACK] con [EzbGlyph.customIconId].
     */
    fun category(iconId: String, iconType: Int = 0): EzbGlyph {
        val id = iconId.trim()
        if (iconType == 1 && id.isNotEmpty()) return FALLBACK.copy(customIconId = id)
        return EzbIconTable.categorie[id] ?: FALLBACK
    }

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
