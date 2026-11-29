package pl.drpatroleum.gdzie

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

fun satColor(type: Int): Color = when (type) {
    Fmt.GPS -> Color(0xFF1E88E5)
    Fmt.GALILEO -> Color(0xFFF9A825)
    Fmt.GLONASS -> Color(0xFFE53935)
    Fmt.BEIDOU -> Color(0xFF43A047)
    Fmt.QZSS -> Color(0xFF00ACC1)
    Fmt.IRNSS -> Color(0xFFFB8C00)
    else -> Color(0xFF9E9E9E)
}

/** Jeden satelita (ten sam numer w tym samym systemie może nadawać na dwóch częstotliwościach). */
private data class Bird(val type: Int, val svid: Int, val cn0: Float, val elevation: Float, val azimuth: Float,
                        val used: Boolean, val bands: List<String>)

@Composable
fun SatsTab(live: Live) {
    val fine = Perms.fine(androidx.compose.ui.platform.LocalContext.current)
    val raw = live.sats
    val birds = raw.groupBy { it.type to it.svid }.map { (k, list) ->
        Bird(k.first, k.second, list.maxOf { it.cn0 }, list.first().elevation, list.first().azimuth,
            list.any { it.used }, list.mapNotNull { Fmt.gnssBand(it.freqHz) }.distinct())
    }.sortedWith(compareBy<Bird>({ !it.used }, { -it.cn0 }))
    val used = birds.count { it.used }
    val dual = raw.filter { Fmt.isSecondFrequency(it.freqHz) }.map { it.type to it.svid }.distinct().size
    val freqKnown = raw.any { it.freqHz != null }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!fine) {
            item { Note("Satelity widać tylko z dokładną lokalizacją. Nadaj apce uprawnienie do dokładnej lokalizacji.") }
        }
        item {
            Section("Podsumowanie") {
                Text("$used z ${birds.size}", fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                Text("satelitów używanych do pozycji z widocznych", style = MaterialTheme.typography.bodyMedium)
                Note(Fmt.usedWords(used) + ". Do policzenia pozycji potrzeba co najmniej 4 satelitów.")
                if (birds.isEmpty()) Note("Na razie nic nie widać. Satelity najlepiej łapać pod gołym niebem; w budynku lista bywa pusta.")
                InfoRow(
                    "Dwie częstotliwości",
                    when {
                        dual > 0 -> "tak, $dual satelitów także na L5/E5"
                        freqKnown -> "nie, tylko L1"
                        else -> "telefon tego nie podaje"
                    },
                    "Druga częstotliwość (L5) pozwala odfiltrować odbicia od budynków, więc pozycja jest dokładniejsza.",
                )
            }
        }
        item {
            Section("Systemy satelitarne") {
                val byType = birds.groupBy { it.type }.toList().sortedBy { Fmt.constellationOrder(it.first) }
                if (byType.isEmpty()) Note("brak danych")
                byType.forEach { (type, list) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).background(satColor(type), CircleShape))
                        Text(Fmt.constellation(type), Modifier.padding(start = 8.dp).weight(1f), style = MaterialTheme.typography.bodyMedium)
                        Text("${list.count { it.used }} / ${list.size}", style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                    }
                }
                Note("Liczby: używane / widoczne. Widoczne to satelity, których sygnał telefon słyszy, używane to te, z których liczy pozycję.")
            }
        }
        item {
            Section("Niebo nad Tobą") {
                SkyPlot(birds)
                Note("Środek koła to punkt nad Twoją głową, brzeg to horyzont, góra to północ. Pełna kropka to satelita używany do pozycji.")
            }
        }
        if (birds.isNotEmpty()) item {
            Section("Wszystkie satelity") {
                birds.forEachIndexed { i, b ->
                    if (i > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(10.dp).background(if (b.used) satColor(b.type) else satColor(b.type).copy(alpha = 0.3f), CircleShape))
                        Column(Modifier.padding(start = 10.dp).weight(1f)) {
                            Text("${Fmt.constellationShort(b.type)} nr ${b.svid}" + if (b.used) " · używany" else "",
                                style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            val dir = Fmt.compass(b.azimuth.toDouble()).first
                            val bands = if (b.bands.isNotEmpty()) " · " + b.bands.joinToString("+") else ""
                            Note("${b.elevation.roundToInt()}° nad horyzontem, kierunek $dir$bands")
                        }
                        Column(horizontalAlignment = Alignment.End, modifier = Modifier.width(110.dp)) {
                            Text("${b.cn0.roundToInt()} dB-Hz", style = MaterialTheme.typography.bodyMedium)
                            Note(Fmt.cn0(b.cn0))
                        }
                    }
                }
                Note("dB-Hz to siła sygnału z satelity: powyżej 40 bardzo mocny, 30–40 mocny, poniżej 20 ledwo słychać.")
            }
        }
    }
}

@Composable
private fun SkyPlot(birds: List<Bird>) {
    val measurer = rememberTextMeasurer()
    val line = MaterialTheme.colorScheme.outlineVariant
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(Modifier.fillMaxWidth().aspectRatio(1f).padding(8.dp)) {
        val r = size.minDimension / 2 - 14.dp.toPx()
        val c = Offset(size.width / 2, size.height / 2)
        listOf(1f, 2f / 3f, 1f / 3f).forEach { drawCircle(line, r * it, c, style = Stroke(1.dp.toPx())) }
        drawLine(line, Offset(c.x - r, c.y), Offset(c.x + r, c.y), 1.dp.toPx())
        drawLine(line, Offset(c.x, c.y - r), Offset(c.x, c.y + r), 1.dp.toPx())
        listOf("N" to Offset(0f, -1f), "E" to Offset(1f, 0f), "S" to Offset(0f, 1f), "W" to Offset(-1f, 0f)).forEach { (l, d) ->
            val lay = measurer.measure(l, TextStyle(color = text, fontSize = 12.sp, fontWeight = FontWeight.Bold))
            drawText(lay, topLeft = Offset(c.x + d.x * (r + 8.dp.toPx()) - lay.size.width / 2f,
                c.y + d.y * (r + 8.dp.toPx()) - lay.size.height / 2f))
        }
        birds.forEach { b ->
            val dist = r * (90f - b.elevation.coerceIn(0f, 90f)) / 90f
            val a = Math.toRadians(b.azimuth - 90.0)
            val p = Offset(c.x + dist * cos(a).toFloat(), c.y + dist * sin(a).toFloat())
            val col = satColor(b.type)
            if (b.used) drawCircle(col, 7.dp.toPx(), p)
            else drawCircle(col, 6.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }
    }
}
