package pl.drpatroleum.bieganie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class CalcTest {
    @Test fun seconds() {
        assertEquals(36 * 60 + 20, Calc.seconds("", "36", "20"))
        assertEquals(3600 + 9 * 60 + 32, Calc.seconds("1", "09", "32"))
        assertNull(Calc.seconds("", "60", "0"))
        assertNull(Calc.seconds("", "10", "61"))
        assertNull(Calc.seconds("", "", ""))
        assertNull(Calc.seconds("x", "1", "1"))
    }

    @Test fun km() {
        assertEquals(5.07, Calc.parseKm("5,07")!!, 1e-9)
        assertEquals(5.07, Calc.parseKm(" 5.07 ")!!, 1e-9)
        assertNull(Calc.parseKm("0"))
        assertNull(Calc.parseKm("5,0,7"))
        assertEquals("667,94", Calc.km(667.94))
    }

    @Test fun formats() {
        assertEquals("77:47:18", Calc.hms(280038))
        assertEquals("0:05:00", Calc.hms(300))
        assertEquals("7,96", Calc.kg(61291))
        assertEquals("7:10 /km", Calc.pace(2180, 5.07))
        assertEquals("–", Calc.pace(100, 0.0))
        assertEquals("01.03.2026", Calc.date("2026-03-01"))
    }

    @Test fun plural() {
        assertEquals("1 bieg", Calc.runs(1))
        assertEquals("3 biegi", Calc.runs(3))
        assertEquals("12 biegów", Calc.runs(12))
        assertEquals("22 biegi", Calc.runs(22))
        assertEquals("100 biegów", Calc.runs(100))
    }

    /** Historia z Excela daje te same sumy co arkusz (czas policzony poprawnie, z każdego wiersza). */
    @Test fun history() {
        val rows = File("src/main/assets/historia.csv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }
        val runs = rows.mapIndexed { i, l ->
            val p = l.split(';')
            Run(i + 1L, p[0].toInt(), null, p[1].toInt(), p[2].toDouble(), p[3].toInt())
        }
        fun of(y: Int) = Calc.summary(runs.filter { it.year == y })
        assertEquals(100, of(2024).count)
        assertEquals("667,94", Calc.km(of(2024).km))
        assertEquals("7,96", Calc.kg(of(2024).kcal))
        assertEquals("77:47:18", Calc.hms(of(2024).seconds))
        assertEquals("619,82", Calc.km(of(2025).km))
        assertEquals("339,35", Calc.km(of(2026).km))
    }
}
