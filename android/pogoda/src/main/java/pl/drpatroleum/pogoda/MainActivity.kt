@file:OptIn(ExperimentalMaterial3Api::class)

package pl.drpatroleum.pogoda

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.Switch
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val dark = isSystemInDarkTheme()
            val ctx = LocalContext.current
            val scheme = when {
                Build.VERSION.SDK_INT >= 31 && dark -> dynamicDarkColorScheme(ctx)
                Build.VERSION.SDK_INT >= 31 -> dynamicLightColorScheme(ctx)
                dark -> darkColorScheme()
                else -> lightColorScheme()
            }
            MaterialTheme(colorScheme = scheme) {
                Surface(Modifier.fillMaxSize()) { Screen() }
            }
        }
    }
}

private val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_HM: DateTimeFormatter = DateTimeFormatter.ofPattern("EEE HH:mm", java.util.Locale("pl", "PL"))

@Composable
private fun Screen() {
    val ctx = LocalContext.current
    val prefs = remember { Prefs(ctx) }
    var snap by remember { mutableStateOf(Repo.cached(ctx)) }
    var hours by remember { mutableIntStateOf(24) }
    var loading by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var myId by remember { mutableStateOf(prefs.stationId) }
    var sortKey by remember { mutableStateOf(SortKey.TEMP) }
    var asc by remember { mutableStateOf(true) }
    var pick by remember { mutableStateOf<Synop?>(null) }
    var auto by remember { mutableStateOf(prefs.autoLocation && Locator.hasForeground(ctx)) }
    var background by remember { mutableStateOf(Locator.hasBackground(ctx)) }

    val bgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        background = ok || Locator.hasBackground(ctx)
    }
    val fgLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        auto = ok
        prefs.autoLocation = ok
        if (ok) reload++
    }

    LaunchedEffect(reload) {
        loading = true
        snap = withContext(Dispatchers.IO) { Repo.refresh(ctx, foreground = true) }
        myId = prefs.stationId
        Widgets.renderAll(ctx, snap)
        Widgets.scheduleNext(ctx, snap)
        loading = false
    }

    val stations = snap.all

    val sorted = remember(stations, sortKey, asc) { sortStations(stations, sortKey, asc) }
    val newest = stations.mapNotNull { it.localTime() }.maxOrNull()

    LazyColumn(
        Modifier.fillMaxSize().safeDrawingPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Pogoda IMGW", style = MaterialTheme.typography.headlineSmall)
                    val version = remember {
                        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: "?"
                    }
                    Text("wersja $version", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                TextButton(onClick = { reload++ }, enabled = !loading) { Text(if (loading) "Odświeżam…" else "Odśwież") }
            }
        }

        item { MyStation(snap, prefs.stationName, loading) }

        prefs.widgetError?.let { err ->
            item {
                Text("Widget nie dał się odświeżyć: $err", color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
            }
        }

        item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ostatnie godziny", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    listOf(24, 48, 72).forEach { h ->
                        FilterChip(selected = hours == h, onClick = { hours = h }, label = { Text("$h h") },
                            modifier = Modifier.padding(start = 6.dp))
                    }
                }
                androidx.compose.runtime.key(hours) {
                    HistoryCharts(History.last(snap.history, hours, Repo.nowSec()), hours)
                }
            }
        }

        item {
            Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Wszystkie stacje (${stations.size})", style = MaterialTheme.typography.titleMedium)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SortKey.entries.forEach { k ->
                        FilterChip(
                            selected = k == sortKey,
                            onClick = {
                                if (k == sortKey) asc = !asc else { sortKey = k; asc = k.defaultAsc }
                            },
                            label = { Text(if (k == sortKey) "${k.label} ${if (asc) "↑" else "↓"}" else k.label) },
                        )
                    }
                }
                val order = if (asc) sortKey.ascText else sortKey.descText
                val at = newest?.let { ", pomiar ${it.format(HM)}" } ?: ""
                Text("Kolejność: $order$at. Dotknij stacji, żeby ustawić ją w widgecie.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (stations.isEmpty() && !loading) {
                    Text("Nie udało się pobrać listy stacji.", color = MaterialTheme.colorScheme.error)
                }
            }
        }

        itemsIndexed(sorted, key = { _, s -> s.id }) { i, s ->
            StationRow(
                rank = i + 1,
                s = s,
                key = sortKey,
                mine = s.id == myId,
                stale = newest != null && s.localTime()?.isBefore(newest) == true,
                onClick = { pick = s },
            )
            HorizontalDivider()
        }

        item {
            Column(Modifier.padding(top = 18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Ustawienia", style = MaterialTheme.typography.titleMedium)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Najbliższa stacja według lokalizacji")
                        Text(
                            if (auto) "Stacja zmienia się sama, gdy jesteś w innym miejscu."
                            else "Wyłączone: widget pokazuje stację wybraną ręcznie.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Switch(checked = auto, onCheckedChange = { on ->
                        if (on && !Locator.hasForeground(ctx)) {
                            fgLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
                        } else {
                            auto = on
                            prefs.autoLocation = on
                            if (on) reload++
                        }
                    })
                }
                if (auto && !background && Build.VERSION.SDK_INT >= 29) {
                    Text(
                        "Teraz stacja zmienia się, gdy otworzysz apkę. Żeby widget robił to sam, w ustawieniach " +
                            "lokalizacji wybierz „Zezwalaj zawsze”.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = {
                        bgLauncher.launch(android.Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    }) { Text("Zezwól na lokalizację w tle") }
                }
                Text(
                    "Widget: przytrzymaj palec na ekranie głównym → Widżety → Pogoda IMGW. Pomiary IMGW są co pełną " +
                        "godzinę, widget pobiera je o xx:20 (jeśli nowego pomiaru jeszcze nie ma, próbuje ponownie po " +
                        "20 minutach). Strzałki w widgecie odświeżają od razu.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    "Źródło: Instytut Meteorologii i Gospodarki Wodnej – Państwowy Instytut Badawczy (danepubliczne.imgw.pl).",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    pick?.let { s ->
        AlertDialog(
            onDismissRequest = { pick = null },
            title = { Text(s.station) },
            text = {
                Text(
                    "${Fmt.temp(s.temp)}, ${Fmt.wind(s.windMs, s.windDir)}, ${Fmt.humidity(s.humidity)}, " +
                        "${Fmt.pressure(s.pressure)}, ${Fmt.rain(s.rain)}. ${Fmt.measured(s)}.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    prefs.autoLocation = false
                    auto = false
                    prefs.stationId = s.id
                    prefs.stationName = s.station
                    myId = s.id
                    pick = null
                    reload++
                }) { Text("Ustaw w widgecie") }
            },
            dismissButton = { TextButton(onClick = { pick = null }) { Text("Zamknij") } },
        )
    }
}

