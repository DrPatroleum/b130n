package pl.drpatroleum.pogoda

import android.content.Context
import android.content.SharedPreferences

/** Ustawienia i ostatnie pobrane dane (żeby widget miał co pokazać bez internetu). */
class Prefs(ctx: Context) {
    private val p: SharedPreferences = ctx.applicationContext.getSharedPreferences("pogoda", Context.MODE_PRIVATE)

    var stationId: String
        get() = p.getString("station_id", DEFAULT_STATION_ID)!!
        set(v) = p.edit().putString("station_id", v).apply()

    var stationName: String
        get() = p.getString("station_name", DEFAULT_STATION_NAME)!!
        set(v) = p.edit().putString("station_name", v).apply()

    var synopJson: String?
        get() = p.getString("synop_json", null)
        set(v) = p.edit().putString("synop_json", v).apply()

    var synopAllJson: String?
        get() = p.getString("synop_all_json", null)
        set(v) = p.edit().putString("synop_all_json", v).apply()

    /** Historia pomiarów osobno dla każdej stacji. */
    fun history(stationId: String): String? = p.getString("hist_$stationId", null)
    fun setHistory(stationId: String, json: String) = p.edit().putString("hist_$stationId", json).apply()

    var airStationsJson: String?
        get() = p.getString("air_stations_json", null)
        set(v) = p.edit().putString("air_stations_json", v).apply()

    var airStationsAt: Long
        get() = p.getLong("air_stations_at", 0)
        set(v) = p.edit().putLong("air_stations_at", v).apply()

    /** Ostatni indeks: "nazwa|km|wartość|kategoria|czas". */
    var airLine: String?
        get() = p.getString("air_line", null)
        set(v) = p.edit().putString("air_line", v).apply()

    /** Czy wybierać najbliższą stację według lokalizacji telefonu. */
    var autoLocation: Boolean
        get() = p.getBoolean("auto_location", false)
        set(v) = p.edit().putBoolean("auto_location", v).apply()

    /** Ostatnia znana lokalizacja (0 = brak). */
    var lat: Double
        get() = java.lang.Double.longBitsToDouble(p.getLong("lat", 0))
        set(v) = p.edit().putLong("lat", java.lang.Double.doubleToRawLongBits(v)).apply()

    var lon: Double
        get() = java.lang.Double.longBitsToDouble(p.getLong("lon", 0))
        set(v) = p.edit().putLong("lon", java.lang.Double.doubleToRawLongBits(v)).apply()

    var locAt: Long
        get() = p.getLong("loc_at", 0)
        set(v) = p.edit().putLong("loc_at", v).apply()

    val hasLocation: Boolean get() = locAt > 0

    var coordsJson: String?
        get() = p.getString("coords_json", null)
        set(v) = p.edit().putString("coords_json", v).apply()

    var coordsAt: Long
        get() = p.getLong("coords_at", 0)
        set(v) = p.edit().putLong("coords_at", v).apply()

    var airError: String?
        get() = p.getString("air_error", null)
        set(v) = p.edit().putString("air_error", v).apply()

    /** Ostatnia temperatura gruntu: JSON {"id","t","time"} albo null, gdy stacja jej nie podaje. */
    var groundJson: String?
        get() = p.getString("ground_json", null)
        set(v) = p.edit().putString("ground_json", v).apply()

    var widgetError: String?
        get() = p.getString("widget_error", null)
        set(v) = p.edit().putString("widget_error", v).apply()

    var lastOk: Long
        get() = p.getLong("last_ok", 0)
        set(v) = p.edit().putLong("last_ok", v).apply()

    companion object {
        const val DEFAULT_STATION_ID = "12375"   // Warszawa (Okęcie), najbliższa Tarczynowi stacja synoptyczna
        const val DEFAULT_STATION_NAME = "Warszawa"
    }
}
