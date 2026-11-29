package pl.drpatroleum.gdzie

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Build
import android.view.WindowManager
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun PositionTab(live: Live) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("gdzie", Context.MODE_PRIVATE) }
    var keepOn by remember { mutableStateOf(prefs.getBoolean("keepOn", false)) }
    var tick by remember { mutableLongStateOf(0L) }
    var recenter by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }

    DisposableEffect(keepOn) {
        val w = (ctx as? Activity)?.window
        if (keepOn) w?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { w?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    val fix = live.fix
    // tick wymusza odświeżanie napisu „sprzed X s”
    val age = fix?.let { if (tick >= 0) live.ageSeconds(it) else 0L }
    val fromGps = fix?.provider == LocationManager.GPS_PROVIDER

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!live.locationEnabled) {
            Warning("Lokalizacja w telefonie jest wyłączona.", "Włącz lokalizację") { openLocationSettings(ctx) }
        }

        // ---------- współrzędne ----------
        ElevatedCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Współrzędne", style = MaterialTheme.typography.titleMedium)
                if (fix == null) {
                    Text("Szukam pozycji…", style = MaterialTheme.typography.headlineSmall)
                    Note("Pod gołym niebem pierwsza pozycja z GPS pojawia się zwykle po kilkunastu sekundach. W budynku może to potrwać dłużej albo się nie udać.")
                } else {
                    Text("${Fmt.dec(fix.latitude)}, ${Fmt.dec(fix.longitude)}",
                        fontSize = 24.sp, fontWeight = FontWeight.SemiBold, fontFamily = FontFamily.Monospace)
                    Text("${Fmt.dms(fix.latitude, true)}   ${Fmt.dms(fix.longitude, false)}",
                        style = MaterialTheme.typography.bodyMedium)
                    val src = if (fromGps) "z satelitów" else "z sieci (przybliżona)"
                    val acc = if (fix.hasAccuracy()) "dokładność ±${fix.accuracy.roundToInt()} m · " else ""
                    val ageText = if (age != null && age > 3) " · sprzed ${age} s" else ""
                    Note("$acc$src$ageText")
                    Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { share(ctx, fix.latitude, fix.longitude) }) { Text("Udostępnij") }
                        FilledTonalButton(onClick = { copy(ctx, "${Fmt.dec(fix.latitude)}, ${Fmt.dec(fix.longitude)}") }) { Text("Kopiuj") }
                        OutlinedButton(onClick = { openInMaps(ctx, fix.latitude, fix.longitude, "Tu jestem") }) { Text("Mapy") }
                    }
                }
            }
        }

        // ---------- wysokość i prędkość ----------
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ElevatedCard(Modifier.weight(1f)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Wysokość", style = MaterialTheme.typography.titleMedium)
                    val h = live.mslAltitude
                    Text(if (h != null) "${h.roundToInt()} m" else "—", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Note(when {
                        h == null -> "pojawi się z pozycją z satelitów"
                        live.mslApprox -> "n.p.m., w przybliżeniu (±10 m i więcej)"
                        fix != null && fix.hasVerticalAccuracy() ->
                            "n.p.m. · ±${fix.verticalAccuracyMeters.roundToInt()} m"
                        else -> "n.p.m."
                    })
                }
            }
            ElevatedCard(Modifier.weight(1f)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Prędkość", style = MaterialTheme.typography.titleMedium)
                    val ms = if (fix != null && fix.hasSpeed() && (age ?: 99) < 5) fix.speed else null
                    val moving = ms != null && ms >= 0.6f
                    val kmh = if (moving) ms!! * 3.6 else 0.0
                    Text(if (ms == null) "—" else "${kmh.roundToInt()} km/h", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                    Note(when {
                        ms == null -> "potrzebna pozycja z satelitów"
                        !moving -> "stoisz w miejscu"
                        fix!!.hasBearing() -> "jedziesz na ${Fmt.compass(fix.bearing.toDouble()).second}"
                        else -> "w ruchu"
                    })
                }
            }
        }

        // ---------- kompas ----------
        Section("Kompas") {
            if (!live.hasCompass) Note("Ten telefon nie ma czujnika kompasu.")
            else CompassView(live.azimuth, live.declination(), live.compassUnreliable)
        }

        // ---------- mapa ----------
        Section("Mapa") {
            if (fix == null) Note("Mapa pokaże się, gdy będzie pozycja.")
            else {
                Box {
                    OsmMap(
                        points = listOf(MapPoint(fix.latitude, fix.longitude, "Tu jesteś")),
                        frameKey = recenter,
                        modifier = Modifier.fillMaxWidth().height(320.dp),
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton(onClick = { recenter++ }) { Text("Wyśrodkuj na mnie") }
                }
                Note("Mapa: OpenStreetMap. Potrzebuje internetu, raz obejrzane fragmenty zostają w pamięci.")
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Nie wygaszaj ekranu", style = MaterialTheme.typography.bodyLarge)
                Note("przydatne w aucie, gdy telefon jest w uchwycie")
            }
            Switch(checked = keepOn, onCheckedChange = {
                keepOn = it
                prefs.edit().putBoolean("keepOn", it).apply()
            })
        }
    }
}

