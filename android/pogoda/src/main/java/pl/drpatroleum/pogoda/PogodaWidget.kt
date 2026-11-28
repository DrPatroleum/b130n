package pl.drpatroleum.pogoda

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import org.json.JSONObject
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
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
)

object Repo {
    private const val WEEK_MS = 7L * 24 * 3600 * 1000

    /** Pobiera świeże dane i zapisuje je. Przy błędzie zwraca ostatnie zapisane. */
    fun refresh(ctx: Context, foreground: Boolean = false): Snapshot {
        val p = Prefs(ctx)
        return try {
            // jedno zapytanie daje wszystkie stacje: i "moją", i ranking, i "Polskę teraz"
            val raw = Imgw.get("https://danepubliczne.imgw.pl/api/data/synop")
            val all = Imgw.parseSynopList(raw)
            p.synopAllJson = raw

            if (p.autoLocation) runCatching { pickNearest(ctx, p, all, foreground) }

            val mine = all.firstOrNull { it.id == p.stationId } ?: Imgw.fetchSynop(p.stationId).first
            p.synopJson = JSONObject().apply {
                put("id_stacji", mine.id); put("stacja", mine.station); put("data_pomiaru", mine.date)
                put("godzina_pomiaru", mine.hourUtc.toString())
                put("temperatura", mine.temp?.toString() ?: JSONObject.NULL)
                put("predkosc_wiatru", mine.windMs?.toString() ?: JSONObject.NULL)
                put("kierunek_wiatru", mine.windDir?.toString() ?: JSONObject.NULL)
                put("wilgotnosc_wzgledna", mine.humidity?.toString() ?: JSONObject.NULL)
                put("suma_opadu", mine.rain?.toString() ?: JSONObject.NULL)
                put("cisnienie", mine.pressure?.toString() ?: JSONObject.NULL)
            }.toString()
            val hist = History.merge(History.fromJson(p.history(mine.id)), History.point(mine), nowSec())
            p.setHistory(mine.id, History.toJson(hist))

            try {
                refreshAir(p)
                p.airError = null
            } catch (e: Exception) {
                p.airError = "GIOŚ: " + (e.message ?: e.javaClass.simpleName)
            }
            p.lastOk = System.currentTimeMillis()
            cached(ctx)
        } catch (e: Exception) {
            cached(ctx).copy(error = "brak połączenia z IMGW")
        }
    }

    /** Ustawia jako "moją" stację synoptyczną najbliższą telefonowi. */
    private fun pickNearest(ctx: Context, p: Prefs, all: List<Synop>, foreground: Boolean) {
        if (foreground || Locator.hasBackground(ctx)) Locator.update(ctx, allowFresh = true)
        if (!p.hasLocation) return
        if (p.coordsJson == null || System.currentTimeMillis() - p.coordsAt > WEEK_MS) {
            val meteo = Imgw.get("https://danepubliczne.imgw.pl/api/data/meteo")
            val coords = StationCoords.fromMeteo(meteo, all.map { it.id })
            if (coords.isNotEmpty()) {
                p.coordsJson = StationCoords.toJson(coords)
                p.coordsAt = System.currentTimeMillis()
            }
        }
        // tylko stacje, które mają aktualną temperaturę
        val newest = all.mapNotNull { it.localTime() }.maxOrNull()
        val usable = all.filter { it.temp != null && it.localTime() == newest }.map { it.id }.toSet()
        val (id, _) = StationCoords.nearest(StationCoords.fromJson(p.coordsJson), p.lat, p.lon, usable) ?: return
        val st = all.first { it.id == id }
        p.stationId = st.id
        p.stationName = st.station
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

    fun cached(ctx: Context): Snapshot {
        val p = Prefs(ctx)
        val synop = p.synopJson?.let { runCatching { Imgw.parseSynop(JSONObject(it)) }.getOrNull() }
        val all = p.synopAllJson?.let { runCatching { Imgw.parseSynopList(it) }.getOrNull() } ?: emptyList()
        val air = p.airLine?.let {
            runCatching {
                val o = JSONObject(it)
                Air(o.getString("name"), o.getDouble("km"), o.getInt("value").takeIf { v -> v >= 0 },
                    o.optString("category"), o.optString("time"))
            }.getOrNull()
        }
        val hist = History.merge(History.fromJson(p.history(p.stationId)), null, nowSec())
        val coord = StationCoords.fromJson(p.coordsJson)[p.stationId]
        val dist = if (p.autoLocation && p.hasLocation && coord != null) {
            Gios.distanceKm(p.lat, p.lon, coord.lat, coord.lon)
        } else null
        return Snapshot(synop, null, p.lastOk, all, air, hist, dist, p.airError, coord)
    }

    fun nowSec() = System.currentTimeMillis() / 1000
}

// ================================================================ widgety

/** Wspólna logika wszystkich rozmiarów widgetu. */
abstract class BaseWidget : AppWidgetProvider() {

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
        if (!Widgets.anyInstalled(context)) {
            context.getSystemService(AlarmManager::class.java)?.cancel(Widgets.refreshIntent(context))
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == Widgets.ACTION_REFRESH) {
            Widgets.renderAll(context, Repo.cached(context), loading = true)
            Widgets.refreshAsync(context, goAsync())
        }
    }
}

