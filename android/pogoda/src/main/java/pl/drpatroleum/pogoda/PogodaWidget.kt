package pl.drpatroleum.pogoda

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.Duration
import java.time.ZonedDateTime
import kotlin.concurrent.thread

/** Wszystko, co pokazują widgety i apka. */
data class Snapshot(
    val synop: Synop?,
    val error: String?,
    val lastOk: Long,
    val all: List<Synop> = emptyList(),
    val air: Air? = null,
    val history: List<HistPoint> = emptyList(),
    /** Odległość od telefonu do stacji, gdy stacja jest wybierana automatycznie. */
    val distanceKm: Double? = null,
    val airError: String? = null,
    val coord: Coord? = null,
    /** Temperatura przy gruncie, tylko gdy stacja ją mierzy (pobierana przy otwarciu apki). */
    val ground: Ground? = null,
)

object Repo {
    private const val WEEK_MS = 7L * 24 * 3600 * 1000

    /** Pełna lista stacji automatycznych z ostatniego otwarcia apki (do rankingu). */
    private fun meteoFile(ctx: Context) = java.io.File(ctx.filesDir, "meteo.json")

    /**
     * Pobiera świeże dane i zapisuje je. Przy błędzie zwraca ostatnie zapisane.
     * foreground = apka otwarta: wtedy pobieramy też pełną listę stacji automatycznych (~0,5 MB).
     * W tle (widget) tylko lista synoptycznych (~20 KB) i jedna stacja automatyczna (~1 KB).
     */
    fun refresh(ctx: Context, foreground: Boolean = false): Snapshot {
        val p = Prefs(ctx)
        return try {
            val synRaw = Imgw.get("https://danepubliczne.imgw.pl/api/data/synop")
            val synops = Imgw.parseSynopList(synRaw)
            p.synopAllJson = synRaw
            val now = ZonedDateTime.now(WARSAW)

            // lokalizacja telefonu (w tle tylko ze zgodą "zawsze")
            if (p.autoLocation && (foreground || Locator.hasBackground(ctx))) Locator.update(ctx, allowFresh = true)
            val moved = p.autoLocation && p.hasLocation &&
                (p.pickLat == 0.0 || Gios.distanceKm(p.lat, p.lon, p.pickLat, p.pickLon) > 2.0)

            // pełna lista stacji automatycznych: przy otwartej apce, po przemieszczeniu albo raz w tygodniu
            var meteoList: List<MeteoRec>? = null
            var meteoRaw: String? = null
            if (foreground || moved || p.meteoPointsJson == null || System.currentTimeMillis() - p.meteoPointsAt > WEEK_MS) {
                runCatching {
                    val raw = Imgw.get(Meteo.LIST_URL)
                    val list = Meteo.parseList(raw)
                    if (list.isNotEmpty()) {
                        meteoRaw = raw
                        meteoList = list
                        p.meteoPointsJson = Meteo.pointsToJson(Meteo.points(list, now))
                        p.meteoPointsAt = System.currentTimeMillis()
                        val coords = StationCoords.fromMeteo(raw, synops.map { it.id })
                        if (coords.isNotEmpty()) { p.coordsJson = StationCoords.toJson(coords); p.coordsAt = System.currentTimeMillis() }
                        if (foreground) meteoFile(ctx).writeText(raw)
                    }
                }
            }

            // najbliższa stacja z aktualną temperaturą (automatyczna albo synoptyczna, bo te też są na liście)
            if (p.autoLocation && p.hasLocation) {
                val pts = meteoList?.let { Meteo.points(it, now) } ?: Meteo.pointsFromJson(p.meteoPointsJson)
                Meteo.nearest(pts, p.lat, p.lon)?.let { (st, _) ->
                    p.stationId = st.id
                    p.stationName = st.name
                    p.pickLat = p.lat
                    p.pickLon = p.lon
                }
            }

            val synopCoords = StationCoords.fromJson(p.coordsJson)
            val points = Meteo.pointsFromJson(p.meteoPointsJson).associateBy { it.id }
            var ground: Ground? = null
            var mine: Synop
            if (p.stationId.length == 9) {
                // stacja automatyczna: z pełnej listy, jeśli ją mamy, inaczej pojedynczo (~1 KB)
                val rec = meteoList?.firstOrNull { it.synop.id == p.stationId }
                    ?: runCatching { Meteo.parseOne(Imgw.get(Meteo.oneUrl(p.stationId))) }.getOrNull()
                val at = points[p.stationId]?.coord ?: rec?.coord
                if (rec != null && Meteo.isFresh(rec.synop, now)) {
                    mine = Meteo.withPressure(rec.synop, at, synops, synopCoords)
                    ground = rec.ground
                } else {
                    // stacja przestała podawać temperaturę: najbliższa synoptyczna
                    val near = at?.let { c ->
                        synops.filter { it.temp != null && synopCoords[it.id] != null }
                            .minByOrNull { Gios.distanceKm(c.lat, c.lon, synopCoords[it.id]!!.lat, synopCoords[it.id]!!.lon) }
                    } ?: synops.first { it.id == Prefs.DEFAULT_STATION_ID }
                    mine = near
                    p.stationId = near.id
                    p.stationName = near.station
                }
            } else {
                mine = synops.firstOrNull { it.id == p.stationId } ?: Imgw.fetchSynop(p.stationId).first
                // temperatura gruntu stacji synoptycznej z rekordu automatycznego (kod 35xx00NNN)
                ground = meteoRaw?.let { GroundTemp.of(it, mine.id, now) }
            }
            p.synopJson = mine.toJson()
            // dla stacji synoptycznej grunt znamy tylko z pełnej listy (przy otwartej apce): w tle nie kasujemy
            if (ground != null || mine.isAutomatic || meteoRaw != null) {
                p.groundJson = ground?.takeIf { Duration.between(it.time, now).toHours() < 3 }?.let {
                    JSONObject().apply { put("id", mine.id); put("t", it.temp); put("time", it.time.toString()) }.toString()
                }
            }

            val hist = History.merge(History.fromJson(p.history(mine.id)), History.point(mine), nowSec())
            p.setHistory(mine.id, History.toJson(hist))

            try {
                refreshAir(p)
                p.airError = null
            } catch (e: Exception) {
                p.airError = "GIOŚ: " + (e.message ?: e.javaClass.simpleName)
            }
            p.lastOk = System.currentTimeMillis()
            cached(ctx, full = foreground)
        } catch (e: Exception) {
            cached(ctx, full = foreground).copy(error = "brak połączenia z IMGW")
        }
    }

