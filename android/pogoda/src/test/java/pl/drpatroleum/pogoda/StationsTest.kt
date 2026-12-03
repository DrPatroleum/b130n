package pl.drpatroleum.pogoda

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZonedDateTime

class StationsTest {

    private val now = ZonedDateTime.of(2026, 12, 3, 8, 34, 0, 0, WARSAW)   // 07:34 UTC

    // fragmenty w formacie api/data/meteo (czasy w UTC)
    private val meteoJson = """[
      {"kod_stacji":"252210290","nazwa_stacji":"RYBIENKO","lon":"21.429167","lat":"52.577778",
       "temperatura_gruntu":null,"temperatura_gruntu_data":null,"temperatura_powietrza":null,"temperatura_powietrza_data":null,
       "wiatr_kierunek":null,"wiatr_srednia_predkosc":null,"wilgotnosc_wzgledna":null,
       "opad_10min":"0","opad_10min_data":"2026-12-02 15:00:00"},
      {"kod_stacji":"352200375","nazwa_stacji":"WARSZAWA-OKĘCIE","lon":"20.961111","lat":"52.162778",
       "temperatura_gruntu":"-2","temperatura_gruntu_data":"2026-12-03 07:10:00",
       "temperatura_powietrza":"-2.7","temperatura_powietrza_data":"2026-12-03 07:10:00",
       "wiatr_kierunek":"180","wiatr_srednia_predkosc":"2.6","wilgotnosc_wzgledna":"95.3",
       "opad_10min":"0","opad_10min_data":"2026-12-03 07:10:00"},
      {"kod_stacji":"251200270","nazwa_stacji":"DĄBRÓWKA STARA","lon":"20.736944","lat":"51.780278",
       "temperatura_gruntu":null,"temperatura_gruntu_data":null,
       "temperatura_powietrza":"-3.6","temperatura_powietrza_data":"2026-12-03 07:20:00",
       "wiatr_kierunek":"90","wiatr_srednia_predkosc":"1.0","wilgotnosc_wzgledna":"97",
       "opad_10min":"0.2","opad_10min_data":"2026-12-03 07:20:00"},
      {"kod_stacji":"250200999","nazwa_stacji":"STARA STACJA","lon":"20.84","lat":"51.98",
       "temperatura_powietrza":"5.0","temperatura_powietrza_data":"2026-12-01 07:20:00",
       "opad_10min":"0","opad_10min_data":"2026-12-01 07:20:00"}
    ]"""

    @Test fun prettyNames() {
        assertEquals("Dąbrówka Stara", Meteo.prettyName("DĄBRÓWKA STARA"))
        assertEquals("Warszawa-Okęcie", Meteo.prettyName("WARSZAWA-OKĘCIE"))
        assertEquals("Kasprowy Wierch", Meteo.prettyName("KASPROWY WIERCH"))
    }

    @Test fun parsesAutomaticStation() {
        val list = Meteo.parseList(meteoJson)
        assertEquals(4, list.size)
        val ok = list[1]
        assertEquals("Warszawa-Okęcie", ok.synop.station)
        assertEquals(-2.7, ok.synop.temp!!, 0.001)
        assertEquals(2.6, ok.synop.windMs!!, 0.001)
        assertEquals(180, ok.synop.windDir)
        assertTrue(ok.synop.rain10min)
        assertNull(ok.synop.pressure)                               // stacje automatyczne nie mierzą ciśnienia
        assertEquals(8, ok.synop.localTime()!!.hour)                // 07:10 UTC = 08:10 w Polsce
        assertEquals(10, ok.synop.localTime()!!.minute)
        assertEquals(-2.0, ok.ground!!.temp, 0.001)
        assertNull(list[2].ground)                                  // Dąbrówka nie mierzy gruntu
        assertTrue(ok.synop.isAutomatic)
    }

    @Test fun singleStationResponseIsArrayWithOneRecord() {
        val one = """[{"kod_stacji":"352200375","nazwa_stacji":"WARSZAWA-OKĘCIE","lon":"20.96","lat":"52.16",
            "temperatura_powietrza":"-2.7","temperatura_powietrza_data":"2026-12-03 07:10:00"}]"""
        assertEquals("352200375", Meteo.parseOne(one)!!.synop.id)
    }

    @Test fun freshness() {
        val list = Meteo.parseList(meteoJson)
        assertFalse(Meteo.isFresh(list[0].synop, now))              // stacja tylko opadowa: brak temperatury
        assertTrue(Meteo.isFresh(list[1].synop, now))
        assertFalse(Meteo.isFresh(list[3].synop, now))              // pomiar sprzed dwóch dni
    }

    @Test fun nearestStationWithCurrentTemperature() {
        val pts = Meteo.points(Meteo.parseList(meteoJson), now)
        // Tarczyn: najbliżej jest "Stara stacja" (0,4 km), ale nie podaje temperatury;
        // z pozostałych Okęcie (ok. 22 km) jest minimalnie bliżej niż Dąbrówka Stara (ok. 23 km)
        val (st, km) = Meteo.nearest(pts, Gios.HOME_LAT, Gios.HOME_LON)!!
        assertEquals("352200375", st.id)
        assertTrue(km in 20.0..24.0)
        // Grójec: Dąbrówka Stara
        assertEquals("251200270", Meteo.nearest(pts, 51.866, 20.867)!!.first.id)
        // w Warszawie: Okęcie
        assertEquals("352200375", Meteo.nearest(pts, 52.2, 21.0)!!.first.id)
        assertEquals(pts, Meteo.pointsFromJson(Meteo.pointsToJson(pts)))
    }

