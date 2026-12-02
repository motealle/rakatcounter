package ir.rakatcounter.app

import kotlin.math.abs

internal class PoseCalibration(start: Long) {
    private val samples = linkedMapOf<CameraPose, List<ByteArray>>()
    private val stable = mutableListOf<ByteArray>()
    private var poseStart = start
    private var lastFrame = 0L
    val index get() = samples.size
    val pose get() = order.getOrNull(index)
    val complete get() = index == order.size
    fun remaining(now: Long) = ((poseStart + 3000L - now + 999) / 1000).coerceIn(0, 3)
    fun expired(now: Long) = !complete && now - poseStart >= 10_000
    fun frames() = samples.flatMap { (label, frames) -> frames.map { label to it } }

    fun offer(now: Long, luma: ByteArray) {
        val current = pose ?: return
        if (now < poseStart + 3000 || expired(now) || now - lastFrame < 100 ||
            luma.size != CameraReplay.width * CameraReplay.height) return
        if (now - lastFrame > 420) stable.clear()
        lastFrame = now
        val previous = stable.firstOrNull()
        if (previous != null && change(previous, luma) > 11) stable.clear()
        stable.add(luma.copyOf())
        if (stable.size >= 7) {
            samples[current] = listOf(stable[0], stable[3], stable[6])
            stable.clear()
            poseStart = now
        }
    }

    private fun change(a: ByteArray, b: ByteArray): Int {
        var total = 0
        for (i in a.indices step 4) total += abs((a[i].toInt() and 255) - (b[i].toInt() and 255))
        return total / (a.size / 4)
    }

    companion object {
        val legacyOrder = listOf(CameraPose.Stand, CameraPose.Bow, CameraPose.Sajda, CameraPose.Sit)
        val order = legacyOrder + CameraPose.Qunut
    }
}
