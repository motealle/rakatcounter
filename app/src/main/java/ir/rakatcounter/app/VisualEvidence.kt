package ir.rakatcounter.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

internal data class VisualCue(val at: Long, val motion: Float, val lightChange: Float, val usable: Boolean) {
    fun supports(stage: Int): Boolean {
        if (!usable || motion < .17f) return false
        return when (stage) {
            3, 5 -> lightChange <= -.095f || motion >= .38f
            0, 4 -> lightChange >= .085f || motion >= .38f
            else -> motion >= .24f
        }
    }
}

/** Temporal shape change, with a separate center-to-edge exposure comparison. */
internal class VisualEvidence {
    private var reference: ByteArray? = null
    private var emaMotion = 0f
    private var referenceShade = 0f
    private var last = 0L
    fun observe(at: Long, pixels: ByteArray, width: Int, height: Int): VisualCue {
        val n = pixels.size
        val mean = mean(pixels)
        var middleSum = 0
        var middleCount = 0
        var power = 0f
        for (y in 0 until height) for (x in 0 until width) {
            val value = pixels[y * width + x].toInt() and 255
            if (x in width / 4 until width * 3 / 4 && y in height / 4 until height * 3 / 4) {
                middleSum += value
                middleCount++
            }
            power += (value - mean) * (value - mean)
        }
        val deviation = sqrt(power / n)
        val shade = (middleSum.toFloat() / middleCount - mean) / max(mean, 25f)
        val previous = reference
        if (previous == null || at - last > 1300) {
            reference = pixels
            referenceShade = shade
            emaMotion = 0f
            last = at
            return VisualCue(at, 0f, 0f, false)
        }
        last = at
        val previousMean = mean(previous)
        val usable = max(mean, previousMean) >= 27f && minOf(mean, previousMean) <= 235f &&
            deviation >= 9f && mean >= 10f
        var difference = 0f
        for (i in pixels.indices) {
            val a = (pixels[i].toInt() and 255) - mean
            val b = (previous[i].toInt() and 255) - previousMean
            difference += abs(a - b)
        }
        val motion = (difference / (n * 67f)).coerceIn(0f, 1f)
        emaMotion = emaMotion * .54f + .46f * motion
        val lightChange = shade - referenceShade
        referenceShade = referenceShade * .76f + shade * .24f
        reference = pixels
        return VisualCue(at, max(emaMotion, motion * .82f), lightChange, usable)
    }

    private fun mean(bytes: ByteArray): Float {
        var sum = 0
        for (value in bytes) sum += value.toInt() and 255
        return sum.toFloat() / bytes.size
    }
}