    @Test fun pressureFromNearestSynopStation() {
        val dabrowka = Meteo.parseList(meteoJson)[2]
        val synops = listOf(
            Synop("12375", "Warszawa", "2026-12-03", 7, -2.5, 2.0, 180, 95.0, 0.0, 1031.2),
            Synop("12566", "Kraków-Balice", "2026-12-03", 7, 1.0, 2.0, 180, 80.0, 0.0, 1025.0),
        )
        val coords = mapOf("12375" to Coord(52.162778, 20.961111), "12566" to Coord(50.077778, 19.802222))
        val s = Meteo.withPressure(dabrowka.synop, dabrowka.coord, synops, coords)
        assertEquals(1031.2, s.pressure!!, 0.001)
        assertEquals("Warszawa, 45 km", s.pressureFrom)
        // stacja, która sama jest synoptyczną (w tym samym miejscu): bez dopisku "ze stacji"
        val ok = Meteo.parseList(meteoJson)[1]
        assertNull(Meteo.withPressure(ok.synop, ok.coord, synops, coords).pressureFrom)
    }

    @Test fun rankingFillsPressureForSynopStations() {
        val synops = listOf(Synop("12375", "Warszawa", "2026-12-03", 7, -2.5, 2.0, 180, 95.0, 0.0, 1031.2))
        val r = Meteo.rankingList(Meteo.parseList(meteoJson), synops, now)
        assertEquals(listOf("352200375", "251200270"), r.map { it.id })   // tylko z aktualną temperaturą
        assertEquals(1031.2, r[0].pressure!!, 0.001)
        assertNull(r[1].pressure)
    }

    @Test fun synopJsonRoundTrip() {
        val s = Meteo.parseList(meteoJson)[2].synop.copy(pressure = 1031.2, pressureFrom = "Warszawa, 44 km")
        assertEquals(s, Synop.fromJson(s.toJson()))
    }

    @Test fun rainPer10Minutes() {
        assertEquals("pada: 0,2 mm w 10 min", Fmt.rainWords(0.2, per10min = true))
        assertEquals("bez opadów", Fmt.rainWords(0.0, per10min = true))
    }

    // ---------------------------------------------------------------- prognoza Open-Meteo

    private val fcJson = """{
      "daily":{"time":["2026-12-03","2026-12-04","2026-12-05","2026-12-06"],
        "weather_code":[3,61,71,0],"temperature_2m_max":[1.2,3.4,-0.5,-2.0],"temperature_2m_min":[-3.1,0.2,-4.0,-8.5],
        "precipitation_sum":[0.0,4.2,2.1,0.0],"precipitation_probability_max":[5,80,65,0],
        "wind_speed_10m_max":[12.0,25.5,18.0,8.0],"wind_direction_10m_dominant":[180,250,300,90]},
      "hourly":{"time":["2026-12-04T00:00","2026-12-04T01:00","2026-12-04T03:00","2026-12-04T06:00","2026-12-05T00:00"],
        "temperature_2m":[0.5,0.4,0.3,0.2,-1.0],"precipitation_probability":[10,10,40,70,20],
        "precipitation":[0.0,0.0,0.2,0.8,0.0],"weather_code":[3,3,61,63,71],"wind_speed_10m":[10.0,11.0,14.0,18.0,9.0]}
    }"""

    @Test fun parsesForecast() {
        val fc = OpenMeteo.parse(fcJson)
        assertEquals(4, fc.days.size)
        assertEquals(LocalDate.of(2026, 12, 4), fc.days[1].date)
        assertEquals(61, fc.days[1].code)
        assertEquals(80, fc.days[1].precipProb)
        assertEquals(5, fc.hours.size)
    }

    @Test fun forecastRanges() {
        val fc = OpenMeteo.parse(fcJson)
        val today = LocalDate.of(2026, 12, 3)
        assertEquals(listOf(LocalDate.of(2026, 12, 4)), OpenMeteo.nextDays(fc, today, 1).map { it.date })
        assertEquals(3, OpenMeteo.nextDays(fc, today, 3).size)
        assertEquals(3, OpenMeteo.nextDays(fc, today, 7).size)          // tyle, ile jest w danych
        assertEquals(listOf(0, 3, 6), OpenMeteo.tomorrowHours(fc, today).map { it.time.hour })
    }

    @Test fun weatherCodesInPolish() {
        assertEquals("pochmurno", OpenMeteo.describe(3))
        assertEquals("słaby deszcz", OpenMeteo.describe(61))
        assertEquals("burza z gradem", OpenMeteo.describe(96))
        assertEquals(OpenMeteo.Icon.SLEET, OpenMeteo.icon(66))
        assertEquals(OpenMeteo.Icon.SUN, OpenMeteo.icon(1))
        assertEquals(OpenMeteo.Icon.STORM, OpenMeteo.icon(95))
    }

    @Test fun forecastUrlUsesDotDecimals() {
        val u = OpenMeteo.url(51.9785, 20.835)
        assertTrue(u.contains("latitude=51.9785&longitude=20.8350"))
        assertTrue(u.contains("timezone=Europe%2FWarsaw"))
    }
}