@Composable
private fun MyStation(snap: Snapshot, fallbackName: String, loading: Boolean) {
    val ctx = LocalContext.current
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val s = snap.synop
            val dist = snap.distanceKm?.let { " · ${it.roundToInt()} km od Ciebie" } ?: ""
            Text("Twoja stacja: ${s?.station ?: fallbackName}$dist", style = MaterialTheme.typography.labelLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(Widgets.iconRes(Widgets.wxOf(ctx, snap))),
                    contentDescription = Widgets.wxOf(ctx, snap).label,
                    modifier = Modifier.padding(end = 8.dp).width(56.dp),
                )
                Column {
                    Text(Fmt.temp(s?.temp), fontSize = 44.sp, fontWeight = FontWeight.Light)
                    Feels.text(s).takeIf { it.isNotBlank() }?.let { Text(it, fontWeight = FontWeight.Medium) }
                }
            }
            Spacer(Modifier.height(4.dp))
            Bullet(R.drawable.b_wind, Fmt.windWords(s?.windMs, s?.windDir) + (s?.windMs?.let { ", ${(it * 3.6).roundToInt()} km/h" } ?: ""))
            val trend = Trends.pressure3h(snap.history)?.let { d ->
                val signed = String.format(java.util.Locale("pl", "PL"), "%+.1f", d).replace("-", "−")
                ", ${Trends.pressureWord(d)} ($signed hPa w 3 h)"
            } ?: ""
            Bullet(R.drawable.b_pressure, Fmt.pressureWords(s?.pressure) + (s?.pressure?.let { ", ${it.roundToInt()} hPa" } ?: "") + trend)
            Bullet(R.drawable.b_humidity, Fmt.humidityWords(s?.humidity))
            Bullet(R.drawable.b_rain, Fmt.rainWords(s?.rain))
            // temperatura przy gruncie: tylko gdy stacja ją mierzy
            snap.ground?.let { g ->
                val hint = GroundTemp.frostHint(g, s?.temp)?.let { ", $it" } ?: ""
                Bullet(R.drawable.b_ground, "przy gruncie ${Fmt.temp(g.temp)} (${g.time.format(HM)})$hint")
            }
            Trends.vsYesterday(snap.history)?.let { Bullet(R.drawable.b_history, Trends.yesterdayText(it)) }
            SunInfo(Widgets.sunCoord(ctx, snap))
            val status = when {
                loading -> "odświeżam…"
                snap.error != null -> snap.error
                s != null -> Fmt.measured(s)
                else -> ""
            }
            Text(status, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            airText(snap.air).takeIf { it.isNotBlank() }?.let { Bullet(R.drawable.b_air, it) }
            if (snap.air == null) {
                val why = snap.airError ?: "brak stacji GIOŚ z indeksem w promieniu 30 km"
                Text("Jakość powietrza: brak danych ($why).",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            PolandNow.extremes(snap.all)?.let { (c, w) ->
                Text("Polska teraz", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 6.dp))
                Bullet(R.drawable.b_cold, "${Fmt.temp(c.temp)}  ${c.station}")
                Bullet(R.drawable.b_warm, "${Fmt.temp(w.temp)}  ${w.station}")
            }
        }
    }
}

