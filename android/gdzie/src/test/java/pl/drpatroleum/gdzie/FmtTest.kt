package pl.drpatroleum.gdzie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FmtTest {
    @Test fun dms() {
        assertEquals("52°00′00.0″ N", Fmt.dms(52.0, true))
        assertEquals("20°51′00.0″ E", Fmt.dms(20.85, false))
        assertEquals("0°30′00.0″ S", Fmt.dms(-0.5, true))
        // zaokrąglenie sekund do 60 przenosi się na minuty
        assertEquals("1°01′00.0″ E", Fmt.dms(1.0 + 59.99 / 3600 + 1.0 / 60 - 59.99 / 3600, false))
    }

    @Test fun compass() {
        assertEquals("N", Fmt.compass(0.0).first)
        assertEquals("N", Fmt.compass(359.0).first)
        assertEquals("NE", Fmt.compass(30.0).first)
        assertEquals("SW", Fmt.compass(225.0).first)
        assertEquals("zachód", Fmt.compass(-90.0).second)
    }

    @Test fun lteBands() {
        assertEquals("B20", Fmt.lteBand(6300)!!.first)
        assertEquals(806.0, Fmt.lteBand(6300)!!.second, 0.01)
        assertEquals("B3", Fmt.lteBand(1850)!!.first)
        assertEquals(1870.0, Fmt.lteBand(1850)!!.second, 0.01)
        assertEquals("B7", Fmt.lteBand(3100)!!.first)
        assertNull(Fmt.lteBand(5000))
    }

    @Test fun nr() {
        assertEquals(3600.0, Fmt.nrFreq(640_000)!!, 0.01)
        assertEquals("n78", Fmt.nrBand(3600.0))
        assertEquals(2100.0, Fmt.nrFreq(420_000)!!, 0.01)
    }

    @Test fun wifi() {
        assertEquals(1, Fmt.wifiChannel(2412))
        assertEquals(6, Fmt.wifiChannel(2437))
        assertEquals(13, Fmt.wifiChannel(2472))
        assertEquals(36, Fmt.wifiChannel(5180))
        assertEquals("5 GHz", Fmt.wifiBand(5180))
        assertEquals("WPA2", Fmt.wifiSecurity("[WPA2-PSK-CCMP][RSN-PSK-CCMP][ESS]"))
        assertEquals("WPA2/WPA3", Fmt.wifiSecurity("[RSN-PSK+SAE-CCMP][ESS]"))
        assertEquals("otwarta, bez hasła", Fmt.wifiSecurity("[ESS]"))
        assertTrue(Fmt.isRandomMac("da:a1:19:00:00:01"))
        assertFalse(Fmt.isRandomMac("00:1a:2b:3c:4d:5e"))
    }

    @Test fun operators() {
        assertEquals("Orange", Fmt.operator("260", "03"))
        assertEquals("Play", Fmt.operator("260", "06"))
        assertNull(Fmt.operator("262", "01"))
    }

    @Test fun gnss() {
        assertEquals("L1", Fmt.gnssBand(1575.42e6f))
        assertEquals("L5", Fmt.gnssBand(1176.45e6f))
        assertTrue(Fmt.isSecondFrequency(1176.45e6f))
        assertFalse(Fmt.isSecondFrequency(1575.42e6f))
    }

    @Test fun distances() {
        assertEquals(111_195.0, Fmt.haversine(52.0, 21.0, 53.0, 21.0), 50.0)
        assertEquals("350 m", Fmt.distance(347.0))
        assertEquals("2,4 km", Fmt.distance(2400.0))
    }
}
