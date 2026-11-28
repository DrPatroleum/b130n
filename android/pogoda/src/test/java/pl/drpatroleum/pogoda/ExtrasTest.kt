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
        assertEquals("odczuwalna −6°", Feels.text(s))
        assertTrue(Feels.of(32.0, 1.0, 60.0)!! in 35.0..40.0)
        assertNull(Feels.of(15.0, 5.0, 60.0))
        assertEquals("", Feels.text(s.copy(windMs = 0.0)))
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
        assertEquals("↓ −14,8° Kasprowy Wierch   ↑ 4,1° Hel", PolandNow.text(l))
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
}
