package pl.drpatroleum.pogoda

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

// ================================================================ jakość powietrza (GIOŚ, nowe API v1)

data class AirStation(val id: Int, val name: String, val city: String, val lat: Double, val lon: Double)

/** Indeks jakości powietrza GIOŚ: 0 bardzo dobry … 5 bardzo zły; null = brak indeksu. */
data class Air(val stationName: String, val distanceKm: Double, val value: Int?, val category: String, val time: String)

object Gios {
    private const val BASE = "https://api.gios.gov.pl/pjp-api/v1/rest"

    /** Tarczyn (rynek). Szukamy stacji GIOŚ wokół tego punktu. */
    const val HOME_LAT = 51.9785
    const val HOME_LON = 20.8350
    const val MAX_KM = 30.0

    fun fetchStations(): List<AirStation> = parseStations(Imgw.get("$BASE/station/findAll?page=0&size=500"))

    fun fetchIndexRaw(stationId: Int): String = Imgw.get("$BASE/aqindex/getIndex/$stationId")

    private fun JSONObject.s(k: String) = if (!has(k) || isNull(k)) "" else optString(k).trim()

    fun parseStations(json: String): List<AirStation> {
        val o = JSONObject(json)
        val a: JSONArray = o.optJSONArray("Lista stacji pomiarowych") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val st = a.optJSONObject(i) ?: return@mapNotNull null
            val lat = st.s("WGS84 φ N").replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            val lon = st.s("WGS84 λ E").replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            AirStation(st.optInt("Identyfikator stacji"), st.s("Nazwa stacji"), st.s("Nazwa miasta"), lat, lon)
        }
    }

    /** Stacje w promieniu MAX_KM od Tarczyna, od najbliższej. */
    fun nearby(all: List<AirStation>, lat: Double = HOME_LAT, lon: Double = HOME_LON): List<Pair<AirStation, Double>> =
        all.map { it to distanceKm(lat, lon, it.lat, it.lon) }.filter { it.second <= MAX_KM }.sortedBy { it.second }

    fun parseIndex(json: String, station: AirStation, km: Double): Air? {
        val idx = JSONObject(json).optJSONObject("AqIndex") ?: return null
        val value = if (!idx.has("Wartość indeksu") || idx.isNull("Wartość indeksu")) null
            else idx.optInt("Wartość indeksu", -1).takeIf { it >= 0 }
        val time = idx.keys().asSequence().firstOrNull { it.startsWith("Data") }?.let { idx.s(it) } ?: ""
        return Air(station.name, km, value, idx.s("Nazwa kategorii indeksu"), time)
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * r * asin(sqrt(a))
    }
}

// ================================================================ temperatura odczuwalna

object Feels {
    /**
     * Zimą wskaźnik chłodu wiatru (formuła JAG/TI, dla T ≤ 10°C i wiatru > 4,8 km/h),
     * latem wskaźnik upału (Rothfusz, dla T ≥ 27°C i wilgotności ≥ 40%). Poza tym null.
     */
    fun of(t: Double?, windMs: Double?, humidity: Double?): Double? {
        if (t == null) return null
        val v = (windMs ?: 0.0) * 3.6
        if (t <= 10 && v > 4.8) {
            val p = v.pow(0.16)
            return 13.12 + 0.6215 * t - 11.37 * p + 0.3965 * t * p
        }
        if (t >= 27 && humidity != null && humidity >= 40) {
            val f = t * 9 / 5 + 32
            val h = humidity
            val hi = -42.379 + 2.04901523 * f + 10.14333127 * h - 0.22475541 * f * h - 0.00683783 * f * f -
                0.05481717 * h * h + 0.00122874 * f * f * h + 0.00085282 * f * h * h - 0.00000199 * f * f * h * h
            return (hi - 32) * 5 / 9
        }
        return null
    }

