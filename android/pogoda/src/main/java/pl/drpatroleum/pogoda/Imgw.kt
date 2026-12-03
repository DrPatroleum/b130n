package pl.drpatroleum.pogoda

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Pomiar ze stacji synoptycznej IMGW. Godzina pomiaru w API jest w UTC. */
data class Synop(
    val id: String,
    val station: String,
    val date: String,
    val hourUtc: Int,
    val temp: Double?,
    val windMs: Double?,
    val windDir: Int?,
    val humidity: Double?,
    val rain: Double?,
    val pressure: Double?,
    /** Minuta pomiaru (stacje automatyczne mierzą co 10 minut; synoptyczne zawsze :00). */
    val minuteUtc: Int = 0,
    /** true = opad to suma z ostatnich 10 minut (stacja automatyczna). */
    val rain10min: Boolean = false,
    /** Skąd ciśnienie, gdy stacja go nie mierzy: "Warszawa, 22 km". */
    val pressureFrom: String? = null,
) {
    /** Czas pomiaru w strefie Europe/Warsaw. */
    fun localTime(): ZonedDateTime? = runCatching {
        LocalDate.parse(date).atTime(hourUtc, minuteUtc).atZone(ZoneOffset.UTC).withZoneSameInstant(WARSAW)
    }.getOrNull()

    /** Stacja automatyczna ma 9-cyfrowy kod, synoptyczna 5-cyfrowy. */
    val isAutomatic: Boolean get() = id.length == 9

    fun toJson(): String = JSONObject().apply {
        put("id", id); put("station", station); put("date", date); put("hour", hourUtc); put("minute", minuteUtc)
        temp?.let { put("temp", it) }; windMs?.let { put("wind", it) }; windDir?.let { put("dir", it) }
        humidity?.let { put("hum", it) }; rain?.let { put("rain", it) }; pressure?.let { put("p", it) }
        put("rain10", rain10min); pressureFrom?.let { put("pFrom", it) }
    }.toString()

    companion object {
        fun fromJson(json: String): Synop? = runCatching {
            val o = JSONObject(json)
            fun d(k: String) = if (o.has(k) && !o.isNull(k)) o.getDouble(k) else null
            Synop(
                o.getString("id"), o.getString("station"), o.getString("date"), o.getInt("hour"),
                d("temp"), d("wind"), if (o.has("dir")) o.getInt("dir") else null, d("hum"), d("rain"), d("p"),
                o.optInt("minute", 0), o.optBoolean("rain10", false), o.optString("pFrom").ifBlank { null },
            )
        }.getOrNull()
    }
}

val WARSAW: ZoneId = ZoneId.of("Europe/Warsaw")
private val PL = Locale("pl", "PL")

object Imgw {
    private const val BASE = "https://danepubliczne.imgw.pl/api/data"

    fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 20_000
        c.setRequestProperty("User-Agent", "PogodaIMGW-Android/1.0")
        // GIOŚ zwraca JSON-LD i potrafi odrzucić zapytanie, które prosi wyłącznie o application/json
        c.setRequestProperty("Accept", "application/json, application/ld+json;q=0.9, */*;q=0.8")
        try {
            if (c.responseCode != 200) {
                throw RuntimeException("${c.url.host} odpowiedział kodem ${c.responseCode}")
            }
            return c.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            c.disconnect()
        }
    }

    fun fetchSynop(stationId: String): Pair<Synop, String> {
        val raw = get("$BASE/synop/id/$stationId")
        return parseSynop(JSONObject(raw)) to raw
    }

    fun fetchStations(): List<Synop> = parseSynopList(get("$BASE/synop")).sortedBy { it.station }

    // ---------------------------------------------------------------- parsowanie

    private fun JSONObject.str(k: String): String = if (!has(k) || isNull(k)) "" else optString(k).trim()
    private fun JSONObject.num(k: String): Double? = str(k).replace(',', '.').toDoubleOrNull()

    fun parseSynop(o: JSONObject) = Synop(
        id = o.str("id_stacji"),
        station = o.str("stacja"),
        date = o.str("data_pomiaru"),
        hourUtc = o.str("godzina_pomiaru").toIntOrNull() ?: 0,
        temp = o.num("temperatura"),
        windMs = o.num("predkosc_wiatru"),
        windDir = o.num("kierunek_wiatru")?.roundToInt(),
        humidity = o.num("wilgotnosc_wzgledna"),
        rain = o.num("suma_opadu"),
        pressure = o.num("cisnienie"),
    )

    fun parseSynopList(json: String): List<Synop> {
        val a = JSONArray(json)
        return (0 until a.length()).map { parseSynop(a.getJSONObject(it)) }
    }

}

// ---------------------------------------------------------------- sortowanie listy stacji

enum class SortKey(val label: String, val ascText: String, val descText: String) {
    TEMP("temperatura", "od najzimniejszej", "od najcieplejszej"),
    RAIN("opad", "od najmniejszego opadu", "od największego opadu"),
    WIND("wiatr", "od najsłabszego wiatru", "od najsilniejszego wiatru"),
    HUMIDITY("wilgotność", "od najsuchszej", "od najwilgotniejszej"),
    PRESSURE("ciśnienie", "od najniższego ciśnienia", "od najwyższego ciśnienia"),
    NAME("nazwa", "alfabetycznie A–Ż", "alfabetycznie Ż–A");

    fun value(s: Synop): Double? = when (this) {
        TEMP -> s.temp
        RAIN -> s.rain
        WIND -> s.windMs
        HUMIDITY -> s.humidity
        PRESSURE -> s.pressure
        NAME -> null
    }

