package it.finanze.app

import it.finanze.app.update.AppRelease
import it.finanze.app.update.SemVer
import it.finanze.app.update.newerThan
import it.finanze.app.update.parseReleases
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReleasesTest {

    @Test fun versioniSemver() {
        assertEquals(SemVer(0, 3, 0), SemVer.parse("v0.3.0"))
        assertEquals(SemVer(0, 3, 0), SemVer.parse("0.3.0"))
        assertTrue(SemVer.parse("0.10.2")!! > SemVer.parse("0.9.9")!!)
        assertTrue(SemVer.parse("1.0.0")!! > SemVer.parse("0.99.99")!!)
        assertEquals("0.3.0", SemVer(0, 3, 0).toString())
    }

    @Test fun tagNonSemverIgnorati() {
        assertNull(SemVer.parse("v0.3"))
        assertNull(SemVer.parse("prova"))
        assertNull(SemVer.parse("v1.2.3-beta"))
        assertNull(SemVer.parse(""))
    }

    @Test fun elencoSenzaBozzeETagStrani() {
        val elenco = parseReleases(RELEASES_JSON)
        assertEquals(listOf(SemVer(0, 3, 1), SemVer(0, 3, 0)), elenco.map { it.version })
        val nuova = elenco.first()
        assertEquals(11L, nuova.apk!!.id)
        assertEquals("moneta-0.3.1.apk", nuova.apk!!.name)
        assertEquals(8_600_000L, nuova.apk!!.size)
        assertEquals("### Correzioni\n- Foto", nuova.notes)
        assertEquals("", elenco[1].notes)
        assertEquals(java.time.Instant.parse("2026-12-04T09:00:00Z"), elenco[1].publishedAt)
    }

    @Test fun releaseSenzaApkRestaNellElenco() {
        val json = """[{"tag_name":"v0.5.0","draft":false,"prerelease":false,"published_at":null,"body":"x","assets":[]}]"""
        val elenco = parseReleases(json)
        assertEquals(1, elenco.size)
        assertNull(elenco[0].apk)
        assertNull(elenco[0].publishedAt)
    }

    @Test fun preReleaseIgnorata() {
        val json = """[{"tag_name":"v0.5.0","draft":false,"prerelease":true,"published_at":null,"body":"","assets":[]}]"""
        assertTrue(parseReleases(json).isEmpty())
    }

    @Test fun versionePiuNuova() {
        val elenco = parseReleases(RELEASES_JSON)
        assertEquals(SemVer(0, 3, 1), newerThan(SemVer(0, 3, 0), elenco)?.version)
        assertNull(newerThan(SemVer(0, 3, 1), elenco))
        val senzaApk = AppRelease(SemVer(0, 4, 0), null, "", null)
        assertEquals(SemVer(0, 3, 1), newerThan(SemVer(0, 3, 0), listOf(senzaApk) + elenco)?.version)
    }
}
