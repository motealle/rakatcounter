package ir.rakatcounter.app

import kotlin.math.abs
import kotlin.math.exp

internal data class TimingWindow(val mean: Long, val min: Long, val max: Long) {
    fun weight(dwell: Long): Float {
        val spread = if (dwell < mean) (mean - min) else (max - mean)
        return (.30 + .70 * exp(-abs(dwell - mean).toDouble() / spread.coerceAtLeast(1000))).toFloat()
    }

    fun adjusted(learned: Long?): TimingWindow {
        if (learned == null) return this
        val center = learned.coerceIn((mean * .65).toLong(), (mean * 1.45).toLong())
        return copy(mean = center, max = maxOf(max, center + 1500))
    }
}

internal object PrayerTiming {
    fun key(stage: Int, rakat: Int, target: Int): String = when {
        stage == 1 && rakat == 0 -> "first-reading"
        stage == 1 && rakat == 1 -> "second-reading"
        stage == 0 && rakat == 2 && target == 4 -> "middle-seating"
        stage == 0 && rakat == 0 -> "opening"
        else -> "stage-$stage"
    }

    fun window(stage: Int, rakat: Int, target: Int, learned: Map<String, Long>): TimingWindow {
        val key = key(stage, rakat, target)
        val prior = when (key) {
            "opening" -> TimingWindow(4200, 3100, 11000)
            "first-reading" -> TimingWindow(50000, 8500, 95000)
            "second-reading" -> TimingWindow(50000, 8500, 110000)
            "middle-seating" -> TimingWindow(19500, 6500, 40000)
            "stage-0" -> TimingWindow(5550, 1700, 14000)
            "stage-1" -> TimingWindow(18300, 6500, 47000)
            "stage-2" -> TimingWindow(4150, 1850, 10500)
            "stage-3" -> TimingWindow(3360, 1250, 9000)
            "stage-4" -> TimingWindow(6910, 2400, 16000)
            else -> TimingWindow(2690, 1000, 9500)
        }
        return prior.adjusted(learned[key])
    }
}
