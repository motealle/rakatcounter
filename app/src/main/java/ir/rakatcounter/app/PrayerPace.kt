package ir.rakatcounter.app

import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal data class PaceSetting(val percent: Int = 100, val automatic: Boolean = true) {
    fun bounded() = copy(percent = percent.coerceIn(75, 200))
}

internal fun Long.atPace(percent: Int): Long =
    (toDouble() * 100 / percent.coerceIn(75, 200)).roundToLong()

internal fun paceText(percent: Int): String =
    if (percent % 100 == 0) "${percent / 100}×"
    else "${percent / 100}٫${(percent % 100).toString().padStart(2, '0').trimEnd('0')}×"

internal class PrayerPace(initial: PaceSetting, private val adaptToCamera: Boolean = false) {
    private var setting = initial.bounded()
    private val samples = ArrayDeque<Pair<Int, Double>>()

    val automatic get() = setting.automatic || adaptToCamera
    var percent = setting.percent
        private set

    fun set(value: PaceSetting) {
        setting = value.bounded()
        reset()
    }

    fun reset() {
        samples.clear()
        percent = setting.percent
    }

    fun observe(phase: Int, baseline: Long, elapsed: Long) {
        if (!automatic || elapsed <= 0) return
        val ratio = baseline.toDouble() / elapsed
        if (ratio !in .65..2.35) return
        if (samples.size == 6) samples.removeFirst()
        samples.addLast(phase to ratio)
        val compatible = samples.reversed().distinctBy { it.first }
            .map { it.second }.filter { it / ratio in .80..1.25 }.sorted()
        if (compatible.size < 2) return
        val middle = (compatible[(compatible.size - 1) / 2] + compatible[compatible.size / 2]) / 2
        val estimate = ((middle * 20).roundToInt() * 5).coerceIn(75, 200)
        if (kotlin.math.abs(estimate - percent) >= 5) percent = estimate
    }
}
