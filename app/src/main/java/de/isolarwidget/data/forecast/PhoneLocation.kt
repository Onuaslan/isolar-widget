package de.isolarwidget.data.forecast

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import de.isolarwidget.logic.SunForecast
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import kotlin.coroutines.resume

/** Ungefährer Standort vom Handy, sofort auf 2 Nachkommastellen (≈ 1 km) gerundet. Nur nach Tipp des Nutzers. */
object PhoneLocation {
    fun hasPermission(context: Context) =
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    @SuppressLint("MissingPermission")
    suspend fun coarse(context: Context): Pair<Double, Double>? {
        if (!hasPermission(context)) return null
        val lm = context.getSystemService(LocationManager::class.java) ?: return null
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { runCatching { lm.isProviderEnabled(it) }.getOrDefault(false) || it == LocationManager.PASSIVE_PROVIDER }
        var loc: Location? = providers.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
        if (loc == null && Build.VERSION.SDK_INT >= 30) {
            val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return null
            loc = withTimeoutOrNull(20_000) {
                suspendCancellableCoroutine { cont ->
                    lm.getCurrentLocation(provider, null, Executors.newSingleThreadExecutor()) { l -> if (cont.isActive) cont.resume(l) }
                }
            }
        }
        return loc?.let { SunForecast.round2(it.latitude) to SunForecast.round2(it.longitude) }
    }
}
