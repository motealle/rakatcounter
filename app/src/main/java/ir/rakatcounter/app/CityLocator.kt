package ir.rakatcounter.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import androidx.core.location.LocationManagerCompat
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.round

internal class CityLocator(private val context: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var request: Any? = null
    private val signals = mutableListOf<CancellationSignal>()

    fun cancel() {
        request = null
        signals.forEach { it.cancel() }
        signals.clear()
        handler.removeCallbacksAndMessages(null)
    }

    @SuppressLint("MissingPermission")
    fun find(result: (PrayerCity?) -> Unit) {
        cancel()
        val manager = context.getSystemService(LocationManager::class.java)
        val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val approximate = context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED
        val providers = buildList {
            if (precise) add(LocationManager.GPS_PROVIDER)
            if (precise || approximate) add(LocationManager.NETWORK_PROVIDER)
            if (precise || approximate) add("fused")
        }.filter { runCatching { manager.isProviderEnabled(it) }.getOrDefault(false) }
        if (providers.isEmpty()) {
            result(null)
            return
        }
        val ticket = Any()
        request = ticket
        fun complete(city: PrayerCity?) {
            if (request !== ticket) return
            cancel()
            result(city)
        }
        var resolving = false
        var waiting = providers.size
        fun accept(location: Location?) {
            if (request !== ticket || resolving) return
            waiting--
            if (location == null) {
                if (waiting == 0) complete(null)
                return
            }
            resolving = true
            val latitude = round(location.latitude * 100) / 100
            val longitude = round(location.longitude * 100) / 100
            val unnamed = PrayerCity("موقعیت فعلی", latitude, longitude)
            handler.postDelayed({ complete(unnamed) }, 2200)
            thread(name = "prayer-city", isDaemon = true) {
                val name = cityName(latitude, longitude)
                handler.post { complete(name?.let { unnamed.copy(name = it) } ?: unnamed) }
            }
        }
        handler.postDelayed({ if (!resolving) complete(null) }, 15_000)
        for (provider in providers) {
            val signal = CancellationSignal()
            signals.add(signal)
            runCatching {
                LocationManagerCompat.getCurrentLocation(manager, provider, signal, androidx.core.content.ContextCompat.getMainExecutor(context), ::accept)
            }.onFailure { accept(null) }
        }
    }

    @Suppress("DEPRECATION")
    private fun cityName(latitude: Double, longitude: Double): String? =
        runCatching {
            Geocoder(context, Locale.forLanguageTag("fa")).getFromLocation(latitude, longitude, 1)
                ?.firstOrNull()?.let { it.locality ?: it.subAdminArea }
        }.getOrNull()
}
