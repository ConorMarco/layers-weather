package dev.cmarco.weather.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.coroutines.resume

object DeviceLocation {
    private const val FRESH_MS = 60 * 60 * 1000L

    fun hasPermission(context: Context) = ContextCompat.checkSelfPermission(
        context, Manifest.permission.ACCESS_COARSE_LOCATION
    ) == PackageManager.PERMISSION_GRANTED

    /** Uses the platform LocationManager so the app works without Google Play Services. */
    @SuppressLint("MissingPermission")
    suspend fun current(context: Context): Location? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val enabled = lm.getProviders(true)

        val lastKnown = enabled.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (lastKnown != null && System.currentTimeMillis() - lastKnown.time < FRESH_MS) return lastKnown

        for (provider in listOf("fused", LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
            if (provider !in enabled) continue
            val fix = withTimeoutOrNull(10_000) {
                suspendCancellableCoroutine<Location?> { cont ->
                    val signal = CancellationSignal()
                    cont.invokeOnCancellation { signal.cancel() }
                    LocationManagerCompat.getCurrentLocation(
                        lm, provider, signal, ContextCompat.getMainExecutor(context)
                    ) { if (cont.isActive) cont.resume(it) }
                }
            }
            if (fix != null) return fix
        }
        return lastKnown
    }

    /** Best-effort place name; blocking, call off the main thread. */
    @Suppress("DEPRECATION")
    fun placeName(context: Context, lat: Double, lon: Double): String? = runCatching {
        if (!Geocoder.isPresent()) return null
        val results = Geocoder(context, Locale.getDefault()).getFromLocation(lat, lon, 10).orEmpty()
        val town = pickTown(results.map { GeocodedAddress(it.locality, it.featureName) })
        val a = results.firstOrNull { town != null && it.locality == town } ?: results.firstOrNull() ?: return null
        val city = town ?: a.subAdminArea ?: a.adminArea ?: return null
        placeLabel(city, a.adminArea?.takeIf { it != city }, a.countryCode)
    }.getOrNull()
}

/** The parts of a reverse-geocoder result [pickTown] looks at. */
data class GeocodedAddress(val locality: String?, val featureName: String?)

/**
 * Picks the town from reverse-geocoder results, nearest first. The nearest result can be a river
 * or landmark filed under the neighbouring town, so prefer the town-level result (its feature name
 * is the town itself), then the town most results are in, then the nearest.
 */
fun pickTown(results: List<GeocodedAddress>): String? {
    val towns = results.mapNotNull { it.locality }
    if (towns.isEmpty()) return null
    results.firstOrNull { it.locality != null && it.locality == it.featureName }?.let { return it.locality }
    val counts = towns.groupingBy { it }.eachCount()
    val most = counts.values.max()
    return towns.first { counts[it] == most }
}