    /** Domyślny kierunek po wybraniu: temperatura od najzimniejszej, reszta od największej wartości. */
    val defaultAsc: Boolean get() = this == TEMP || this == NAME
}

/** Sortuje stacje; stacje bez danej wartości zawsze na końcu. */
fun sortStations(list: List<Synop>, key: SortKey, asc: Boolean): List<Synop> {
    if (key == SortKey.NAME) {
        val c = java.text.Collator.getInstance(Locale("pl", "PL"))
        val sorted = list.sortedWith { a, b -> c.compare(a.station, b.station) }
        return if (asc) sorted else sorted.reversed()
    }
    val (has, none) = list.partition { key.value(it) != null }
    val sorted = has.sortedBy { key.value(it)!! }
    return (if (asc) sorted else sorted.reversed()) + none.sortedBy { it.station }
}

// ---------------------------------------------------------------- formatowanie

object Fmt {
    private val dirs = listOf("płn.", "płn.-wsch.", "wsch.", "płd.-wsch.", "płd.", "płd.-zach.", "zach.", "płn.-zach.")
    private val fromDirs = listOf(
        "z północy", "z północnego wschodu", "ze wschodu", "z południowego wschodu",
        "z południa", "z południowego zachodu", "z zachodu", "z północnego zachodu",
    )
    /** Krótsze kierunki pośrednie, do ciasnego widgetu. */
    private val fromDirsShort = listOf(
        "z północy", "z płn.-wsch.", "ze wschodu", "z płd.-wsch.",
        "z południa", "z płd.-zach.", "z zachodu", "z płn.-zach.",
    )
    private val hm = DateTimeFormatter.ofPattern("HH:mm")

    fun temp(t: Double?): String = t?.let { String.format(PL, "%.1f°C", it).replace("-", "−") } ?: "–"

    private fun dirIndex(deg: Int) = (((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8

    fun windDir(deg: Int?, speed: Double?): String {
        if (speed != null && speed == 0.0) return "cisza"
        if (deg == null) return ""
        return dirs[dirIndex(deg)]
    }

    /** Liczbowo, do apki: "wiatr 14 km/h wsch." */
    fun wind(ms: Double?, deg: Int?): String {
        if (ms == null) return "wiatr –"
        if (ms == 0.0) return "wiatr: cisza"
        return "wiatr ${(ms * 3.6).roundToInt()} km/h ${windDir(deg, ms)}"
    }

    /** Siła wiatru słownie (progi zbliżone do skali Beauforta), według średniej prędkości w km/h. */
    fun windStrength(kmh: Double): String = when {
        kmh < 1 -> "bezwietrznie"
        kmh < 6 -> "bardzo słaby wiatr"
        kmh < 12 -> "słaby wiatr"
        kmh < 20 -> "łagodny wiatr"
        kmh < 29 -> "umiarkowany wiatr"
        kmh < 39 -> "dość silny wiatr"
        kmh < 50 -> "silny wiatr"
        kmh < 62 -> "bardzo silny wiatr"
        kmh < 89 -> "wichura"
        else -> "gwałtowna wichura"
    }

    /** Słownie, do widgetu: "łagodny wiatr ze wschodu". */
    fun windWords(ms: Double?, deg: Int?, short: Boolean = false): String {
        if (ms == null) return "brak danych o wietrze"
        val kmh = ms * 3.6
        val strength = windStrength(kmh)
        if (kmh < 1 || deg == null) return strength
        return "$strength ${(if (short) fromDirsShort else fromDirs)[dirIndex(deg)]}"
    }

    /** Ciśnienie (zredukowane do poziomu morza) słownie. Średnio to ok. 1013 hPa. */
    fun pressureLevel(p: Double): String = when {
        p < 990 -> "bardzo niskie"
        p < 1005 -> "niskie"
        p <= 1020 -> "w normie"
        p < 1035 -> "wysokie"
        else -> "bardzo wysokie"
    }

    fun pressureWords(p: Double?) = p?.let { "ciśnienie ${pressureLevel(it)}" } ?: "brak danych o ciśnieniu"

    fun humidity(h: Double?) = h?.let { "wilg. ${it.roundToInt()}%" } ?: "wilg. –"
    fun humidityWords(h: Double?) = h?.let { "wilgotność ${it.roundToInt()}%" } ?: "brak danych o wilgotności"
    fun pressure(p: Double?) = p?.let { "${it.roundToInt()} hPa" } ?: "– hPa"
    fun rain(r: Double?) = r?.let { "opad " + String.format(PL, "%.1f", it) + " mm" } ?: "opad –"
    fun rainWords(r: Double?, per10min: Boolean = false) = when {
        r == null -> "brak danych o opadzie"
        r <= 0.0 -> "bez opadów"
        per10min -> "pada: " + String.format(PL, "%.1f", r) + " mm w 10 min"
        else -> "opad " + String.format(PL, "%.1f", r) + " mm"
    }

    fun measured(s: Synop): String = s.localTime()?.let { "pomiar " + it.format(hm) } ?: ""
}


/**
 * Kiedy następnym razem pobrać dane. Pomiary są co pełną godzinę i trafiają do API z opóźnieniem,
 * więc sprawdzamy o xx:20. Jeśli po xx:20 wciąż mamy pomiar sprzed pełnej godziny, ponawiamy za 20 minut.
 */
fun nextRefresh(now: ZonedDateTime, measured: ZonedDateTime?): ZonedDateTime {
    val thisHour = now.withMinute(0).withSecond(0).withNano(0)
    val slot = thisHour.plusMinutes(20)
    val fresh = measured != null && !measured.isBefore(thisHour)
    return when {
        fresh -> slot.plusHours(1)
        now.isBefore(slot) -> slot
        else -> now.plusMinutes(20)
    }
}
