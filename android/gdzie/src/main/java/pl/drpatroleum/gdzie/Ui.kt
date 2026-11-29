package pl.drpatroleum.gdzie

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import org.osmdroid.tileprovider.tilesource.TileSourceFactory
import org.osmdroid.util.BoundingBox
import org.osmdroid.util.GeoPoint
import org.osmdroid.views.CustomZoomButtonsController
import org.osmdroid.views.MapView
import org.osmdroid.views.overlay.CopyrightOverlay
import org.osmdroid.views.overlay.Marker

@Composable
fun Section(title: String, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    ElevatedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/** Wiersz „etykieta: wartość”, opcjonalnie z krótkim wyjaśnieniem pod spodem. */
@Composable
fun InfoRow(label: String, value: String, hint: String? = null) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Text(label, Modifier.width(130.dp), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
        if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun Warning(text: String, button: String? = null, onClick: () -> Unit = {}) {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            if (button != null) OutlinedButton(onClick = onClick) { Text(button) }
        }
    }
}

fun openLocationSettings(ctx: Context) {
    runCatching { ctx.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

fun openAppSettings(ctx: Context) {
    runCatching {
        ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

fun openInMaps(ctx: Context, lat: Double, lon: Double, label: String? = null) {
    val q = "${Fmt.dec(lat)},${Fmt.dec(lon)}" + (label?.let { "(${Uri.encode(it)})" } ?: "")
    runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("geo:${Fmt.dec(lat)},${Fmt.dec(lon)}?q=$q"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

data class MapPoint(val lat: Double, val lon: Double, val title: String, val mast: Boolean = false)

/**
 * Mapa OpenStreetMap (osmdroid, bez klucza API). Kadruje się przy pierwszym punkcie i przy zmianie [frameKey],
 * a potem tylko przesuwa znaczniki, żeby nie przeszkadzać w przewijaniu mapy palcem.
 */
@SuppressLint("ClickableViewAccessibility")
@Composable
fun OsmMap(points: List<MapPoint>, frameKey: Any?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val map = remember {
        MapView(ctx).apply {
            setTileSource(TileSourceFactory.MAPNIK)
            setMultiTouchControls(true)
            isTilesScaledToDpi = true
            zoomController.setVisibility(CustomZoomButtonsController.Visibility.SHOW_AND_FADEOUT)
            controller.setZoom(16.0)
            overlays.add(CopyrightOverlay(ctx))
            // mapa w przewijanej kolumnie: przeciąganie palcem ma przesuwać mapę, a nie ekran
            setOnTouchListener { v, _ -> v.parent?.requestDisallowInterceptTouchEvent(true); false }
        }
    }
    val framed = remember { arrayOfNulls<Any>(1) }
    val mastIcon = remember { ctx.getDrawable(R.drawable.ic_mast) }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> map.onResume()
                Lifecycle.Event.ON_PAUSE -> map.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        map.onResume()
        onDispose {
            lifecycle.removeObserver(obs)
            map.onPause()
            map.onDetach()
        }
    }

    AndroidView(factory = { map }, modifier = modifier) { mv ->
        mv.overlays.removeAll { it is Marker }
        points.forEach { p ->
            mv.overlays.add(Marker(mv).apply {
                position = GeoPoint(p.lat, p.lon)
                title = p.title
                if (p.mast && mastIcon != null) {
                    icon = mastIcon
                    setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER)
                } else setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM)
            })
        }
        val key = listOf(frameKey, points.size)
        if (points.isNotEmpty() && framed[0] != key) {
            framed[0] = key
            if (points.size == 1) {
                mv.controller.setCenter(GeoPoint(points[0].lat, points[0].lon))
            } else {
                val box = BoundingBox.fromGeoPointsSafe(points.map { GeoPoint(it.lat, it.lon) }).increaseByScale(1.6f)
                mv.post { runCatching { mv.zoomToBoundingBox(box, false, 60) } }
            }
        }
        mv.invalidate()
    }
}
