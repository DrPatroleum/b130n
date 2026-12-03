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
    var snap by remember { mutableStateOf(Repo.cached(ctx, full = true)) }
    var forecast by remember { mutableStateOf<Pair<Fc, Long>?>(null) }
    var fcDays by remember { mutableIntStateOf(1) }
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
    // pierwsze uruchomienie: apka domyślnie pokazuje najbliższą stację, więc raz pyta o lokalizację
    LaunchedEffect(Unit) {
        if (prefs.autoLocation && !Locator.hasForeground(ctx) && !prefs.askedLocation) {
            prefs.askedLocation = true
            fgLauncher.launch(android.Manifest.permission.ACCESS_COARSE_LOCATION)
        }
    }

    LaunchedEffect(reload) {
        loading = true
        snap = withContext(Dispatchers.IO) { Repo.refresh(ctx, foreground = true) }
        myId = prefs.stationId
        forecast = withContext(Dispatchers.IO) { Repo.forecast(ctx, Widgets.sunCoord(ctx, snap)) }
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

        item {
            Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Prognoza", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    listOf(1 to "Jutro", 3 to "3 dni", 7 to "7 dni").forEach { (n, label) ->
                        FilterChip(selected = fcDays == n, onClick = { fcDays = n }, label = { Text(label) },
                            modifier = Modifier.padding(start = 6.dp))
                    }
                }
                val fc = forecast
                if (fc == null) {
                    Text(if (loading) "Pobieram prognozę…" else "Nie udało się pobrać prognozy.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    ForecastView(fc.first, fcDays)
                    val p = Prefs(ctx)
                    val where = if (p.autoLocation && p.hasLocation) "dla Twojej lokalizacji" else "dla stacji ${snap.synop?.station ?: p.stationName}"
                    Text(
                        "Prognoza $where, pobrana o ${HM.format(java.time.Instant.ofEpochMilli(fc.second).atZone(WARSAW))}. " +
                            "Źródło: Open-Meteo.com (modele ICON, DWD), dane na licencji CC BY 4.0. Pomiary: IMGW-PIB.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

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
                stale = newest != null && s.localTime()?.isBefore(newest.minusMinutes(30)) == true,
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
                        "${Fmt.pressure(s.pressure)}, ${Fmt.rainWords(s.rain, s.rain10min)}. ${Fmt.measured(s)}.",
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
            val from = s?.pressureFrom?.let { " (ze stacji $it)" } ?: ""
            Bullet(R.drawable.b_pressure, Fmt.pressureWords(s?.pressure) + (s?.pressure?.let { ", ${it.roundToInt()} hPa" } ?: "") + trend + from)
            Bullet(R.drawable.b_humidity, Fmt.humidityWords(s?.humidity))
            Bullet(R.drawable.b_rain, Fmt.rainWords(s?.rain, s?.rain10min == true))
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

private val DAY_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("EEEE, d MMMM", java.util.Locale("pl", "PL"))

fun fcIconRes(code: Int): Int = when (OpenMeteo.icon(code)) {
    OpenMeteo.Icon.SUN -> R.drawable.wx_sun
    OpenMeteo.Icon.PARTLY -> R.drawable.wx_day
    OpenMeteo.Icon.CLOUD -> R.drawable.wx_cloud
    OpenMeteo.Icon.FOG -> R.drawable.wx_fog
    OpenMeteo.Icon.RAIN -> R.drawable.wx_rain
    OpenMeteo.Icon.SLEET -> R.drawable.wx_sleet
    OpenMeteo.Icon.SNOW -> R.drawable.wx_snow
    OpenMeteo.Icon.STORM -> R.drawable.wx_storm
}

/** Jutro: przebieg co 3 godziny i podsumowanie dnia. 3 i 7 dni: po jednym wierszu na dzień. */
@Composable
private fun ForecastView(fc: Fc, days: Int) {
    val today = java.time.LocalDate.now(WARSAW)
    val list = OpenMeteo.nextDays(fc, today, days)
    if (list.isEmpty()) {
        Text("Brak prognozy na te dni.", style = MaterialTheme.typography.bodySmall)
        return
    }
    list.forEach { DayRow(it) }
    if (days == 1) {
        OpenMeteo.tomorrowHours(fc, today).forEach { HourRow(it) }
    }
}

@Composable
private fun DayRow(d: DayFc) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(fcIconRes(d.code)), contentDescription = OpenMeteo.describe(d.code),
            modifier = Modifier.width(40.dp).height(40.dp),
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(d.date.format(DAY_NAME).replaceFirstChar { it.uppercase() }, fontWeight = FontWeight.Medium)
            Text(OpenMeteo.describe(d.code), style = MaterialTheme.typography.bodyMedium)
            val parts = buildList {
                d.precip?.let { p ->
                    add(if (p <= 0.0) "bez opadów" else String.format(java.util.Locale("pl", "PL"), "opad %.1f mm", p) +
                        (d.precipProb?.let { " ($it%)" } ?: ""))
                }
                d.windMax?.let { w -> add("wiatr do ${w.roundToInt()} km/h" + (d.windDir?.let { " ${Fmt.windDir(it, 1.0)}" } ?: "")) }
            }
            if (parts.isNotEmpty()) Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(Fmt.temp(d.tMax), style = MaterialTheme.typography.titleMedium)
            Text(Fmt.temp(d.tMin), style = MaterialTheme.typography.bodyMedium, color = muted)
        }
    }
    HorizontalDivider()
}

@Composable
private fun HourRow(h: HourFc) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(h.time.toLocalTime().format(HM), modifier = Modifier.width(52.dp), style = MaterialTheme.typography.bodyMedium)
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(fcIconRes(h.code)), contentDescription = OpenMeteo.describe(h.code),
            modifier = Modifier.width(28.dp).height(28.dp),
        )
        Text(Fmt.temp(h.temp), modifier = Modifier.width(80.dp).padding(start = 8.dp), fontWeight = FontWeight.Medium)
        val parts = buildList {
            add(OpenMeteo.describe(h.code))
            h.precipProb?.takeIf { it > 0 }?.let { add("opad $it%") }
            h.wind?.let { add("${it.roundToInt()} km/h") }
        }
        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = muted, modifier = Modifier.weight(1f))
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
                if (key != SortKey.RAIN) add(Fmt.rainWords(s.rain, s.rain10min))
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
