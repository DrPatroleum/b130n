package pl.drpatroleum.pogoda

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ImgwTest {

    private val synopJson = """{"id_stacji":"12375","stacja":"Warszawa","data_pomiaru":"2026-11-28",
        "godzina_pomiaru":"12","temperatura":"-3.2","predkosc_wiatru":"2","kierunek_wiatru":"100",
        "wilgotnosc_wzgledna":"74.9","suma_opadu":"0.1","cisnienie":"1043.5"}"""

    private val warningsJson = """[
      {"id":"a","nazwa_zdarzenia":"Silny mróz","stopien":"1","prawdopodobienstwo":"75",
       "obowiazuje_do":"2026-11-29 08:00:00","obowiazuje_od":"2026-11-28 20:00:00",
       "opublikowano":"2026-11-28 11:49:00","tresc":"Temperatura minimalna około -15°C.",
       "komentarz":"Brak.","biuro":"CBPM","teryt":["1418","1406"]},
      {"id":"b","nazwa_zdarzenia":"Oblodzenie","stopien":"2","prawdopodobienstwo":"80",
       "obowiazuje_do":"2026-11-29 10:00:00","obowiazuje_od":"2026-11-28 22:00:00",
       "opublikowano":"2026-11-28 11:49:00","tresc":"Zamarzanie mokrej nawierzchni.",
       "komentarz":"","biuro":"CBPM","teryt":["1418"]},
      {"id":"c","nazwa_zdarzenia":"Silny wiatr","stopien":"1","prawdopodobienstwo":"70",
       "obowiazuje_do":"2026-11-29 08:00:00","obowiazuje_od":"2026-11-28 20:00:00",
       "opublikowano":"2026-11-28 11:49:00","tresc":"Porywy do 70 km/h.",
       "komentarz":"","biuro":"BPM Kraków","teryt":["1201"]}
    ]"""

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
        assertEquals("−3,2°", Fmt.temp(-3.2))
        assertEquals("wiatr 7 km/h wsch.", Fmt.wind(2.0, 100))
        assertEquals("wiatr: cisza", Fmt.wind(0.0, 0))
        assertEquals("płn.", Fmt.windDir(350, 3.0))
        assertEquals("płd.-zach.", Fmt.windDir(225, 3.0))
        assertEquals("opad 0,1 mm", Fmt.rain(0.1))
    }

    @Test fun warningsFilteredByCountyAndSortedByLevel() {
        val w = Imgw.parseWarnings(warningsJson, "1418")
        assertEquals(2, w.size)
        assertEquals("Oblodzenie", w[0].event)   // stopień 2 pierwszy
        assertEquals("Silny mróz", w[1].event)
        assertTrue(Imgw.parseWarnings(warningsJson, "1465").isEmpty())
    }

    @Test fun emptyOrOddWarningsResponse() {
        assertTrue(Imgw.parseWarnings("[]", "1418").isEmpty())
        assertTrue(Imgw.parseWarnings("{}", "1418").isEmpty())
    }

    @Test fun expiredWarningsHidden() {
        val w = Imgw.parseWarnings(warningsJson, "1418")
        val at = LocalDateTime.of(2026, 11, 29, 9, 0)
        assertEquals(listOf("Oblodzenie"), Imgw.active(w, at).map { it.event })
    }

    @Test fun warningTexts() {
        val w = Imgw.parseWarnings(warningsJson, "1418").last()
        assertEquals("⚠ Silny mróz (st. 1) do 29.11 08:00", Fmt.warningShort(w))
        assertEquals("28.11 20:00 – 29.11 08:00", Fmt.warningPeriod(w))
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
}
