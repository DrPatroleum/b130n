package pl.drpatroleum.gdzie

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.location.altitude.AltitudeConverter
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.annotation.RequiresApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

data class Sat(
    val type: Int,
    val svid: Int,
    val cn0: Float,
    val elevation: Float,
    val azimuth: Float,
    val used: Boolean,
    val freqHz: Float?,
)

object Perms {
    fun granted(ctx: Context, p: String) = ctx.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun fine(ctx: Context) = granted(ctx, Manifest.permission.ACCESS_FINE_LOCATION)
    fun any(ctx: Context) = fine(ctx) || granted(ctx, Manifest.permission.ACCESS_COARSE_LOCATION)
}

/** Na żywo: pozycja (GPS + sieć), satelity i kompas. Działa, gdy apka jest na ekranie. */
class Live(private val ctx: Context) {
    var fix by mutableStateOf<Location?>(null)
        private set
    var mslAltitude by mutableStateOf<Double?>(null)
        private set
    var mslApprox by mutableStateOf(true)
        private set
    var sats by mutableStateOf<List<Sat>>(emptyList())
        private set
    var azimuth by mutableStateOf<Float?>(null)
        private set
    var compassUnreliable by mutableStateOf(false)
        private set
    var hasCompass by mutableStateOf(true)
        private set

    private val lm = ctx.getSystemService(LocationManager::class.java)
    private val sm = ctx.getSystemService(SensorManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val scope = MainScope()
    private var running = false
    private var lastGps = 0L
    private var converting = false

    val locationEnabled: Boolean
        get() = lm != null && (if (Build.VERSION.SDK_INT >= 28) lm.isLocationEnabled
            else lm.isProviderEnabled(LocationManager.GPS_PROVIDER) || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))

    /** Wiek pozycji w sekundach. */
    fun ageSeconds(l: Location): Long = (SystemClock.elapsedRealtimeNanos() - l.elapsedRealtimeNanos) / 1_000_000_000L

    /** Odchylenie magnetyczne w miejscu, w którym jesteś (o ile północ magnetyczna różni się od geograficznej). */
    fun declination(): Float? = fix?.let {
        GeomagneticField(it.latitude.toFloat(), it.longitude.toFloat(), it.altitude.toFloat(), System.currentTimeMillis()).declination
    }

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) = onFix(location)
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val gnss = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            sats = (0 until status.satelliteCount).map { i ->
                Sat(
                    type = status.getConstellationType(i),
                    svid = status.getSvid(i),
                    cn0 = status.getCn0DbHz(i),
                    elevation = status.getElevationDegrees(i),
                    azimuth = status.getAzimuthDegrees(i),
                    used = status.usedInFix(i),
                    freqHz = if (status.hasCarrierFrequencyHz(i)) status.getCarrierFrequencyHz(i) else null,
                )
            }
        }

        override fun onStopped() {
            sats = emptyList()
        }
    }

    private val rot = FloatArray(9)
    private val ori = FloatArray(3)
    private var sx = 0.0
    private var sy = 0.0
    private var primed = false

    private val sensors = object : SensorEventListener {
        override fun onSensorChanged(e: SensorEvent) {
            if (e.sensor.type != Sensor.TYPE_ROTATION_VECTOR) return
            val v = if (e.values.size > 4) e.values.copyOf(4) else e.values
            SensorManager.getRotationMatrixFromVector(rot, v)
            SensorManager.getOrientation(rot, ori)
            val a = ori[0].toDouble()
            if (!primed) { sx = cos(a); sy = sin(a); primed = true }
            sx = sx * 0.85 + cos(a) * 0.15
            sy = sy * 0.85 + sin(a) * 0.15
            azimuth = ((Math.toDegrees(atan2(sy, sx)) + 360) % 360).toFloat()
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
            if (sensor.type == Sensor.TYPE_MAGNETIC_FIELD) {
                compassUnreliable = accuracy <= SensorManager.SENSOR_STATUS_ACCURACY_LOW
            }
        }
    }

    private fun onFix(l: Location) {
        val now = SystemClock.elapsedRealtime()
        if (l.provider == LocationManager.GPS_PROVIDER) lastGps = now
        else if (now - lastGps < 10_000 && fix?.provider == LocationManager.GPS_PROVIDER) return
        fix = l
        when {
            Build.VERSION.SDK_INT >= 34 && hasMsl(l) -> { mslAltitude = mslOf(l); mslApprox = false }
            Build.VERSION.SDK_INT >= 34 && l.hasAltitude() -> convert(l)
            l.hasAltitude() -> { mslAltitude = l.altitude - Fmt.GEOID_PL; mslApprox = true }
            l.provider == LocationManager.GPS_PROVIDER -> mslAltitude = null
        }
    }

    @RequiresApi(34)
    private fun hasMsl(l: Location) = l.hasMslAltitude()

    @RequiresApi(34)
    private fun mslOf(l: Location) = l.mslAltitudeMeters

    /** Android 14+: dokładna wysokość n.p.m. z modelu geoidy wbudowanego w system. */
    @RequiresApi(34)
    private fun convert(l: Location) {
        if (converting) return
        converting = true
        scope.launch {
            val copy = Location(l)
            val ok = withContext(Dispatchers.IO) {
                runCatching { AltitudeConverter().addMslAltitudeToLocation(ctx, copy); copy.hasMslAltitude() }.getOrDefault(false)
            }
            if (ok) { mslAltitude = copy.mslAltitudeMeters; mslApprox = false }
            else { mslAltitude = l.altitude - Fmt.GEOID_PL; mslApprox = true }
            converting = false
        }
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        val s = sm
        if (s != null) {
            val rv = s.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
            hasCompass = rv != null
            rv?.let { s.registerListener(sensors, it, SensorManager.SENSOR_DELAY_UI) }
            s.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)?.let { s.registerListener(sensors, it, SensorManager.SENSOR_DELAY_NORMAL) }
        } else hasCompass = false

        val m = lm ?: return
        if (!Perms.any(ctx)) return
        runCatching {
            m.getProviders(true).mapNotNull { p -> runCatching { m.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.elapsedRealtimeNanos }?.let { if (fix == null) onFix(it) }
        }
        if (Perms.fine(ctx)) runCatching {
            m.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, listener, Looper.getMainLooper())
        }
        runCatching {
            if (m.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                m.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 5000L, 0f, listener, Looper.getMainLooper())
        }
        if (Perms.fine(ctx)) runCatching {
            if (Build.VERSION.SDK_INT >= 30) m.registerGnssStatusCallback(ctx.mainExecutor, gnss)
            else @Suppress("DEPRECATION") m.registerGnssStatusCallback(gnss, main)
        }
    }

    fun stop() {
        if (!running) return
        running = false
        sm?.unregisterListener(sensors)
        lm?.let {
            runCatching { it.removeUpdates(listener) }
            runCatching { it.unregisterGnssStatusCallback(gnss) }
        }
    }

    fun restart() {
        stop()
        start()
    }
}