/** Po aktualizacji apki: od razu przerysuj widgety nowym układem (część launcherów sama tego nie robi). */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Widgets.renderAll(context, Repo.cached(context))
        Widgets.refreshAsync(context, goAsync())
    }
}

/** Główny widget: sam dopasowuje układ do rozmiaru (niski bez wykresu, wysoki z wykresem). */
class PogodaWidget : BaseWidget()

/** Mały, 2×1: ikona, temperatura, godzina. */
class PogodaWidgetSmall : BaseWidget()

/** Duży: ten sam widget co główny, domyślnie wysoki (z wykresem). */
class PogodaWidgetLarge : BaseWidget()

object Widgets {
    const val ACTION_REFRESH = "pl.drpatroleum.pogoda.REFRESH"
    private val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(WARSAW)

    /** Progi wysokości (dp): niżej mniejsze napisy, od MID większe, od TALL dochodzi wykres. */
    private const val MID_DP = 215f
    private const val TALL_DP = 330f

    private fun ids(ctx: Context, cls: Class<*>): IntArray =
        AppWidgetManager.getInstance(ctx).getAppWidgetIds(ComponentName(ctx, cls))

    fun anyInstalled(ctx: Context) = listOf(PogodaWidget::class.java, PogodaWidgetSmall::class.java, PogodaWidgetLarge::class.java)
        .any { ids(ctx, it).isNotEmpty() }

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

    /** Następne odświeżenie o xx:20 albo za 20 minut, jeśli nowego pomiaru jeszcze nie ma. */
    fun scheduleNext(context: Context, s: Snapshot) {
        if (!anyInstalled(context)) return
        val measured = if (s.error == null) s.synop?.localTime() else null
        val now = ZonedDateTime.now(WARSAW)
        var at = nextRefresh(now, measured)
        // przy wschodzie i zachodzie odświeżamy widget, żeby odliczanie przeszło na kolejne zdarzenie
        val c = sunCoord(context, s)
        SunCalc.next(now, c.lat, c.lon)?.second?.plusSeconds(30)?.let { if (it.isBefore(at)) at = it }
        context.getSystemService(AlarmManager::class.java)
            ?.set(AlarmManager.RTC, at.toInstant().toEpochMilli(), refreshIntent(context))
    }

    private fun status(s: Snapshot, loading: Boolean): String = when {
        loading -> "odświeżam…"
        s.error != null && s.lastOk > 0 -> "brak sieci, dane z ${hm.format(Instant.ofEpochMilli(s.lastOk))}"
        s.error != null -> s.error
        s.synop != null -> Fmt.measured(s.synop)
        else -> ""
    }

    private fun stationLabel(s: Snapshot, fallback: String): String {
        val name = s.synop?.station?.ifBlank { null } ?: fallback
        return s.distanceKm?.let { "$name · ${it.toInt()} km" } ?: name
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

    fun wxOf(context: Context, s: Snapshot): Wx {
        val c = sunCoord(context, s)
        return Wx.of(s.synop, Sun.isDay(ZonedDateTime.now(WARSAW), c.lat, c.lon))
    }

    /** "ciśnienie bardzo wysokie, spada" (tendencja z ostatnich 3 godzin, jeśli jest historia). */
    fun pressureWithTrend(s: Snapshot): String {
        val base = Fmt.pressureWords(s.synop?.pressure)
        val d = Trends.pressure3h(s.history) ?: return base
        return "$base, ${Trends.pressureWord(d)}"
    }

    private fun setOptional(v: RemoteViews, id: Int, text: String?) {
        if (text.isNullOrBlank()) {
            v.setViewVisibility(id, View.GONE)
        } else {
            v.setTextViewText(id, text)
            v.setViewVisibility(id, View.VISIBLE)
        }
    }

    /** Przerysowuje wszystkie widgety. Błąd zapisuje, żeby apka mogła go pokazać, zamiast po cichu zostawić stary widok. */
    fun renderAll(context: Context, s: Snapshot, loading: Boolean = false) {
        val p = Prefs(context)
        try {
            renderAllUnsafe(context, s, loading)
            p.widgetError = null
        } catch (e: Exception) {
            p.widgetError = "${e.javaClass.simpleName}: ${e.message}"
        }
    }

    private fun renderAllUnsafe(context: Context, s: Snapshot, loading: Boolean) {
        val mgr = AppWidgetManager.getInstance(context)
        val label = stationLabel(s, Prefs(context).stationName)
        val wx = wxOf(context, s)

        ids(context, PogodaWidgetSmall::class.java).takeIf { it.isNotEmpty() }?.let { ids ->
            val v = RemoteViews(context.packageName, R.layout.widget_small)
            v.setImageViewResource(R.id.icon, iconRes(wx))
            v.setTextViewText(R.id.station, label)
            v.setTextViewText(R.id.temp, Fmt.temp(s.synop?.temp))
            setOptional(v, R.id.feels, Feels.text(s.synop))
            v.setOnClickPendingIntent(R.id.root, openIntent(context))
            mgr.updateAppWidget(ids, v)
        }

        val short by lazy { build(context, s, loading, label, wx, Mode.SHORT) }
        val mid by lazy { build(context, s, loading, label, wx, Mode.MID) }
        val tall by lazy { build(context, s, loading, label, wx, Mode.TALL) }
        for (cls in listOf(PogodaWidget::class.java, PogodaWidgetLarge::class.java)) {
            for (id in ids(context, cls)) {
                if (Build.VERSION.SDK_INT >= 31) {
                    // launcher sam wybiera układ pasujący do aktualnego rozmiaru widgetu
                    mgr.updateAppWidget(id, RemoteViews(mapOf(
                        SizeF(180f, 90f) to short, SizeF(180f, MID_DP) to mid, SizeF(180f, TALL_DP) to tall,
                    )))
                } else {
                    val h = mgr.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 0)
                    mgr.updateAppWidget(id, when {
                        h >= TALL_DP -> tall
                        h >= MID_DP -> mid
                        else -> short
                    })
                }
            }
        }
    }

