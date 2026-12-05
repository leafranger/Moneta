package it.finanze.app.update

import java.time.Instant
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Versione MAJOR.MINOR.PATCH, come nei tag delle release ("v0.3.0"). */
data class SemVer(val major: Int, val minor: Int, val patch: Int) : Comparable<SemVer> {
    override fun compareTo(other: SemVer): Int =
        compareValuesBy(this, other, SemVer::major, SemVer::minor, SemVer::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val FORMATO = Regex("""v?(\d+)\.(\d+)\.(\d+)""")

        /** "0.3.0" o "v0.3.0"; null per tutto il resto (anche le pre-release come "1.2.3-beta"). */
        fun parse(text: String): SemVer? = FORMATO.matchEntire(text.trim())?.destructured?.let { (a, b, c) ->
            SemVer(a.toInt(), b.toInt(), c.toInt())
        }
    }
}

/** L'APK allegato a una release. */
data class ApkAsset(val id: Long, val name: String, val size: Long)

/** Una release pubblicata: versione, data, note (markdown) e APK, se allegato. */
data class AppRelease(val version: SemVer, val publishedAt: Instant?, val notes: String, val apk: ApkAsset?)

@Serializable
private data class ReleaseDto(
    @SerialName("tag_name") val tagName: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    @SerialName("published_at") val publishedAt: String? = null,
    val body: String? = null,
    val assets: List<AssetDto> = emptyList(),
)

@Serializable
private data class AssetDto(val id: Long, val name: String, val size: Long)

private val json = Json { ignoreUnknownKeys = true }

/** Le release dalla risposta di GitHub, senza bozze, pre-release e tag non semver; dalla più nuova. */
fun parseReleases(text: String): List<AppRelease> =
    json.decodeFromString<List<ReleaseDto>>(text)
        .filter { !it.draft && !it.prerelease }
        .mapNotNull { dto ->
            val versione = SemVer.parse(dto.tagName) ?: return@mapNotNull null
            AppRelease(
                version = versione,
                publishedAt = dto.publishedAt?.let { runCatching { Instant.parse(it) }.getOrNull() },
                notes = dto.body.orEmpty(),
                apk = dto.assets.firstOrNull { it.name.endsWith(".apk", ignoreCase = true) }?.let { ApkAsset(it.id, it.name, it.size) },
            )
        }
        .sortedByDescending { it.version }

/** La release più nuova di [installed] che ha un APK da installare, o null. */
fun newerThan(installed: SemVer, releases: List<AppRelease>): AppRelease? =
    releases.filter { it.apk != null && it.version > installed }.maxByOrNull { it.version }
