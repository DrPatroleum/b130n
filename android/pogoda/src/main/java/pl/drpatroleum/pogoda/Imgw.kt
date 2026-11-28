package pl.drpatroleum.pogoda

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.time.LocalDateTime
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
) {
    /** Czas pomiaru w strefie Europe/Warsaw. */
    fun localTime(): ZonedDateTime? = runCatching {
        LocalDate.parse(date).atTime(hourUtc, 0).atZone(ZoneOffset.UTC).withZoneSameInstant(WARSAW)
    }.getOrNull()
}

/** Ostrzeżenie meteorologiczne IMGW. Daty w API są w czasie lokalnym. */
data class Warning(
    val event: String,
    val level: Int,
    val probability: Int?,
    val from: String,
    val to: String,
    val published: String,
    val text: String,
    val comment: String,
)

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

    /** Zwraca surowy JSON wszystkich ostrzeżeń (do zapisania w pamięci podręcznej). */
    fun fetchWarningsRaw(): String = get("$BASE/warningsmeteo")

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

    /** Ostrzeżenia obejmujące dany powiat (kod TERYT, 4 cyfry, np. 1418 = piaseczyński). */
    fun parseWarnings(json: String, teryt: String): List<Warning> {
        val t = json.trim()
        if (!t.startsWith("[")) return emptyList()  // brak ostrzeżeń bywa zwracany jako pusty obiekt
        val a = JSONArray(t)
        val out = mutableListOf<Warning>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            val areas = o.optJSONArray("teryt") ?: continue
            if ((0 until areas.length()).none { areas.optString(it) == teryt }) continue
            out += Warning(
                event = o.str("nazwa_zdarzenia"),
                level = o.str("stopien").toIntOrNull() ?: 0,
                probability = o.str("prawdopodobienstwo").toIntOrNull(),
                from = o.str("obowiazuje_od"),
                to = o.str("obowiazuje_do"),
                published = o.str("opublikowano"),
                text = o.str("tresc"),
                comment = o.str("komentarz"),
            )
        }
        return out.sortedWith(compareByDescending<Warning> { it.level }.thenBy { it.from })
    }

    /** Ostrzeżenia, które jeszcze nie wygasły. */
    fun active(warnings: List<Warning>, now: LocalDateTime = LocalDateTime.now(WARSAW)) =
        warnings.filter { w -> parseLocal(w.to)?.isAfter(now) ?: true }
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
    private val hm = DateTimeFormatter.ofPattern("HH:mm")
    private val dayHm = DateTimeFormatter.ofPattern("d.MM HH:mm")

    fun temp(t: Double?): String = t?.let { String.format(PL, "%.1f°", it).replace("-", "−") } ?: "–"

    fun windDir(deg: Int?, speed: Double?): String {
        if (speed != null && speed == 0.0) return "cisza"
        if (deg == null) return ""
        val idx = (((deg % 360 + 360) % 360 + 22.5) / 45).toInt() % 8
        return dirs[idx]
    }

    fun wind(ms: Double?, deg: Int?): String {
        if (ms == null) return "wiatr –"
        if (ms == 0.0) return "wiatr: cisza"
        return "wiatr ${(ms * 3.6).roundToInt()} km/h ${windDir(deg, ms)}"
    }

    fun humidity(h: Double?) = h?.let { "wilg. ${it.roundToInt()}%" } ?: "wilg. –"
    fun pressure(p: Double?) = p?.let { "${it.roundToInt()} hPa" } ?: "– hPa"
    fun rain(r: Double?) = r?.let { "opad " + String.format(PL, "%.1f", it) + " mm" } ?: "opad –"

    fun measured(s: Synop): String = s.localTime()?.let { "pomiar " + it.format(hm) } ?: ""

    fun until(w: Warning): String = parseLocal(w.to)?.let { "do " + it.format(dayHm) } ?: ""

    fun warningShort(w: Warning): String =
        "⚠ ${w.event} (st. ${w.level}) ${until(w)}".trim()

    fun warningPeriod(w: Warning): String {
        val f = parseLocal(w.from)?.format(dayHm) ?: w.from
        val t = parseLocal(w.to)?.format(dayHm) ?: w.to
        return "$f – $t"
    }
}

fun parseLocal(s: String): LocalDateTime? = runCatching {
    LocalDateTime.parse(s.trim().replace(' ', 'T'))
}.getOrNull()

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
