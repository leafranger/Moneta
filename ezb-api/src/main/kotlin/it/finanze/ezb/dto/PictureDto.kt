package it.finanze.ezb.dto

import kotlinx.serialization.Serializable

/**
 * Foto caricata con `transaction/pictures/upload.json` (endpoint non documentato, v2.2.0).
 * `pictureId` va passato in `pictureIds` di add/modify. `originalUrl` contiene un token di
 * accesso alla foto: non va loggato.
 */
@Serializable
data class PictureDto(
    val pictureId: String,
    val originalUrl: String = "",
) {
    override fun toString(): String = "PictureDto(pictureId=$pictureId)"
}