    /** Indeks z najbliższej stacji GIOŚ, która go ma (w promieniu 30 km od telefonu albo od Tarczyna). */
    private fun refreshAir(p: Prefs) {
        if (p.airStationsJson == null || System.currentTimeMillis() - p.airStationsAt > WEEK_MS) {
            p.airStationsJson = Imgw.get("https://api.gios.gov.pl/pjp-api/v1/rest/station/findAll?page=0&size=500")
            p.airStationsAt = System.currentTimeMillis()
        }
        val (lat, lon) = if (p.autoLocation && p.hasLocation) p.lat to p.lon else Gios.HOME_LAT to Gios.HOME_LON
        val stations = Gios.parseStations(p.airStationsJson!!)
        if (stations.isEmpty()) {
            p.airStationsJson = null
            throw RuntimeException("pusta lista stacji")
        }
        val near = Gios.nearby(stations, lat, lon).take(3)
        if (near.isEmpty()) {
            p.airLine = null
            return
        }
        var best: Air? = null
        var lastError: Exception? = null
        for ((st, km) in near) {
            val air = try {
                Gios.parseIndex(Gios.fetchIndexRaw(st.id), st, km)
            } catch (e: Exception) {
                lastError = e
                null
            } ?: continue
            if (best == null) best = air
            if (air.value != null) { best = air; break }
        }
        if (best == null && lastError != null) throw lastError
        p.airLine = best?.let {
            JSONObject().apply {
                put("name", it.stationName); put("km", it.distanceKm); put("value", it.value ?: -1)
                put("category", it.category); put("time", it.time)
            }.toString()
        }
    }