/** Linijka z kolorową ikonką na początku (wypunktowanie). */
@Composable
private fun Bullet(icon: Int, text: String) {
    Row(Modifier.padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(icon),
            contentDescription = null,
            modifier = Modifier.padding(top = 2.dp, end = 10.dp).width(20.dp).height(20.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

/** Wschód, zachód, długość dnia i ile zostało do najbliższego zdarzenia. */
@Composable
private fun SunInfo(c: Coord) {
    val today = java.time.LocalDate.now(WARSAW)
    val t = SunCalc.times(today, c.lat, c.lon) ?: return
    val y = SunCalc.times(today.minusDays(1), c.lat, c.lon)
    Spacer(Modifier.height(6.dp))
    Bullet(R.drawable.b_sunrise, "wschód ${t.rise.format(HM)} · zachód ${t.set.format(HM)}")
    val diff = y?.let { t.dayLength.toMinutes() - it.dayLength.toMinutes() }
    val diffText = when {
        diff == null -> ""
        diff == 0L -> ", tyle samo co wczoraj"
        diff > 0 -> ", o $diff min dłużej niż wczoraj"
        else -> ", o ${-diff} min krócej niż wczoraj"
    }
    Bullet(R.drawable.b_day, "dzień trwa ${SunCalc.duration(t.dayLength)}$diffText")
    val now = java.time.ZonedDateTime.now(WARSAW)
    SunCalc.next(now, c.lat, c.lon)?.let { (isSunset, at) ->
        val left = SunCalc.duration(java.time.Duration.between(now, at))
        Bullet(R.drawable.b_timer, if (isSunset) "do zachodu $left" else "do wschodu $left")
    }
}

/** Wykresy temperatury, ciśnienia i opadu z zapisanych pomiarów Twojej stacji. */
@Composable
private fun HistoryCharts(pts: List<HistPoint>, hours: Int) {
    if (pts.size < 2) {
        Text(
            "Wykres pojawi się po kilku godzinach. Apka zapisuje każdy pobrany pomiar Twojej stacji " +
                "(najpewniej, gdy na ekranie głównym jest widget, bo to on pobiera dane co godzinę).",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val accent = MaterialTheme.colorScheme.primary
    val rainColor = MaterialTheme.colorScheme.tertiary
    LineChart("Temperatura", pts, { it.temp }, { Fmt.temp(it) }, accent)
    LineChart("Ciśnienie", pts, { it.pressure }, { "${it.roundToInt()} hPa" }, accent)
    BarChart("Opad", pts, { it.rain }, rainColor)
    val first = pts.first().t
    val last = pts.last().t
    Text(
        "pomiarów: ${pts.size}",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    // gdy zapisana historia jest krótsza niż wybrany okres, mówimy to wprost
    val spanH = (last - first) / 3600
    if (spanH < hours - 2) {
        Text(
            "Zapisana historia sięga na razie $spanH h wstecz, więc wykres $hours h pokazuje tylko ten okres.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LineChart(
    title: String,
    pts: List<HistPoint>,
    value: (HistPoint) -> Double?,
    fmt: (Double) -> String,
    color: androidx.compose.ui.graphics.Color,
) {
    val data = pts.mapNotNull { p -> value(p)?.let { p.t to it } }
    if (data.size < 2) return
    val lo = data.minBy { it.second }
    val hi = data.maxBy { it.second }
    val min = lo.second
    val max = hi.second
    val t0 = pts.first().t
    val t1 = pts.last().t
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Text("$title teraz: ${fmt(data.last().second)}", style = MaterialTheme.typography.bodyMedium)
    // skrajne wartości z wybranego okresu, z dniem i godziną, żeby było widać, skąd pochodzą
    Text("min ${fmt(min)} (${DAY_HM.format(java.time.Instant.ofEpochSecond(lo.first).atZone(WARSAW))}) · " +
            "max ${fmt(max)} (${DAY_HM.format(java.time.Instant.ofEpochSecond(hi.first).atZone(WARSAW))})",
        style = MaterialTheme.typography.bodySmall, color = muted)
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Column(Modifier.height(90.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Text(fmt(max), style = MaterialTheme.typography.labelSmall, color = muted)
            Text(fmt(min), style = MaterialTheme.typography.labelSmall, color = muted)
        }
        Spacer(Modifier.width(6.dp))
        androidx.compose.foundation.Canvas(Modifier.weight(1f).height(90.dp)) {
        val span = (max - min).coerceAtLeast(1.0)
        fun x(t: Long) = size.width * ((t - t0).toFloat() / (t1 - t0).coerceAtLeast(1))
        fun y(v: Double) = (size.height - size.height * ((v - min) / span)).toFloat()
        val path = androidx.compose.ui.graphics.Path()
        data.forEachIndexed { i, (t, v) -> if (i == 0) path.moveTo(x(t), y(v)) else path.lineTo(x(t), y(v)) }
        drawPath(path, color, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
        }
    }
    Row(Modifier.fillMaxWidth()) {
        Text(DAY_HM.format(java.time.Instant.ofEpochSecond(t0).atZone(WARSAW)),
            style = MaterialTheme.typography.labelSmall, color = muted, modifier = Modifier.weight(1f))
        Text(DAY_HM.format(java.time.Instant.ofEpochSecond(t1).atZone(WARSAW)),
            style = MaterialTheme.typography.labelSmall, color = muted)
    }
}

@Composable
private fun BarChart(title: String, pts: List<HistPoint>, value: (HistPoint) -> Double?, color: androidx.compose.ui.graphics.Color) {
    val data = pts.mapNotNull { p -> value(p)?.let { p.t to it } }
    if (data.isEmpty()) return
    val max = data.maxOf { it.second }
    Text(
        "$title: " + if (max <= 0.0) "bez opadu" else "najwięcej ${String.format(java.util.Locale("pl", "PL"), "%.1f", max)} mm",
        style = MaterialTheme.typography.bodyMedium,
    )
    if (max <= 0.0) return
    val t0 = pts.first().t
    val t1 = pts.last().t
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().height(50.dp).padding(vertical = 4.dp)) {
        val bw = (size.width / data.size.coerceAtLeast(1)).coerceIn(2f, 14f)
        data.forEach { (t, v) ->
            val x = size.width * ((t - t0).toFloat() / (t1 - t0).coerceAtLeast(1))
            val h = (size.height * (v / max)).toFloat()
            drawRect(color, topLeft = androidx.compose.ui.geometry.Offset(x - bw / 2, size.height - h),
                size = androidx.compose.ui.geometry.Size(bw, h))
        }
    }
}

/** Wartość, po której sortujemy, pokazana dużą czcionką po prawej. */
private fun mainValue(s: Synop, key: SortKey): String = when (key) {
    SortKey.TEMP, SortKey.NAME -> Fmt.temp(s.temp)
    SortKey.RAIN -> s.rain?.let { String.format(java.util.Locale("pl", "PL"), "%.1f mm", it) } ?: "–"
    SortKey.WIND -> s.windMs?.let { "${(it * 3.6).roundToInt()} km/h" } ?: "–"
    SortKey.HUMIDITY -> s.humidity?.let { "${it.roundToInt()}%" } ?: "–"
    SortKey.PRESSURE -> s.pressure?.let { "${it.roundToInt()} hPa" } ?: "–"
}

@Composable
private fun StationRow(rank: Int, s: Synop, key: SortKey, mine: Boolean, stale: Boolean, onClick: () -> Unit) {
    val bg = if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface
    Row(
        Modifier.fillMaxWidth().background(bg).clickable(onClick = onClick).padding(vertical = 8.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$rank.", Modifier.width(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall)
        Column(Modifier.weight(1f)) {
            Text(s.station + if (mine) "  (widget)" else "", fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal)
            val parts = buildList {
                if (key != SortKey.TEMP && key != SortKey.NAME) add(Fmt.temp(s.temp))
                if (key != SortKey.WIND) add(s.windMs?.let { "${(it * 3.6).roundToInt()} km/h ${Fmt.windDir(s.windDir, it)}".trim() } ?: "wiatr –")
                if (key != SortKey.RAIN) add(Fmt.rain(s.rain))
                if (key != SortKey.HUMIDITY) add(Fmt.humidity(s.humidity))
                if (key != SortKey.PRESSURE) add(Fmt.pressure(s.pressure))
                if (stale) add("starszy " + Fmt.measured(s))
            }
            Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(mainValue(s, key), fontSize = 20.sp, textAlign = TextAlign.End, modifier = Modifier.padding(start = 8.dp))
    }
}
