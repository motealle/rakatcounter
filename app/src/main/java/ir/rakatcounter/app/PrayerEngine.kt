package ir.rakatcounter.app

import kotlin.math.acos
import kotlin.math.sqrt

enum class Pose(val title: String) {
    Standing("قیام"), Bowing("رکوع"), Seated("نشستن"), Prostrating("سجده")
}

data class Motion(val x: Float, val y: Float, val z: Float) {
    fun angle(other: Motion): Float {
        val norm = sqrt((x * x + y * y + z * z) *
            (other.x * other.x + other.y * other.y + other.z * other.z))
        if (norm < 1f) return 180f
        return Math.toDegrees(acos(((x * other.x + y * other.y + z * other.z) / norm)
            .coerceIn(-1f, 1f)).toDouble()).toFloat()
    }
}

class PrayerEngine(private val calibration: Map<Pose, Motion>, private val target: Int) {
    private val order = listOf(Pose.Standing, Pose.Bowing, Pose.Standing,
        Pose.Prostrating, Pose.Seated, Pose.Prostrating)
    private var step = 0
    private var since = 0L
    private var released = true
    private var previousPose: Pose? = null
    var completed = 0
        private set
    val finished get() = completed == target
    val next get() = order[step]

    fun accept(motion: Motion, rotation: Float, time: Long): Pose? {
        if (finished) return null
        val distances = calibration.map { (pose, reference) -> pose to motion.angle(reference) }
            .sortedBy { it.second }
        val best = distances.firstOrNull()
        val runnerUp = distances.getOrNull(1)
        val reliable = best != null && best.second <= 24f &&
            (runnerUp == null || runnerUp.second - best.second >= 9f)
        val observed = best?.first?.takeIf { reliable }
        if (observed != previousPose) released = true
        if (observed != next || rotation > 0.58f || !released) {
            since = 0
            return null
        }
        if (since == 0L) since = time
        if (time - since < 550) return null
        val matched = next
        previousPose = matched
        released = false
        since = 0
        step++
        if (step == order.size) {
            completed++
            step = 0
        }
        return matched
    }
}
