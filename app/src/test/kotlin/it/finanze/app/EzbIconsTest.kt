package it.finanze.app

import it.finanze.app.domain.EzbIcons
import it.finanze.app.domain.IconKey2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

// Le categorie mostrano l'icona e il colore scelti su ezBookkeeping
class EzbIconsTest {

    // Copia degli id di docs/superpowers/specs/ezb-category-icons.md (236 voci)
    private val idEzb = listOf(
        "1", "2", "10", "11", "12", "13", "30", "31", "32", "40", "41", "42", "43", "44", "60", "61",
        "70", "71", "72", "100", "110", "130", "140", "150", "170", "171", "180", "190", "200", "201", "202", "210",
        "211", "212", "220", "221", "222", "223", "224", "230", "231", "232", "240", "241", "250", "251", "252", "253",
        "260", "270", "271", "290", "300", "310", "311", "320", "330", "331", "332", "333", "340", "341", "342", "343",
        "350", "351", "370", "380", "390", "391", "400", "410", "420", "421", "430", "431", "440", "441", "442", "443",
        "450", "451", "460", "470", "471", "480", "490", "500", "510", "511", "512", "513", "514", "515", "516", "517",
        "518", "519", "520", "521", "522", "523", "524", "530", "531", "532", "540", "541", "542", "550", "551", "552",
        "553", "554", "555", "560", "561", "562", "563", "564", "565", "570", "571", "580", "581", "582", "583", "589",
        "590", "591", "592", "593", "594", "595", "596", "597", "599", "600", "610", "611", "620", "640", "660", "680",
        "700", "710", "711", "720", "760", "780", "800", "810", "811", "820", "821", "840", "850", "860", "861", "862",
        "863", "870", "880", "881", "890", "891", "892", "893", "900", "910", "920", "930", "950", "960", "970", "980",
        "981", "990", "1000", "1010", "1020", "1021", "1022", "1023", "1024", "1025", "1026", "1027", "1100", "2000", "2010", "2020",
        "2021", "2080", "2100", "2101", "3010", "3100", "4000", "4900", "5000", "5010", "5020", "5030", "5040", "5050", "5100", "5101",
        "5102", "5200", "6000", "6001", "6010", "6100", "6101", "6200", "6300", "6400", "6410", "6500", "6501", "6502", "6503", "7000",
        "7001", "7100", "7200", "7300", "7301", "8000", "8100", "9000", "9001", "9002", "9100", "9101",
    )

    @Test
    fun iconeNote() {
        assertEquals(IconKey2.COFFEE, EzbIcons.key("31", "x"))
        assertEquals(IconKey2.FUEL, EzbIcons.key("341", "x"))
        assertEquals(IconKey2.SHOPPING_CART, EzbIcons.key("5102", "x"))
    }

    @Test
    fun idSconosciutoUsaIlNome() {
        assertEquals(IconKey2.COFFEE, EzbIcons.key("999999", "Caffè"))
        assertEquals(IconKey2.COFFEE, EzbIcons.key("0", "Caffè"))
        assertEquals(IconKey2.COFFEE, EzbIcons.key("", "Caffè"))
        assertEquals(IconKey2.OTHER, EzbIcons.key("", "Varie"))
    }

    @Test
    fun ogniIdHaUnaVoce() {
        val mancanti = idEzb.filterNot { it in EzbIcons.mappedIds }
        assertTrue("Id senza icona: $mancanti", mancanti.isEmpty())
    }

    @Test
    fun colore() {
        assertEquals(0xFFFF6B00, EzbIcons.color("FF6B00"))
        assertEquals(0xFFFF6B00, EzbIcons.color("ff6b00"))
        assertNull(EzbIcons.color(""))
        assertNull(EzbIcons.color("zzz"))
        assertNull(EzbIcons.color("FF6B0"))
        // "000000" è il predefinito di ezBookkeeping: colore non scelto
        assertNull(EzbIcons.color("000000"))
    }
}