    private enum class Mode { SHORT, MID, TALL }

    private fun build(context: Context, s: Snapshot, loading: Boolean, label: String, wx: Wx, mode: Mode): RemoteViews {
        val tall = mode == Mode.TALL
        val syn = s.synop
        val layout = when (mode) {
            Mode.SHORT -> R.layout.widget_short
            Mode.MID -> R.layout.widget
            Mode.TALL -> R.layout.widget_large
        }
        val v = RemoteViews(context.packageName, layout)
        v.setImageViewResource(R.id.icon, iconRes(wx))
        v.setTextViewText(R.id.temp, Fmt.temp(syn?.temp))
        setOptional(v, R.id.feels, Feels.text(syn))
        v.setTextViewText(R.id.wind, Fmt.windWords(syn?.windMs, syn?.windDir))
        v.setTextViewText(R.id.pressure, pressureWithTrend(s))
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
        v.setTextViewText(R.id.humidity, Fmt.humidityWords(syn?.humidity))
        v.setTextViewText(R.id.rain, Fmt.rainWords(syn?.rain))
        if (tall) {
            val bmp = chartBitmap(context, History.last(s.history, 24, Repo.nowSec()))
            if (bmp != null) {
                v.setImageViewBitmap(R.id.chart, bmp)
                v.setViewVisibility(R.id.chart, View.VISIBLE)
                v.setViewVisibility(R.id.chart_empty, View.GONE)
            } else {
                v.setViewVisibility(R.id.chart, View.GONE)
                v.setViewVisibility(R.id.chart_empty, View.VISIBLE)
            }
        }
        v.setOnClickPendingIntent(R.id.root, openIntent(context))
        v.setOnClickPendingIntent(R.id.icon, refreshIntent(context))
        return v
    }

    /** Prosty wykres temperatury z ostatniej doby jako obrazek do widgetu. */
    private fun chartBitmap(context: Context, pts: List<HistPoint>): Bitmap? {
        val data = pts.filter { it.temp != null }
        if (data.size < 2) return null
        val w = 640
        val h = 170
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val lineColor = context.getColor(R.color.widget_accent)
        val textColor = context.getColor(R.color.widget_text_secondary)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor; strokeWidth = 5f; style = Paint.Style.STROKE }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 24f }
        val min = data.minOf { it.temp!! }
        val max = data.maxOf { it.temp!! }
        val span = (max - min).coerceAtLeast(1.0)
        val t0 = data.first().t
        val t1 = data.last().t
        val top = 28f
        val bottom = h - 30f
        val left = 78f
        val right = w - 8f
        fun x(t: Long) = left + (right - left) * ((t - t0).toFloat() / (t1 - t0).coerceAtLeast(1))
        fun y(v: Double) = (bottom - (bottom - top) * ((v - min) / span)).toFloat()
        val path = Path()
        data.forEachIndexed { i, p -> if (i == 0) path.moveTo(x(p.t), y(p.temp!!)) else path.lineTo(x(p.t), y(p.temp!!)) }
        c.drawPath(path, line)
        c.drawText(Fmt.temp(max), 0f, top + 8f, text)
        c.drawText(Fmt.temp(min), 0f, bottom + 4f, text)
        c.drawText(hm.format(Instant.ofEpochSecond(t0)), left, h - 2f, text)
        val end = hm.format(Instant.ofEpochSecond(t1))
        c.drawText(end, right - text.measureText(end), h - 2f, text)
        return bmp
    }
}
