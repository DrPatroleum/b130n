package pl.drpatroleum.pogoda

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Przybliżona lokalizacja telefonu (sieć komórkowa / Wi-Fi), bez Google Play Services. */
object Locator {
    fun hasForeground(ctx: Context) =
        ctx.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun hasBackground(ctx: Context) = hasForeground(ctx) && (Build.VERSION.SDK_INT < 29 ||
        ctx.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED)

    /** Najświeższa zapamiętana przez system lokalizacja, a gdy jej brak (Android 11+), jednorazowy odczyt z sieci. */
    fun locate(ctx: Context, allowFresh: Boolean): Location? {
        if (!hasForeground(ctx)) return null
        val lm = ctx.getSystemService(LocationManager::class.java) ?: return null
        val last = runCatching {
            lm.getProviders(true).mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
                .maxByOrNull { it.time }
        }.getOrNull()
        val fresh = last != null && System.currentTimeMillis() - last.time < 30 * 60 * 1000
        if (fresh || !allowFresh || Build.VERSION.SDK_INT < 30) return last
        val provider = if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER
            else if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) LocationManager.GPS_PROVIDER else return last
        var result: Location? = null
        val latch = CountDownLatch(1)
        runCatching {
            lm.getCurrentLocation(provider, CancellationSignal(), ctx.mainExecutor) { loc ->
                result = loc
                latch.countDown()
            }
            latch.await(15, TimeUnit.SECONDS)
        }
        return result ?: last
    }

    /** Odczytuje lokalizację i zapisuje ją, jeśli się udało. Zwraca true, gdy jest świeża pozycja. */
    fun update(ctx: Context, allowFresh: Boolean): Boolean {
        val loc = runCatching { locate(ctx, allowFresh) }.getOrNull() ?: return false
        val p = Prefs(ctx)
        p.lat = loc.latitude
        p.lon = loc.longitude
        p.locAt = System.currentTimeMillis()
        return true
    }
}
