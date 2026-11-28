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
    val warnings: List<Warning>,
    val error: String?,
    val lastOk: Long,
    val all: List<Synop> = emptyList(),
    val air: Air? = null,
    val history: List<HistPoint> = emptyList(),
)

object Repo {
    private const val AIR_STATIONS_MAX_AGE_MS = 7L * 24 * 3600 * 1000

    /** Pobiera świeże dane i zapisuje je. Przy błędzie zwraca ostatnie zapisane. */
    fun refresh(ctx: Context): Snapshot {
        val p = Prefs(ctx)
        return try {
            // jedno zapytanie daje wszystkie stacje: i "moją", i ranking, i "Polskę teraz"
            val raw = Imgw.get("https://danepubliczne.imgw.pl/api/data/synop")
            val all = Imgw.parseSynopList(raw)
            val mine = all.firstOrNull { it.id == p.stationId } ?: Imgw.fetchSynop(p.stationId).first
            p.synopAllJson = raw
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

            runCatching { Imgw.fetchWarningsRaw() }.getOrNull()?.let { p.warningsJson = it }
            runCatching { refreshAir(p) }
            p.lastOk = System.currentTimeMillis()
            cached(ctx)
        } catch (e: Exception) {
            cached(ctx).copy(error = "brak połączenia z IMGW")
        }
    }

    /** Indeks z najbliższej stacji GIOŚ, która go ma (w promieniu 30 km od Tarczyna). */
    private fun refreshAir(p: Prefs) {
        val stale = System.currentTimeMillis() - p.airStationsAt > AIR_STATIONS_MAX_AGE_MS
        if (p.airStationsJson == null || stale) {
            p.airStationsJson = Imgw.get("https://api.gios.gov.pl/pjp-api/v1/rest/station/findAll?page=0&size=500")
            p.airStationsAt = System.currentTimeMillis()
        }
        val near = Gios.nearby(Gios.parseStations(p.airStationsJson!!)).take(3)
        if (near.isEmpty()) {
            p.airLine = null
            return
        }
        var best: Air? = null
        for ((st, km) in near) {
            val air = runCatching { Gios.parseIndex(Gios.fetchIndexRaw(st.id), st, km) }.getOrNull() ?: continue
            if (best == null) best = air
            if (air.value != null) { best = air; break }
        }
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
        return Snapshot(synop, warnings(p), null, p.lastOk, all, air, hist)
    }

    private fun warnings(p: Prefs): List<Warning> =
        p.warningsJson?.let { runCatching { Imgw.active(Imgw.parseWarnings(it, p.teryt)) }.getOrNull() } ?: emptyList()

    fun nowSec() = System.currentTimeMillis() / 1000
}

// ================================================================ widgety