    /** "odczuwalna −8°" tylko, gdy różni się od rzeczywistej o co najmniej stopień. */
    fun text(s: Synop?): String {
        val f = of(s?.temp, s?.windMs, s?.humidity) ?: return ""
        val t = s?.temp ?: return ""
        if (kotlin.math.abs(f - t) < 1.0) return ""
        return "odczuwalna " + f.roundToInt().toString().replace("-", "−") + "°C"
    }
}

// ================================================================ "Polska teraz"

object PolandNow {
    /** Najzimniejsza i najcieplejsza stacja z najnowszego pomiaru. Platforma na Bałtyku pominięta. */
    fun extremes(all: List<Synop>): Pair<Synop, Synop>? {
        val newest = all.mapNotNull { it.localTime() }.maxOrNull() ?: return null
        val cur = all.filter { it.temp != null && it.localTime() == newest && it.station != "Platforma" }
        if (cur.isEmpty()) return null
        return cur.minBy { it.temp!! } to cur.maxBy { it.temp!! }
    }

    fun text(all: List<Synop>): String {
        val (c, w) = extremes(all) ?: return ""
        return "↓ ${Fmt.temp(c.temp)} ${c.station}   ↑ ${Fmt.temp(w.temp)} ${w.station}"
    }
}

// ================================================================ historia pomiarów

/** Jeden pomiar z historii; czas jako sekundy od epoki (UTC). */
data class HistPoint(
    val t: Long,
    val temp: Double?,
    val pressure: Double?,
    val rain: Double?,
    val windMs: Double?,
    val humidity: Double?,
)

object History {
    const val KEEP_HOURS = 72L

    fun point(s: Synop): HistPoint? {
        val t = s.localTime()?.toEpochSecond() ?: return null
        return HistPoint(t, s.temp, s.pressure, s.rain, s.windMs, s.humidity)
    }

    /** Dodaje pomiar (bez duplikatów tej samej godziny) i wyrzuca starsze niż KEEP_HOURS. */
    fun merge(list: List<HistPoint>, p: HistPoint?, nowSec: Long): List<HistPoint> {
        val all = if (p == null) list else list.filter { it.t != p.t } + p
        return all.filter { it.t >= nowSec - KEEP_HOURS * 3600 }.sortedBy { it.t }
    }

    fun toJson(list: List<HistPoint>): String {
        val a = JSONArray()
        list.forEach { p ->
            a.put(JSONObject().apply {
                put("t", p.t)
                p.temp?.let { put("temp", it) }
                p.pressure?.let { put("p", it) }
                p.rain?.let { put("r", it) }
                p.windMs?.let { put("w", it) }
                p.humidity?.let { put("h", it) }
            })
        }
        return a.toString()
    }

    fun fromJson(json: String?): List<HistPoint> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                fun d(k: String) = if (o.has(k)) o.getDouble(k) else null
                HistPoint(o.getLong("t"), d("temp"), d("p"), d("r"), d("w"), d("h"))
            }
        }.getOrDefault(emptyList())
    }

    fun last(list: List<HistPoint>, hours: Int, nowSec: Long) = list.filter { it.t >= nowSec - hours * 3600L }
}

fun airText(a: Air?): String {
    if (a == null) return ""
    val cat = a.category.ifBlank { "brak indeksu" }.lowercase(Locale("pl", "PL"))
    return "powietrze: $cat (${a.stationName}, ${a.distanceKm.roundToInt()} km)"
}

// ================================================================ dzień czy noc

object Sun {
    /** Wysokość Słońca nad horyzontem w stopniach (wzory NOAA, dokładność rzędu minut). */
    fun elevation(t: java.time.ZonedDateTime, lat: Double, lon: Double): Double {
        val u = t.withZoneSameInstant(java.time.ZoneOffset.UTC)
        val hour = u.hour + u.minute / 60.0
        val g = 2 * Math.PI / 365 * (u.dayOfYear - 1 + (hour - 12) / 24)
        val decl = 0.006918 - 0.399912 * cos(g) + 0.070257 * sin(g) - 0.006758 * cos(2 * g) +
            0.000907 * sin(2 * g) - 0.002697 * cos(3 * g) + 0.00148 * sin(3 * g)
        val eqTime = 229.18 * (0.000075 + 0.001868 * cos(g) - 0.032077 * sin(g) - 0.014615 * cos(2 * g) - 0.040849 * sin(2 * g))
        val solarMin = hour * 60 + eqTime + 4 * lon
        val ha = Math.toRadians(solarMin / 4 - 180)
        val la = Math.toRadians(lat)
        val cosZen = (sin(la) * sin(decl) + cos(la) * cos(decl) * cos(ha)).coerceIn(-1.0, 1.0)
        return 90 - Math.toDegrees(kotlin.math.acos(cosZen))
    }

