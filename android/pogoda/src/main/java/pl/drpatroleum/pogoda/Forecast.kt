package pl.drpatroleum.pogoda

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/** Prognoza na jeden dzień. */
data class DayFc(
    val date: LocalDate,
    val code: Int,
    val tMin: Double?,
    val tMax: Double?,
    val precip: Double?,
    val precipProb: Int?,
    val windMax: Double?,
    val windDir: Int?,
)

/** Prognoza na jedną godzinę. */
data class HourFc(
    val time: LocalDateTime,
    val code: Int,
    val temp: Double?,
    val precip: Double?,
    val precipProb: Int?,
    val wind: Double?,
)

data class Fc(val days: List<DayFc>, val hours: List<HourFc>)

/**
 * Prognoza z Open-Meteo (open-meteo.com): bez klucza i konta, za darmo do użytku niekomercyjnego,
 * dane na licencji CC BY 4.0 (trzeba podać źródło). Dla Europy Środkowej domyślnie modele ICON (DWD).
 */
object OpenMeteo {
    fun url(lat: Double, lon: Double): String = String.format(
        Locale.US,
        "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f" +
            "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_sum," +
            "precipitation_probability_max,wind_speed_10m_max,wind_direction_10m_dominant" +
            "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code,wind_speed_10m" +
            "&timezone=Europe%%2FWarsaw&forecast_days=8",
        lat, lon,
    )

    private fun JSONArray.d(i: Int): Double? = if (i >= length() || isNull(i)) null else optDouble(i).takeIf { !it.isNaN() }
    private fun JSONArray.n(i: Int): Int? = d(i)?.let { Math.round(it).toInt() }

    fun parse(json: String): Fc {
        val o = JSONObject(json)
        val days = o.optJSONObject("daily")?.let { d ->
            val time = d.getJSONArray("time")
            (0 until time.length()).map { i ->
                DayFc(
                    date = LocalDate.parse(time.getString(i)),
                    code = d.optJSONArray("weather_code")?.n(i) ?: -1,
                    tMin = d.optJSONArray("temperature_2m_min")?.d(i),
                    tMax = d.optJSONArray("temperature_2m_max")?.d(i),
                    precip = d.optJSONArray("precipitation_sum")?.d(i),
                    precipProb = d.optJSONArray("precipitation_probability_max")?.n(i),
                    windMax = d.optJSONArray("wind_speed_10m_max")?.d(i),
                    windDir = d.optJSONArray("wind_direction_10m_dominant")?.n(i),
                )
            }
        } ?: emptyList()
        val hours = o.optJSONObject("hourly")?.let { h ->
            val time = h.getJSONArray("time")
            (0 until time.length()).map { i ->
                HourFc(
                    time = LocalDateTime.parse(time.getString(i)),
                    code = h.optJSONArray("weather_code")?.n(i) ?: -1,
                    temp = h.optJSONArray("temperature_2m")?.d(i),
                    precip = h.optJSONArray("precipitation")?.d(i),
                    precipProb = h.optJSONArray("precipitation_probability")?.n(i),
                    wind = h.optJSONArray("wind_speed_10m")?.d(i),
                )
            }
        } ?: emptyList()
        return Fc(days, hours)
    }

    /** Opis kodu pogody WMO po polsku. */
    fun describe(code: Int): String = when (code) {
        0 -> "bezchmurnie"
        1 -> "przeważnie pogodnie"
        2 -> "częściowe zachmurzenie"
        3 -> "pochmurno"
        45 -> "mgła"
        48 -> "mgła z szadzią"
        51 -> "lekka mżawka"
        53 -> "mżawka"
        55 -> "gęsta mżawka"
        56 -> "marznąca mżawka"
        57 -> "gęsta marznąca mżawka"
        61 -> "słaby deszcz"
        63 -> "deszcz"
        65 -> "ulewny deszcz"
        66 -> "słaby marznący deszcz"
        67 -> "marznący deszcz"
        71 -> "słaby śnieg"
        73 -> "śnieg"
        75 -> "intensywny śnieg"
        77 -> "śnieg ziarnisty"
        80 -> "przelotny deszcz"
        81 -> "przelotne opady deszczu"
        82 -> "gwałtowne ulewy"
        85 -> "przelotny śnieg"
        86 -> "intensywne przelotne opady śniegu"
        95 -> "burza"
        96 -> "burza z gradem"
        97 -> "silna burza"
        99 -> "burza z silnym gradem"
        else -> "brak opisu"
    }

    /** Grupa ikony dla kodu pogody. */
    enum class Icon { SUN, PARTLY, CLOUD, FOG, RAIN, SLEET, SNOW, STORM }

    fun icon(code: Int): Icon = when (code) {
        0, 1 -> Icon.SUN
        2 -> Icon.PARTLY
        3 -> Icon.CLOUD
        45, 48 -> Icon.FOG
        56, 57, 66, 67 -> Icon.SLEET
        51, 53, 55, 61, 63, 65, 80, 81, 82 -> Icon.RAIN
        71, 73, 75, 77, 85, 86 -> Icon.SNOW
        95, 96, 97, 99 -> Icon.STORM
        else -> Icon.CLOUD
    }

    /** Dni od jutra: 1 = jutro, 3 = trzy dni, 7 = tydzień. */
    fun nextDays(fc: Fc, today: LocalDate, count: Int): List<DayFc> =
        fc.days.filter { it.date.isAfter(today) }.take(count)

    /** Godziny jutrzejszego dnia co 3 godziny (03:00 … 21:00 i północ). */
    fun tomorrowHours(fc: Fc, today: LocalDate): List<HourFc> {
        val t = today.plusDays(1)
        return fc.hours.filter { it.time.toLocalDate() == t && it.time.hour % 3 == 0 }
    }
}
