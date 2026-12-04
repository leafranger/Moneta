package it.finanze.app.ui.images

import it.finanze.app.images.ImagePolicy
import it.finanze.app.session.SessionStatus

/** Perché una foto non si vede sul telefono (design: stati delle miniature). */
enum class PictureMissing {
    NO_SESSION,
    OFFLINE,
    OUT_OF_WINDOW;

    /** Il testo sotto le miniature; [days] sono i giorni di conservazione scelti. */
    fun text(days: Int): String = when (this) {
        NO_SESSION -> "Accedi per vederla"
        OFFLINE -> "Si scarica a casa"
        OUT_OF_WINDOW -> "Oltre i $days giorni"
    }
}

/**
 * Perché una foto non c'è, null se è [saved]. Senza una sessione valida serve l'accesso; con la sessione
 * una foto fuori dalla finestra di conservazione non si scarica da sola, le altre arrivano a casa.
 */
fun pictureMissing(saved: Boolean, session: SessionStatus, inWindow: Boolean): PictureMissing? = when {
    saved -> null
    session !is SessionStatus.Valid -> PictureMissing.NO_SESSION
    !inWindow -> PictureMissing.OUT_OF_WINDOW
    else -> PictureMissing.OFFLINE
}

/**
 * Le miniature per i percorsi [paths] di una transazione del momento [time] (secondi epoch): un percorso vuoto
 * (URL che non si riconosce) si scarta; per ogni altro [pictureMissing] dice se e perché manca. [nowSec] e
 * [retentionDays] fissano la finestra di conservazione.
 */
fun pictureThumbs(
    paths: List<String>,
    saved: Set<String>,
    session: SessionStatus,
    time: Long,
    nowSec: Long,
    retentionDays: Int,
): List<PictureThumb> {
    val inizio = ImagePolicy.windowStart(nowSec, retentionDays)
    val inFinestra = inizio == null || time >= inizio
    return paths.filter { it.isNotEmpty() }.map { PictureThumb(it, pictureMissing(it in saved, session, inFinestra)) }
}

/** Una foto di una transazione: percorso nell'archivio e perché manca ([missing] null = salvata). */
data class PictureThumb(val path: String, val missing: PictureMissing?)