@Composable
private fun CompassView(magnetic: Float?, declination: Float?, unreliable: Boolean) {
    val heading = magnetic?.let { ((it + (declination ?: 0f)) % 360 + 360) % 360 }
    val measurer = rememberTextMeasurer()
    val outline = MaterialTheme.colorScheme.outline
    val text = MaterialTheme.colorScheme.onSurface
    val accent = Color(0xFFD32F2F)
    val pointer = MaterialTheme.colorScheme.primary

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        Canvas(Modifier.size(150.dp)) {
            val r = size.minDimension / 2
            val c = Offset(size.width / 2, size.height / 2)
            drawCircle(outline, r - 2.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            // wskaźnik telefonu, stały u góry
            val p = Path().apply {
                moveTo(c.x, c.y - r - 2.dp.toPx() + 14.dp.toPx())
                lineTo(c.x - 7.dp.toPx(), c.y - r + 28.dp.toPx())
                lineTo(c.x + 7.dp.toPx(), c.y - r + 28.dp.toPx())
                close()
            }
            // tarcza obraca się tak, by N wskazywało północ
            rotate(-(heading ?: 0f), c) {
                for (i in 0 until 72) {
                    val a = Math.toRadians(i * 5.0 - 90)
                    val long = i % 18 == 0
                    val mid = i % 6 == 0
                    val inner = r - (if (long) 14 else if (mid) 10 else 6).dp.toPx()
                    drawLine(
                        if (i == 0) accent else outline,
                        Offset(c.x + (r - 3.dp.toPx()) * cos(a).toFloat(), c.y + (r - 3.dp.toPx()) * sin(a).toFloat()),
                        Offset(c.x + inner * cos(a).toFloat(), c.y + inner * sin(a).toFloat()),
                        strokeWidth = (if (long) 2.5f else 1.2f).dp.toPx(),
                    )
                }
                listOf("N" to 0, "E" to 90, "S" to 180, "W" to 270).forEach { (label, deg) ->
                    val a = Math.toRadians(deg - 90.0)
                    val d = r - 32.dp.toPx()
                    val layout = measurer.measure(label, TextStyle(
                        color = if (label == "N") accent else text, fontSize = 16.sp, fontWeight = FontWeight.Bold))
                    drawText(layout, topLeft = Offset(
                        c.x + d * cos(a).toFloat() - layout.size.width / 2f,
                        c.y + d * sin(a).toFloat() - layout.size.height / 2f,
                    ))
                }
            }
            drawPath(p, pointer)
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (heading == null) Text("…", fontSize = 30.sp)
            else {
                val (short, word) = Fmt.compass(heading.toDouble())
                Text("${heading.roundToInt()}° $short", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text("telefon patrzy na $word", style = MaterialTheme.typography.bodyMedium)
            }
            Note(if (declination != null) "północ geograficzna (poprawka ${Fmt.num(declination.toDouble(), 1)}° względem magnetycznej)"
                else "północ magnetyczna (bez pozycji nie da się poprawić na geograficzną)")
            Note("Trzymaj telefon poziomo, z dala od magnesów i metalu.")
            if (unreliable) Text("Kompas niedokładny: porusz telefonem kilka razy ósemką w powietrzu.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun share(ctx: Context, lat: Double, lon: Double) {
    val coords = "${Fmt.dec(lat)},${Fmt.dec(lon)}"
    val text = "Jestem tutaj: https://www.google.com/maps/search/?api=1&query=$coords\n($coords)"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    runCatching { ctx.startActivity(Intent.createChooser(send, "Udostępnij lokalizację").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun copy(ctx: Context, text: String) {
    ctx.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Współrzędne", text))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(ctx, "Skopiowano", Toast.LENGTH_SHORT).show()
}
