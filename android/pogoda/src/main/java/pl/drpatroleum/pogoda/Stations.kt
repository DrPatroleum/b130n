package pl.drpatroleum.pogoda

import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/** Rekord stacji automatycznej IMGW: pomiar, współrzędne i (jeśli jest) temperatura gruntu. */
data class MeteoRec(val synop: Synop, val coord: Coord?, val ground: Ground?)

/** Współrzędne stacji z listy automatycznych; hasTemp = czy ostatnio podawała temperaturę powietrza. */
data class StationPoint(val id: String, val name: String, val coord: Coord, val hasTemp: Boolean)

/**
 * Stacje automatyczne IMGW (api/data/meteo): kilkaset stacji z pomiarami co 10 minut.
 * Temperatura, wiatr, wilgotność, opad z 10 minut i u części stacji temperatura gruntu; bez ciśnienia.
 * Czasy pomiarów w API są w UTC.
 */
object Meteo {
    const val LIST_URL = "https://danepubliczne.imgw.pl/api/data/meteo"
    fun oneUrl(id: String) = "https://danepubliczne.imgw.pl/api/data/meteo/id/$id"

    /** Pomiar starszy niż tyle minut uznajemy za nieaktualny. */
    const val FRESH_MIN = 120L

    private val PL = Locale("pl", "PL")

    /** "DĄBRÓWKA STARA" → "Dąbrówka Stara", "WARSZAWA-OKĘCIE" → "Warszawa-Okęcie". */
    fun prettyName(raw: String): String =
        raw.trim().lowercase(PL).split(" ").joinToString(" ") { word ->
            word.split("-").joinToString("-") { part -> part.replaceFirstChar { it.titlecase(PL) } }
        }

    private fun JSONObject.str(k: String) = if (!has(k) || isNull(k)) "" else optString(k).trim()
    private fun JSONObject.num(k: String) = str(k).replace(',', '.').toDoubleOrNull()

    private fun utc(s: String): LocalDateTime? = runCatching { LocalDateTime.parse(s.replace(' ', 'T')) }.getOrNull()

    fun parseRecord(o: JSONObject): MeteoRec? {
        val id = o.str("kod_stacji")
        if (id.isEmpty()) return null
        val lat = o.num("lat")
        val lon = o.num("lon")
        val coord = if (lat != null && lon != null) Coord(lat, lon) else null
        // czas pomiaru: temperatury, a gdy jej brak, opadu (stacje tylko opadowe)
        val t = utc(o.str("temperatura_powietrza_data")) ?: utc(o.str("opad_10min_data"))
        val synop = Synop(
            id = id,
            station = prettyName(o.str("nazwa_stacji")),
            date = t?.toLocalDate()?.toString() ?: "",
            hourUtc = t?.hour ?: 0,
            temp = o.num("temperatura_powietrza"),
            windMs = o.num("wiatr_srednia_predkosc"),
            windDir = o.num("wiatr_kierunek")?.let { Math.round(it).toInt() },
            humidity = o.num("wilgotnosc_wzgledna"),
            rain = o.num("opad_10min"),
            pressure = null,
            minuteUtc = t?.minute ?: 0,
            rain10min = true,
        )
        val ground = o.num("temperatura_gruntu")?.let { g ->
            utc(o.str("temperatura_gruntu_data"))?.let { Ground(g, it.atZone(ZoneOffset.UTC).withZoneSameInstant(WARSAW)) }
        }
        return MeteoRec(synop, coord, ground)
    }

    fun parseList(json: String): List<MeteoRec> {
        val t = json.trim()
        val a = if (t.startsWith("[")) JSONArray(t) else JSONArray().put(JSONObject(t))
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let { parseRecord(it) } }
    }

    /** Odpowiedź dla jednej stacji to tablica z jednym rekordem. */
    fun parseOne(json: String): MeteoRec? = parseList(json).firstOrNull()

    fun isFresh(s: Synop, now: ZonedDateTime): Boolean {
        val t = s.localTime() ?: return false
        return s.temp != null && Duration.between(t, now).toMinutes() in -15..FRESH_MIN
    }

    // ---------------------------------------------------------------- współrzędne do wyboru najbliższej stacji

    fun points(list: List<MeteoRec>, now: ZonedDateTime): List<StationPoint> =
        list.mapNotNull { r -> r.coord?.let { StationPoint(r.synop.id, r.synop.station, it, isFresh(r.synop, now)) } }

    fun pointsToJson(pts: List<StationPoint>): String {
        val a = JSONArray()
        pts.forEach { a.put(JSONArray().put(it.id).put(it.name).put(it.coord.lat).put(it.coord.lon).put(if (it.hasTemp) 1 else 0)) }
        return a.toString()
    }

    fun pointsFromJson(json: String?): List<StationPoint> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val a = JSONArray(json)
            (0 until a.length()).map { i ->
                val e = a.getJSONArray(i)
                StationPoint(e.getString(0), e.getString(1), Coord(e.getDouble(2), e.getDouble(3)), e.getInt(4) == 1)
            }
        }.getOrDefault(emptyList())
    }

    /** Najbliższa stacja, która ostatnio podawała temperaturę; zwraca stację i odległość w km. */
    fun nearest(pts: List<StationPoint>, lat: Double, lon: Double): Pair<StationPoint, Double>? =
        pts.filter { it.hasTemp }
            .map { it to Gios.distanceKm(lat, lon, it.coord.lat, it.coord.lon) }
            .minByOrNull { it.second }

    // ---------------------------------------------------------------- ciśnienie z najbliższej stacji synoptycznej

    /**
     * Stacje automatyczne nie mierzą ciśnienia. Bierzemy je z najbliższej stacji synoptycznej:
     * ciśnienie zredukowane do poziomu morza zmienia się w terenie łagodnie.
     */
    fun withPressure(s: Synop, at: Coord?, synops: List<Synop>, synopCoords: Map<String, Coord>): Synop {
        if (s.pressure != null || at == null) return s
        val best = synops.filter { it.pressure != null && synopCoords[it.id] != null }
            .map { it to Gios.distanceKm(at.lat, at.lon, synopCoords[it.id]!!.lat, synopCoords[it.id]!!.lon) }
            .minByOrNull { it.second } ?: return s
        val (st, km) = best
        val from = if (km < 1.0) null else "${st.station}, ${Math.round(km)} km"
        return s.copy(pressure = st.pressure, pressureFrom = from)
    }

    /**
     * Lista do rankingu: stacje automatyczne z aktualną temperaturą. Stacje będące jednocześnie
     * synoptycznymi (kod 35xx00NNN) dostają ciśnienie ze swojego pomiaru synoptycznego.
     */
    fun rankingList(list: List<MeteoRec>, synops: List<Synop>, now: ZonedDateTime): List<Synop> {
        val bySuffix = synops.associateBy { it.id.takeLast(3) }
        return list.map { it.synop }.filter { isFresh(it, now) }.map { s ->
            if (s.id.startsWith("35")) bySuffix[s.id.takeLast(3)]?.pressure?.let { s.copy(pressure = it) } ?: s else s
        }
    }
}
