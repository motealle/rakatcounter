package ir.rakatcounter.app

import kotlin.math.*

internal object QiblaGeometry {
    fun bearing(latitude: Double, longitude: Double): Double {
        val lat = Math.toRadians(latitude)
        val kaaba = Math.toRadians(21.422487)
        val diff = Math.toRadians(39.826206 - longitude)
        return normalize(Math.toDegrees(atan2(sin(diff), cos(lat) * tan(kaaba) - sin(lat) * cos(diff))))
    }

    fun normalize(degrees: Double): Double = (degrees % 360 + 360) % 360
    fun offset(first: Double, second: Double): Double = abs(normalize(first - second + 180) - 180)
}

internal class PlacementLogic {
    private var stableAt = -1L
    var flatAndStill = false
        private set

    fun observe(at: Long, vector: Motion?, motion: Float, percent: Int = 100, camera: Boolean = false): Boolean? {
        val norm = vector?.let { sqrt(it.x*it.x + it.y*it.y + it.z*it.z) } ?: 0f
        val flat = vector != null && norm in 7.8f..11.8f && (if (camera) vector.z / norm >= .75 else abs(vector.z) / norm >= .96)
        flatAndStill = flat && motion < .12f
        if (!flatAndStill) stableAt = -1L
        else if (stableAt < 0) stableAt = at
        // با دوربین، سطح ثابت در کمتر از دو ثانیه شناخته می‌شود؛ بدون دوربین همان احتیاط پیشین.
        val minAt = if (camera) 1300L else 3800L
        val minStable = if (camera) 650L else 1650L
        if (at >= minAt.atPace(percent) && stableAt >= 0 && at - stableAt >= minStable.atPace(percent)) return true
        if (at >= (if (camera) 4200L else 5600L).atPace(percent).coerceAtMost(if (camera) 4600L else 6200L)) return false
        return null
    }
}

internal class CloseSajda {
    private var baseline = .005f
    private var candidateAt = -1L
    private var lastLoud = -1L
    private var lastAt = 0L
    private var qualified = false

    fun observe(at: Long, expectedEnd: Boolean, aligned: Boolean, still: Boolean,
        level: Float, noise: Float, periodicity: Float): Boolean {
        if (at - lastAt > 250) reset()
        lastAt = at
        if (!expectedEnd || !aligned || !still) {
            reset()
            if (periodicity >= .53 && level > noise * 1.7)
                baseline = (baseline * .98f + level * .02f).coerceIn(.004f, .08f)
            return false
        }
        val close = periodicity >= .54f && level >= maxOf(.018f, noise * 3.8f, baseline * 1.9f)
        if (close) {
            if (candidateAt < 0 || lastLoud >= 0 && at - lastLoud > 300) candidateAt = at
            lastLoud = at
            if (at - candidateAt >= 180) qualified = true
            return false
        }
        if (lastLoud >= 0 && at - lastLoud >= 1000) reset()
        if (qualified && at - lastLoud >= 360 && level <= maxOf(.010f, noise * 1.8f)) {
            reset()
            return true
        }
        return false
    }

    private fun reset() { candidateAt = -1L; lastLoud = -1L; qualified = false }
}
