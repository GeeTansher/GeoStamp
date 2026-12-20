package app.geostamp.location

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.geostamp.editor.Point
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

fun Context.hasPermission(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

suspend fun Context.currentPoint(): Point? = withTimeoutOrNull(18_000) {
    val manager = getSystemService(LocationManager::class.java) ?: return@withTimeoutOrNull null
    val precise = hasPermission(ACCESS_FINE_LOCATION)
    if (!precise && !hasPermission(ACCESS_COARSE_LOCATION)) return@withTimeoutOrNull null
    if (!LocationManagerCompat.isLocationEnabled(manager)) return@withTimeoutOrNull null
    val providers = buildList {
        if (precise) add(LocationManager.GPS_PROVIDER)
        add(LocationManager.NETWORK_PROVIDER)
    }.filter { manager.isProviderEnabled(it) }
    if (providers.isEmpty()) return@withTimeoutOrNull null
    val fix = suspendCancellableCoroutine<Location?> { result ->
        val signals = providers.map { CancellationSignal() }
        result.invokeOnCancellation { signals.forEach { it.cancel() } }
        var remaining = providers.size
        fun received(location: Location?) {
            if (!result.isActive) return
            remaining--
            val fresh = location?.takeIf { SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos in 0..60_000_000_000L }
            if (fresh != null || remaining == 0) {
                result.resume(fresh)
                signals.forEach { it.cancel() }
            }
        }
        for ((index, provider) in providers.withIndex()) {
            if (!result.isActive) break
            try {
                LocationManagerCompat.getCurrentLocation(manager, provider, signals[index], ContextCompat.getMainExecutor(this@currentPoint), ::received)
            } catch (_: SecurityException) {
                received(null)
            } catch (_: IllegalArgumentException) {
                received(null)
            }
        }
    } ?: return@withTimeoutOrNull null
    Point("%.6f".format(Locale.ROOT, fix.latitude), "%.6f".format(Locale.ROOT, fix.longitude))
}