/** Wspólna logika trzech rozmiarów widgetu. */
abstract class BaseWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        Widgets.refreshAsync(context, goAsync())
    }

    override fun onEnabled(context: Context) {
        Widgets.renderAll(context, Repo.cached(context), loading = true)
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

/** Średni, 4×2: pomiar, ostrzeżenie, "Polska teraz", jakość powietrza. */
class PogodaWidget : BaseWidget()

/** Mały, 2×1: temperatura i znacznik ostrzeżenia. */
class PogodaWidgetSmall : BaseWidget()

/** Duży, 4×3: wszystko plus wykres temperatury z ostatniej doby. */
class PogodaWidgetLarge : BaseWidget()

object Widgets {
    const val ACTION_REFRESH = "pl.drpatroleum.pogoda.REFRESH"
    private val hm = DateTimeFormatter.ofPattern("HH:mm").withZone(WARSAW)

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
        val at = nextRefresh(ZonedDateTime.now(WARSAW), measured)
        context.getSystemService(AlarmManager::class.java)
            ?.set(AlarmManager.RTC, at.toInstant().toEpochMilli(), refreshIntent(context))
    }

    private fun status(s: Snapshot, loading: Boolean): String = when {
        loading -> "odświeżam…"
        s.error != null && s.lastOk > 0 -> "${s.error}, dane z ${hm.format(Instant.ofEpochMilli(s.lastOk))}"
        s.error != null -> s.error
        s.synop != null -> Fmt.measured(s.synop)
        else -> ""
    }

    private fun warningText(s: Snapshot): String? {
        if (s.warnings.isEmpty()) return null
        val more = if (s.warnings.size > 1) " (+${s.warnings.size - 1})" else ""
        return Fmt.warningShort(s.warnings.first()) + more
    }

    private fun setOptional(v: RemoteViews, id: Int, text: String?) {
        if (text.isNullOrBlank()) {
            v.setViewVisibility(id, View.GONE)
        } else {
            v.setTextViewText(id, text)
            v.setViewVisibility(id, View.VISIBLE)
        }
    }

    fun renderAll(context: Context, s: Snapshot, loading: Boolean = false) {
        val mgr = AppWidgetManager.getInstance(context)
        val name = s.synop?.station?.ifBlank { null } ?: Prefs(context).stationName
        val syn = s.synop

        ids(context, PogodaWidgetSmall::class.java).takeIf { it.isNotEmpty() }?.let { ids ->
            val v = RemoteViews(context.packageName, R.layout.widget_small)
            v.setTextViewText(R.id.station, name)
            v.setTextViewText(R.id.temp, Fmt.temp(syn?.temp))
            setOptional(v, R.id.feels, Feels.text(syn))
            v.setViewVisibility(R.id.warn_icon, if (s.warnings.isEmpty()) View.GONE else View.VISIBLE)
            v.setOnClickPendingIntent(R.id.root, openIntent(context))
            mgr.updateAppWidget(ids, v)
        }

        for ((cls, layout) in listOf(PogodaWidget::class.java to R.layout.widget, PogodaWidgetLarge::class.java to R.layout.widget_large)) {
            val ids = ids(context, cls)
            if (ids.isEmpty()) continue
            val v = RemoteViews(context.packageName, layout)
            v.setTextViewText(R.id.station, name)
            v.setTextViewText(R.id.temp, Fmt.temp(syn?.temp))
            setOptional(v, R.id.feels, Feels.text(syn))
            v.setTextViewText(R.id.wind, Fmt.wind(syn?.windMs, syn?.windDir))
            v.setTextViewText(R.id.humidity, Fmt.humidity(syn?.humidity) + " · " + Fmt.pressure(syn?.pressure))
            v.setTextViewText(R.id.rain, Fmt.rain(syn?.rain))
            setOptional(v, R.id.warning, warningText(s))
            setOptional(v, R.id.poland, PolandNow.text(s.all).ifBlank { null }?.let { "Polska: $it" })
            setOptional(v, R.id.air, airText(s.air))
            v.setTextViewText(R.id.status, status(s, loading))
            if (layout == R.layout.widget_large) {
                val pts = History.last(s.history, 24, Repo.nowSec())
                val bmp = chartBitmap(context, pts)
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
            v.setOnClickPendingIntent(R.id.refresh, refreshIntent(context))
            mgr.updateAppWidget(ids, v)
        }
    }

    /** Prosty wykres temperatury z ostatniej doby jako obrazek do widgetu. */
    private fun chartBitmap(context: Context, pts: List<HistPoint>): Bitmap? {
        val data = pts.filter { it.temp != null }
        if (data.size < 2) return null
        val w = 640
        val h = 150
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val lineColor = context.getColor(R.color.widget_accent)
        val textColor = context.getColor(R.color.widget_text_secondary)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = lineColor; strokeWidth = 4f; style = Paint.Style.STROKE }
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = textColor; textSize = 22f }
        val min = data.minOf { it.temp!! }
        val max = data.maxOf { it.temp!! }
        val span = (max - min).coerceAtLeast(1.0)
        val t0 = data.first().t
        val t1 = data.last().t
        val top = 26f
        val bottom = h - 26f
        val left = 70f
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