    /** full = z rankingiem wszystkich stacji (tylko w apce; widget tego nie potrzebuje). */
    fun cached(ctx: Context, full: Boolean = false): Snapshot {
        val p = Prefs(ctx)
        val synop = p.synopJson?.let { Synop.fromJson(it) ?: runCatching { Imgw.parseSynop(JSONObject(it)) }.getOrNull() }
        val synops = p.synopAllJson?.let { runCatching { Imgw.parseSynopList(it) }.getOrNull() } ?: emptyList()
        // ranking: wszystkie stacje automatyczne z aktualnym pomiarem (lista z ostatniego otwarcia apki, do 3 h)
        val file = meteoFile(ctx)
        val all = if (full && file.exists() && System.currentTimeMillis() - file.lastModified() < 3 * 3600 * 1000) {
            runCatching { Meteo.rankingList(Meteo.parseList(file.readText()), synops, ZonedDateTime.now(WARSAW)) }
                .getOrNull()?.takeIf { it.isNotEmpty() } ?: synops
        } else synops
        val air = p.airLine?.let {
            runCatching {
                val o = JSONObject(it)
                Air(o.getString("name"), o.getDouble("km"), o.getInt("value").takeIf { v -> v >= 0 },
                    o.optString("category"), o.optString("time"))
            }.getOrNull()
        }
        val hist = History.merge(History.fromJson(p.history(p.stationId)), null, nowSec())
        val coord = Meteo.pointsFromJson(p.meteoPointsJson).firstOrNull { it.id == p.stationId }?.coord
            ?: StationCoords.fromJson(p.coordsJson)[p.stationId]
        val dist = if (p.autoLocation && p.hasLocation && coord != null) {
            Gios.distanceKm(p.lat, p.lon, coord.lat, coord.lon)
        } else null
        val ground = p.groundJson?.let {
            runCatching {
                val o = JSONObject(it)
                val g = Ground(o.getDouble("t"), ZonedDateTime.parse(o.getString("time")))
                // tylko dla obecnej stacji i świeży (do 3 h)
                g.takeIf { o.getString("id") == p.stationId &&
                    java.time.Duration.between(g.time, ZonedDateTime.now(WARSAW)).toHours() < 3 }
            }.getOrNull()
        }
        return Snapshot(synop, null, p.lastOk, all, air, hist, dist, p.airError, coord, ground)
    }

    fun nowSec() = System.currentTimeMillis() / 1000

    /**
     * Prognoza Open-Meteo dla danego miejsca. Pobiera nową, gdy zapisana ma ponad godzinę
     * albo dotyczy miejsca oddalonego o ponad 5 km. Zwraca też zapisaną, gdy nie ma sieci.
     */
    fun forecast(ctx: Context, at: Coord, allowFetch: Boolean = true): Pair<Fc, Long>? {
        val p = Prefs(ctx)
        val saved = p.forecastJson?.let { runCatching { JSONObject(it) }.getOrNull() }
        val fresh = saved != null && System.currentTimeMillis() - p.forecastAt < 3600_000 &&
            Gios.distanceKm(at.lat, at.lon, saved.getDouble("lat"), saved.getDouble("lon")) < 5.0
        if (!fresh && allowFetch) runCatching {
            val raw = Imgw.get(OpenMeteo.url(at.lat, at.lon))
            OpenMeteo.parse(raw)  // tylko jeśli da się odczytać
            p.forecastJson = JSONObject().apply { put("lat", at.lat); put("lon", at.lon); put("raw", raw) }.toString()
            p.forecastAt = System.currentTimeMillis()
        }
        val fc = p.forecastJson?.let { runCatching { OpenMeteo.parse(JSONObject(it).getString("raw")) }.getOrNull() }
        return fc?.let { it to p.forecastAt }
    }
}

// ================================================================ widget 4×2

class PogodaWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.refreshAsync(context, goAsync())
    }

    override fun onEnabled(context: Context) {
        Widgets.renderAll(context, Repo.cached(context), loading = true)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) {
        Widgets.renderAll(context, Repo.cached(context))
    }

    override fun onDisabled(context: Context) {
        context.getSystemService(AlarmManager::class.java)?.cancel(Widgets.refreshIntent(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Widgets.ACTION_REFRESH) {
            Widgets.renderAll(context, Repo.cached(context), loading = true)
            Widgets.refreshAsync(context, goAsync())
        }
    }
}

/** Po aktualizacji apki: od razu przerysuj widget nowym układem (część launcherów sama tego nie robi). */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Widgets.renderAll(context, Repo.cached(context))
        Widgets.refreshAsync(context, goAsync())
    }
}

object Widgets {
    const val ACTION_REFRESH = "pl.drpatroleum.pogoda.REFRESH"

    private fun ids(ctx: Context): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, PogodaWidget::class.java))

    fun anyInstalled(ctx: Context) = ids(ctx).isNotEmpty()

    fun refreshAsync(context: Context, pending: BroadcastReceiver.PendingResult? = null) {
        val app = context.applicationContext
        thread {
            try {
                val snap = Repo.refresh(app)
                renderAll(app, snap)
                scheduleNext(app, snap)
            } finally {
                pending?.finish()
            }
        }
    }

    fun refreshIntent(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, 1,
        Intent(context, PogodaWidget::class.java).setAction(ACTION_REFRESH),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun openIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Następne odświeżenie o xx:20 (albo za 20 minut, jeśli nowego pomiaru jeszcze nie ma) lub przy wschodzie/zachodzie. */
    fun scheduleNext(context: Context, s: Snapshot) {
        if (!anyInstalled(context)) return
        val measured = if (s.error == null) s.synop?.localTime() else null
        val now = ZonedDateTime.now(WARSAW)
        var at = nextRefresh(now, measured)
        val c = sunCoord(context, s)
        SunCalc.next(now, c.lat, c.lon)?.second?.plusSeconds(30)?.let { if (it.isBefore(at)) at = it }
        context.getSystemService(AlarmManager::class.java)
            ?.set(AlarmManager.RTC, at.toInstant().toEpochMilli(), refreshIntent(context))
    }

    fun iconRes(wx: Wx): Int = when (wx) {
        Wx.RAIN -> R.drawable.wx_rain
        Wx.SNOW -> R.drawable.wx_snow
        Wx.SLEET -> R.drawable.wx_sleet
        Wx.WIND -> R.drawable.wx_wind
        Wx.FROST -> R.drawable.wx_frost
        Wx.HEAT -> R.drawable.wx_heat
        Wx.DAY -> R.drawable.wx_day
        Wx.NIGHT -> R.drawable.wx_night
    }

    /** Miejsce do liczenia wschodu i zachodu: telefon (tryb lokalizacji), stacja albo Tarczyn. */
    fun sunCoord(context: Context, s: Snapshot): Coord {
        val p = Prefs(context)
        if (p.autoLocation && p.hasLocation) return Coord(p.lat, p.lon)
        return s.coord ?: Coord(Gios.HOME_LAT, Gios.HOME_LON)
    }

    /** Ta sama ikona w widgecie i w apce: liczona z tego samego pomiaru i tej samej pory dnia. */
    fun wxOf(context: Context, s: Snapshot): Wx {
        val c = sunCoord(context, s)
        return Wx.of(s.synop, Sun.isDay(ZonedDateTime.now(WARSAW), c.lat, c.lon))
    }

    /** "ciśnienie bardzo wysokie, spada". Na widgecie bez "stałe", żeby oszczędzić miejsce. */
    fun pressureWithTrend(s: Snapshot): String {
        val base = Fmt.pressureWords(s.synop?.pressure)
        val d = Trends.pressure3h(s.history) ?: return base
        if (kotlin.math.abs(d) < 1.0) return base
        return "$base, ${Trends.pressureWord(d)}"
    }

    /** Przerysowuje widget. Błąd zapisuje, żeby apka mogła go pokazać, zamiast po cichu zostawić stary widok. */
    fun renderAll(context: Context, s: Snapshot, loading: Boolean = false) {
        val p = Prefs(context)
        try {
            val mgr = AppWidgetManager.getInstance(context)
            val compact by lazy { build(context, s, big = false) }
            val big by lazy { build(context, s, big = true) }
            for (id in ids(context)) {
                if (Build.VERSION.SDK_INT >= 31) {
                    // launcher sam wybiera wariant pasujący do faktycznego rozmiaru widgetu
                    mgr.updateAppWidget(id, RemoteViews(mapOf(SizeF(250f, 110f) to compact, SizeF(BIG_W, BIG_H) to big)))
                } else {
                    val o = mgr.getAppWidgetOptions(id)
                    val fits = o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH) >= BIG_W &&
                        o.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT) >= BIG_H
                    mgr.updateAppWidget(id, if (fits) big else compact)
                }
            }
            p.widgetError = null
        } catch (e: Exception) {
            p.widgetError = "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    /** Od tego rozmiaru (dp) widget dostaje duży wariant: większe napisy, opisy na całą szerokość. */
    private const val BIG_W = 340f
    private const val BIG_H = 230f

    private fun build(context: Context, s: Snapshot, big: Boolean): RemoteViews {
        val syn = s.synop
        val v = RemoteViews(context.packageName, if (big) R.layout.widget_big else R.layout.widget)
        v.setImageViewResource(R.id.icon, iconRes(wxOf(context, s)))
        v.setTextViewText(R.id.temp, Fmt.temp(syn?.temp))
        val feels = Feels.text(syn)
        if (feels.isBlank()) {
            v.setViewVisibility(R.id.feels, View.GONE)
        } else {
            v.setTextViewText(R.id.feels, if (big) feels.replaceFirst(" ", "\n") else feels)
            v.setViewVisibility(R.id.feels, View.VISIBLE)
        }
        // w dużym wariancie opis ma całą szerokość, więc kierunek w pełnej formie
        v.setTextViewText(R.id.wind, Fmt.windWords(syn?.windMs, syn?.windDir, short = !big))
        v.setTextViewText(R.id.pressure, pressureWithTrend(s))
        v.setTextViewText(R.id.humidity, Fmt.humidityWords(syn?.humidity))
        v.setTextViewText(R.id.rain, Fmt.rainWords(syn?.rain, syn?.rain10min == true))

        val c = sunCoord(context, s)
        val ev = SunCalc.next(ZonedDateTime.now(WARSAW), c.lat, c.lon)
        if (ev != null) {
            val (isSunset, at) = ev
            val base = SystemClock.elapsedRealtime() + (at.toInstant().toEpochMilli() - System.currentTimeMillis())
            v.setChronometer(R.id.sun, base, if (isSunset) "zachód za %s" else "wschód za %s", true)
            v.setChronometerCountDown(R.id.sun, true)
            v.setTextViewCompoundDrawables(R.id.sun, if (isSunset) R.drawable.b_sunset else R.drawable.b_sunrise, 0, 0, 0)
            v.setViewVisibility(R.id.sun, View.VISIBLE)
        } else {
            v.setViewVisibility(R.id.sun, View.GONE)
        }
        if (big) {
            val t = SunCalc.times(java.time.LocalDate.now(WARSAW), c.lat, c.lon)
            val hm = java.time.format.DateTimeFormatter.ofPattern("HH:mm")
            v.setTextViewText(R.id.sun_times, t?.let { "wschód ${it.rise.format(hm)} · zachód ${it.set.format(hm)}" } ?: "")
            v.setTextViewText(R.id.day_length, t?.let { "dzień ${SunCalc.duration(it.dayLength)}" } ?: "")
        }

        v.setOnClickPendingIntent(R.id.root, openIntent(context))
        v.setOnClickPendingIntent(R.id.icon, refreshIntent(context))
        return v
    }
}
