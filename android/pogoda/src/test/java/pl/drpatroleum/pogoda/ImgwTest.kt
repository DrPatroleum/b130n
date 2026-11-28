package pl.drpatroleum.pogoda

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImgwTest {

    private val synopJson = """{"id_stacji":"12375","stacja":"Warszawa","data_pomiaru":"2026-11-28",
        "godzina_pomiaru":"12","temperatura":"-3.2","predkosc_wiatru":"2","kierunek_wiatru":"100",
        "wilgotnosc_wzgledna":"74.9","suma_opadu":"0.1","cisnienie":"1043.5"}"""

    @Test fun parsesSynop() {
        val s = Imgw.parseSynop(JSONObject(synopJson))
        assertEquals("Warszawa", s.station)
        assertEquals(-3.2, s.temp!!, 0.001)
        assertEquals(100, s.windDir)
        assertEquals(1043.5, s.pressure!!, 0.001)
    }

    @Test fun nullsDoNotCrash() {
        val s = Imgw.parseSynop(JSONObject("""{"id_stacji":"1","stacja":"X","data_pomiaru":"2026-11-28",
            "godzina_pomiaru":"6","temperatura":null,"predkosc_wiatru":null}"""))
        assertNull(s.temp)
        assertNull(s.windMs)
        assertEquals("–", Fmt.temp(s.temp))
        assertEquals("wiatr –", Fmt.wind(s.windMs, s.windDir))
    }

    @Test fun utcHourShownAsWarsawTime() {
        val s = Imgw.parseSynop(JSONObject(synopJson))
        assertEquals("pomiar 13:00", Fmt.measured(s))          // zima: UTC+1
        val summer = s.copy(date = "2026-07-01")
        assertEquals("pomiar 14:00", Fmt.measured(summer))     // lato: UTC+2
    }

    @Test fun formatsPolish() {
        assertEquals("−3,2°C", Fmt.temp(-3.2))
        assertEquals("wiatr 7 km/h wsch.", Fmt.wind(2.0, 100))
        assertEquals("wiatr: cisza", Fmt.wind(0.0, 0))
        assertEquals("płn.", Fmt.windDir(350, 3.0))
        assertEquals("płd.-zach.", Fmt.windDir(225, 3.0))
        assertEquals("opad 0,1 mm", Fmt.rain(0.1))
    }

    private fun st(name: String, t: Double?, rain: Double?) =
        Synop("1", name, "2026-11-28", 12, t, 1.0, 90, 80.0, rain, 1010.0)

    @Test fun sortsColdestFirstAndNullsLast() {
        val l = listOf(st("Łódź", 1.0, 0.0), st("Zakopane", -8.0, 2.5), st("Hel", null, 0.4), st("Gdańsk", 3.0, null))
        assertEquals(listOf("Zakopane", "Łódź", "Gdańsk", "Hel"), sortStations(l, SortKey.TEMP, true).map { it.station })
        assertEquals(listOf("Gdańsk", "Łódź", "Zakopane", "Hel"), sortStations(l, SortKey.TEMP, false).map { it.station })
        assertEquals(listOf("Zakopane", "Hel", "Łódź", "Gdańsk"), sortStations(l, SortKey.RAIN, false).map { it.station })
    }

    @Test fun sortsNamesPolishAlphabet() {
        val l = listOf(st("Łeba", 0.0, 0.0), st("Lublin", 0.0, 0.0), st("Śnieżka", 0.0, 0.0), st("Szczecin", 0.0, 0.0))
        assertEquals(listOf("Lublin", "Łeba", "Szczecin", "Śnieżka"), sortStations(l, SortKey.NAME, true).map { it.station })
    }

    @Test fun nextRefreshTime() {
        val z = WARSAW
        val now = java.time.ZonedDateTime.of(2026, 11, 28, 13, 25, 0, 0, z)
        val fresh = java.time.ZonedDateTime.of(2026, 11, 28, 13, 0, 0, 0, z)
        val stale = java.time.ZonedDateTime.of(2026, 11, 28, 12, 0, 0, 0, z)
        assertEquals(java.time.ZonedDateTime.of(2026, 11, 28, 14, 20, 0, 0, z), nextRefresh(now, fresh))
        assertEquals(now.plusMinutes(20), nextRefresh(now, stale))
        val early = java.time.ZonedDateTime.of(2026, 11, 28, 13, 5, 0, 0, z)
        assertEquals(java.time.ZonedDateTime.of(2026, 11, 28, 13, 20, 0, 0, z), nextRefresh(early, stale))
    }

    @Test fun windInWords() {
        assertEquals("łagodny wiatr ze wschodu", Fmt.windWords(14.0 / 3.6, 90))
        assertEquals("silny wiatr z północnego zachodu", Fmt.windWords(12.0, 315))
        assertEquals("słaby wiatr z południa", Fmt.windWords(2.0, 180))
        assertEquals("bezwietrznie", Fmt.windWords(0.0, 0))
        assertEquals("wichura z zachodu", Fmt.windWords(20.0, 270))
        assertEquals("umiarkowany wiatr", Fmt.windWords(7.0, null))
        assertEquals("silny wiatr z płn.-zach.", Fmt.windWords(12.0, 315, short = true))
        assertEquals("łagodny wiatr ze wschodu", Fmt.windWords(14.0 / 3.6, 90, short = true))
    }

    @Test fun pressureInWords() {
        assertEquals("ciśnienie bardzo wysokie", Fmt.pressureWords(1042.0))
        assertEquals("ciśnienie wysokie", Fmt.pressureWords(1025.0))
        assertEquals("ciśnienie w normie", Fmt.pressureWords(1013.0))
        assertEquals("ciśnienie niskie", Fmt.pressureWords(998.0))
        assertEquals("ciśnienie bardzo niskie", Fmt.pressureWords(975.0))
    }

    @Test fun rainInWords() {
        assertEquals("bez opadów", Fmt.rainWords(0.0))
        assertEquals("opad 0,4 mm", Fmt.rainWords(0.4))
    }
}