    fun isDay(t: java.time.ZonedDateTime, lat: Double, lon: Double) = elevation(t, lat, lon) > -0.833
}

// ================================================================ ikona pogody z danych IMGW

/**
 * Stacje synoptyczne IMGW nie podają zachmurzenia, więc ikona opiera się na tym, co jest:
 * opad (i temperatura, żeby odróżnić deszcz od śniegu), silny wiatr, mróz, upał oraz pora dnia.
 */
enum class Wx(val label: String) {
    RAIN("deszcz"), SNOW("śnieg"), SLEET("deszcz ze śniegiem"), WIND("silny wiatr"),
    FROST("silny mróz"), HEAT("upał"), DAY("bez opadów"), NIGHT("bez opadów");

    companion object {
        fun of(s: Synop?, isDay: Boolean): Wx {
            val t = s?.temp
            val rain = s?.rain ?: 0.0
            return when {
                rain > 0.0 && t != null && t <= -1.0 -> SNOW
                rain > 0.0 && t != null && t < 2.0 -> SLEET
                rain > 0.0 -> RAIN
                (s?.windMs ?: 0.0) >= 11.0 -> WIND
                t != null && t <= -10.0 -> FROST
                t != null && t >= 30.0 -> HEAT
                isDay -> DAY
                else -> NIGHT
            }
        }
    }
}

// ================================================================ współrzędne stacji i najbliższa stacja

data class Coord(val lat: Double, val lon: Double)

object StationCoords {
    /**
     * Lista stacji automatycznych IMGW (api/data/meteo) ma współrzędne. Stacja synoptyczna 12NNN
     * występuje tam z kodem 35xx00NNN (np. Warszawa 12375 = 352200375 WARSZAWA-OKĘCIE).
     */
    fun fromMeteo(json: String, synopIds: Collection<String>): Map<String, Coord> {
        val a = JSONArray(json)
        val bySuffix = HashMap<String, Coord>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val kod = o.optString("kod_stacji")
            if (kod.length != 9 || !kod.startsWith("35")) continue
            val lat = o.optString("lat").replace(',', '.').toDoubleOrNull() ?: continue
            val lon = o.optString("lon").replace(',', '.').toDoubleOrNull() ?: continue
            bySuffix[kod.takeLast(3)] = Coord(lat, lon)
        }
        return synopIds.filter { it.length == 5 && it.startsWith("12") }
            .mapNotNull { id -> bySuffix[id.takeLast(3)]?.let { id to it } }.toMap()
    }

    fun toJson(m: Map<String, Coord>): String {
        val o = JSONObject()
        m.forEach { (id, c) -> o.put(id, JSONArray().put(c.lat).put(c.lon)) }
        return o.toString()
    }

    fun fromJson(json: String?): Map<String, Coord> {
        if (json.isNullOrBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(json)
            o.keys().asSequence().associateWith { k -> o.getJSONArray(k).let { Coord(it.getDouble(0), it.getDouble(1)) } }
        }.getOrDefault(emptyMap())
    }

    /** Najbliższa stacja i odległość w km. */
    fun nearest(m: Map<String, Coord>, lat: Double, lon: Double, allowed: Set<String>? = null): Pair<String, Double>? =
        m.filterKeys { allowed == null || it in allowed }
            .map { (id, c) -> id to Gios.distanceKm(lat, lon, c.lat, c.lon) }
            .minByOrNull { it.second }
}
