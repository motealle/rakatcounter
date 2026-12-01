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
        stage == 0 && rakat == 2 && target >= 3 -> "middle-seating"
        stage == 0 && rakat == 0 -> "opening"
        else -> "stage-$stage"
    }

    fun measured(stage: Int, rakat: Int, first: Map<FirstInterval, Long>): TimingWindow? {
        val duration = when {
            rakat == 0 && stage == 1 -> (first[FirstInterval.Hamd] ?: return null) +
                (first[FirstInterval.Tawhid] ?: return null)
            rakat == 1 && stage == 1 -> (first[FirstInterval.Hamd] ?: return null) +
                (first[FirstInterval.SecondSurah] ?: return null)
            rakat == 0 && stage in 2..5 -> first[FirstInterval.entries[stage]]
            rakat == 1 && stage == 0 -> (first[FirstInterval.SecondProstration] ?: return null) +
                (first[FirstInterval.Stand] ?: return null)
            else -> null
        } ?: return null
        // The last measured interval includes the second prostration and possibly a stopped-clock delay.
        // Standing geometry can corroborate an earlier rise. The timed fallback adds a separate grace period.
        val min = if (stage == 0) maxOf(1700L, (first[FirstInterval.SecondProstration] ?: 8420L) * 65 / 100) else duration * 72 / 100
        return TimingWindow(duration, min.coerceAtLeast(450), duration + maxOf(1500L, duration / 2))
    }

    fun window(stage: Int, rakat: Int, target: Int, learned: Map<String, Long>): TimingWindow {
        val key = key(stage, rakat, target)
        val prior = when (key) {
            "opening" -> TimingWindow(4200, 1200, 11000)
            "first-reading" -> TimingWindow(50000, 5400, 95000)
            "second-reading" -> TimingWindow(50000, 5400, 110000)
            "middle-seating" -> TimingWindow(19500, 4200, 40000)
            "stage-0" -> TimingWindow(5550, 1700, 14000)
            "stage-1" -> TimingWindow(18300, 4600, 47000)
            "stage-2" -> TimingWindow(4150, 1250, 10500)
            "stage-3" -> TimingWindow(3360, 750, 9000)
            "stage-4" -> TimingWindow(6910, 1550, 16000)
            else -> TimingWindow(2690, 700, 9500)
        }
        return prior.adjusted(learned[key])
    }
}
