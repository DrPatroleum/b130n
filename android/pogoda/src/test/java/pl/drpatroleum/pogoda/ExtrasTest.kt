package pl.drpatroleum.pogoda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtrasTest {

    private val stationsJson = """{"Lista stacji pomiarowych":[
      {"Identyfikator stacji":11,"Kod stacji":"DsCzerStraza","Nazwa stacji":"Czerniawa",
       "WGS84 φ N":"50.912475","WGS84 λ E":"15.312190","Nazwa miasta":"Czerniawa"},
      {"Identyfikator stacji":900,"Nazwa stacji":"Belsk-IGPAN",
       "WGS84 φ N":"51.836700","WGS84 λ E":"20.791700","Nazwa miasta":"Belsk Duży"},
      {"Identyfikator stacji":901,"Nazwa stacji":"Warszawa-Ursynów",
       "WGS84 φ N":"52.160772","WGS84 λ E":"21.033819","Nazwa miasta":"Warszawa"}
    ]}"""

    private val indexJson = """{"AqIndex":{"Identyfikator stacji pomiarowej":900,
      "Data wykonania obliczeń indeksu":"2026-11-28 13:20:00","Wartość indeksu":1,
      "Nazwa kategorii indeksu":"Dobry"}}"""

    @Test fun parsesNewGiosStationList() {
        val st = Gios.parseStations(stationsJson)
        assertEquals(3, st.size)
        assertEquals("Belsk-IGPAN", st[1].name)
        assertEquals(20.7917, st[1].lon, 0.0001)
    }

    @Test fun nearbyOnlyWithin30kmSortedByDistance() {
        val near = Gios.nearby(Gios.parseStations(stationsJson))
        assertEquals(listOf("Belsk-IGPAN", "Warszawa-Ursynów"), near.map { it.first.name })
        assertTrue(near[0].second in 15.0..17.0)
    }

    @Test fun parsesIndex() {
        val st = Gios.parseStations(stationsJson)[1]
        val a = Gios.parseIndex(indexJson, st, 16.0)!!
        assertEquals(1, a.value)
        assertEquals("Dobry", a.category)
        assertEquals("2026-11-28 13:20:00", a.time)
        assertEquals("powietrze: dobry (Belsk-IGPAN, 16 km)", airText(a))
    }

    @Test fun missingIndexValue() {
        val st = Gios.parseStations(stationsJson)[1]
        val a = Gios.parseIndex("""{"AqIndex":{"Wartość indeksu":null,"Nazwa kategorii indeksu":"Brak indeksu"}}""", st, 16.0)!!
        assertNull(a.value)
    }

    @Test fun windChillAndHeatIndex() {
        val s = Synop("1", "X", "2026-11-28", 12, -3.2, 2.0, 90, 75.0, 0.0, 1040.0)
        assertEquals(-6.2, Feels.of(-3.2, 2.0, 75.0)!!, 0.1)
        assertEquals("odczuwalna −6°C", Feels.text(s))
        assertTrue(Feels.of(32.0, 1.0, 60.0)!! in 35.0..40.0)
        assertNull(Feels.of(15.0, 5.0, 60.0))
        assertEquals("odczuwalna −3°C", Feels.text(s.copy(windMs = 0.0)))     // bez wiatru = rzeczywista
        assertEquals("odczuwalna 15°C", Feels.text(s.copy(temp = 15.2)))      // poza zakresem wzorów
        assertEquals("", Feels.text(s.copy(temp = null)))
    }

    @Test fun polandExtremesSkipPlatformAndOldMeasurements() {
        val l = listOf(
            Synop("1", "Kasprowy Wierch", "2026-11-28", 12, -14.8, 10.0, 270, 96.0, 0.0, null),
            Synop("2", "Hel", "2026-11-28", 12, 4.1, 5.0, 270, 80.0, 0.0, 1030.0),
            Synop("3", "Platforma", "2026-11-28", 12, 6.0, 5.0, 270, 80.0, 0.0, 1030.0),
            Synop("4", "Śnieżka", "2026-11-28", 11, -20.0, 5.0, 270, 80.0, 0.0, null),
        )
        val (c, w) = PolandNow.extremes(l)!!
        assertEquals("Kasprowy Wierch", c.station)
        assertEquals("Hel", w.station)
        assertEquals("↓ −14,8°C Kasprowy Wierch   ↑ 4,1°C Hel", PolandNow.text(l))
    }

    @Test fun historyMergeDedupesAndTrims() {
        val now = 1_000_000L
        val a = HistPoint(now - 3600, 1.0, 1000.0, 0.0, 1.0, 80.0)
        val b = HistPoint(now, 2.0, 1001.0, 0.2, 2.0, 81.0)
        val old = HistPoint(now - 80 * 3600, 0.0, null, null, null, null)
        val merged = History.merge(listOf(old, a), b, now)
        assertEquals(listOf(now - 3600, now), merged.map { it.t })
        val again = History.merge(merged, b.copy(temp = 2.5), now)
        assertEquals(2, again.size)
        assertEquals(2.5, again.last().temp!!, 0.001)
        val back = History.fromJson(History.toJson(again))
        assertEquals(again, back)
        assertNull(History.fromJson("[{\"t\":5}]").first().temp)
        assertTrue(History.fromJson("zepsute").isEmpty())
    }

    private fun at(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = java.time.ZonedDateTime.of(y, m, d, h, min, 0, 0, WARSAW)

    @Test fun dayAndNightInTarczyn() {
        val lat = Gios.HOME_LAT
        val lon = Gios.HOME_LON
        assertTrue(Sun.isDay(at(2026, 11, 28, 12), lat, lon))
        assertTrue(!Sun.isDay(at(2026, 11, 28, 17), lat, lon))   // listopad: zachód ok. 15:30
        assertTrue(Sun.isDay(at(2026, 6, 21, 20, 30), lat, lon))  // czerwiec: zachód ok. 21:00
        assertTrue(!Sun.isDay(at(2026, 6, 21, 22, 30), lat, lon))
        assertTrue(Sun.isDay(at(2026, 6, 21, 5), lat, lon))       // wschód ok. 4:15
    }

    @Test fun weatherIconFromImgwData() {
        fun s(t: Double?, rain: Double?, wind: Double = 2.0) = Synop("1", "X", "2026-11-28", 12, t, wind, 90, 80.0, rain, 1000.0)
        assertEquals(Wx.RAIN, Wx.of(s(5.0, 0.4), true))
        assertEquals(Wx.SNOW, Wx.of(s(-3.0, 0.2), true))
        assertEquals(Wx.SLEET, Wx.of(s(0.5, 0.2), true))
        assertEquals(Wx.WIND, Wx.of(s(5.0, 0.0, wind = 15.0), true))
        assertEquals(Wx.FROST, Wx.of(s(-12.0, 0.0), true))
        assertEquals(Wx.HEAT, Wx.of(s(31.0, null), true))
        assertEquals(Wx.DAY, Wx.of(s(-2.6, 0.0), true))
        assertEquals(Wx.NIGHT, Wx.of(s(-2.6, 0.0), false))
        assertEquals(Wx.DAY, Wx.of(null, true))
    }

    private val meteoJson = """[
      {"kod_stacji":"352200375","nazwa_stacji":"WARSZAWA-OKĘCIE","lon":"20.961111","lat":"52.162778"},
      {"kod_stacji":"251200270","nazwa_stacji":"DĄBRÓWKA STARA","lon":"20.736944","lat":"51.780278"},
      {"kod_stacji":"252200150","nazwa_stacji":"WARSZAWA-BIELANY","lon":"20.963333","lat":"52.281389"},
      {"kod_stacji":"354220155","nazwa_stacji":"HEL","lon":"18.811944","lat":"54.603611"},
      {"kod_stacji":"350190566","nazwa_stacji":"KRAKÓW-BALICE","lon":"19.802222","lat":"50.077778"}
    ]"""

    @Test fun synopCoordsFromMeteoList() {
        val m = StationCoords.fromMeteo(meteoJson, listOf("12375", "12155", "12566", "12150", "12999"))
        assertEquals(setOf("12375", "12155", "12566"), m.keys)   // 12150 nie pasuje do stacji 25…150 (to nie synop)
        assertEquals(52.162778, m["12375"]!!.lat, 1e-6)
        assertEquals(m, StationCoords.fromJson(StationCoords.toJson(m)))
    }

    @Test fun nearestStationToPhone() {
        val m = StationCoords.fromMeteo(meteoJson, listOf("12375", "12155", "12566"))
        assertEquals("12375", StationCoords.nearest(m, Gios.HOME_LAT, Gios.HOME_LON)!!.first)       // Tarczyn → Warszawa
        assertEquals("12566", StationCoords.nearest(m, 50.06, 19.94)!!.first)                     // Kraków → Balice
        assertEquals("12155", StationCoords.nearest(m, 54.5, 18.6)!!.first)                       // Gdynia → Hel
        assertEquals("12566", StationCoords.nearest(m, 52.2, 21.0, allowed = setOf("12566"))!!.first)
    }

    private fun minutesOfDay(t: java.time.ZonedDateTime) = t.hour * 60 + t.minute

    @Test fun sunriseSunsetInTarczyn() {
        val nov = SunCalc.times(java.time.LocalDate.of(2026, 11, 28), Gios.HOME_LAT, Gios.HOME_LON)!!
        assertTrue(kotlin.math.abs(minutesOfDay(nov.rise) - (7 * 60 + 18)) <= 5)   // ok. 7:18
        assertTrue(kotlin.math.abs(minutesOfDay(nov.set) - (15 * 60 + 30)) <= 5)   // ok. 15:30
        val jun = SunCalc.times(java.time.LocalDate.of(2026, 6, 21), Gios.HOME_LAT, Gios.HOME_LON)!!
        assertTrue(kotlin.math.abs(minutesOfDay(jun.rise) - (4 * 60 + 16)) <= 5)   // ok. 4:16, czas letni
        assertTrue(kotlin.math.abs(minutesOfDay(jun.set) - (21 * 60)) <= 5)       // ok. 21:00
        assertTrue(jun.dayLength.toHours() in 16..17)
    }

    @Test fun nextSunEvent() {
        val lat = Gios.HOME_LAT
        val lon = Gios.HOME_LON
        val (a, _) = SunCalc.next(at(2026, 11, 28, 6), lat, lon)!!
        assertEquals(false, a)                                                    // przed świtem: wschód
        val (b, _) = SunCalc.next(at(2026, 11, 28, 12), lat, lon)!!
        assertEquals(true, b)                                                     // w dzień: zachód
        val (c, t) = SunCalc.next(at(2026, 11, 28, 19), lat, lon)!!
        assertEquals(false, c)                                                    // wieczorem: jutrzejszy wschód
        assertEquals(29, t.dayOfMonth)
        assertEquals("2 h 15 min", SunCalc.duration(java.time.Duration.ofMinutes(135)))
        assertEquals("40 min", SunCalc.duration(java.time.Duration.ofMinutes(40)))
    }

    private fun hist(vararg p: Pair<Int, Double>) = p.map { (h, v) -> HistPoint(h * 3600L, v, 1000.0 + v, null, null, null) }

    @Test fun pressureTrendFromHistory() {
        // ciśnienie = 1000 + v: z 1042 trzy godziny temu do 1039,8 teraz
        val pts = hist(10 to 42.0, 11 to 41.5, 12 to 40.6, 13 to 39.8)
        assertEquals(-2.2, Trends.pressure3h(pts)!!, 0.001)
        assertEquals("spada", Trends.pressureWord(-2.2))
        assertEquals("stałe", Trends.pressureWord(0.4))
        assertEquals("szybko rośnie", Trends.pressureWord(4.0))
        assertEquals("gwałtownie spada", Trends.pressureWord(-7.0))
        assertNull(Trends.pressure3h(hist(12 to 40.0, 13 to 39.0)))              // za krótka historia
    }

    @Test fun temperatureVsYesterday() {
        val pts = hist(0 to -5.0, 1 to -4.0, 24 to -2.6)
        assertEquals(2.4, Trends.vsYesterday(pts)!!, 0.001)
        assertEquals("o 2,4°C cieplej niż wczoraj o tej porze", Trends.yesterdayText(2.4))
        assertEquals("o 1,0°C chłodniej niż wczoraj o tej porze", Trends.yesterdayText(-1.0))
        assertEquals("tyle samo co wczoraj o tej porze", Trends.yesterdayText(0.2))
        assertNull(Trends.vsYesterday(hist(20 to 1.0, 24 to 2.0)))
    }

    private val groundJson = """[
      {"kod_stacji":"352220385","nazwa_stacji":"SIEDLCE","temperatura_gruntu":"-3.8","temperatura_gruntu_data":"2026-12-03 07:10:00"},
      {"kod_stacji":"352200375","nazwa_stacji":"WARSZAWA-OKĘCIE","temperatura_gruntu":null,"temperatura_gruntu_data":null},
      {"kod_stacji":"252200150","nazwa_stacji":"WARSZAWA-BIELANY","temperatura_gruntu":"-9.9","temperatura_gruntu_data":"2026-12-03 07:10:00"}
    ]"""

    @Test fun groundTemperatureOnlyWhereMeasured() {
        val now = at(2026, 12, 3, 8, 34)
        val g = GroundTemp.of(groundJson, "12385", now)!!                 // Siedlce mierzy
        assertEquals(-3.8, g.temp, 0.001)
        assertEquals(8, g.time.hour)                                      // 07:10 UTC = 08:10 w Polsce
        assertEquals(10, g.time.minute)
        assertNull(GroundTemp.of(groundJson, "12375", now))               // Okęcie: brak pomiaru
        assertNull(GroundTemp.of(groundJson, "12150", now))               // kod 25… to nie stacja synoptyczna
        assertNull(GroundTemp.of(groundJson, "12385", at(2026, 12, 3, 13, 0)))   // pomiar sprzed ponad 3 h
        assertEquals("przy ziemi mróz: możliwy szron i ślisko", GroundTemp.frostHint(g, 1.5))
        assertNull(GroundTemp.frostHint(g, -2.0))                         // gdy i tak jest mróz, bez dopisku
    }
}
