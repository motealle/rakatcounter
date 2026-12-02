package ir.rakatcounter.app

import kotlin.math.*

internal data class Utterance(val pcm: ByteArray, val started: Long, val ended: Long) {
    fun followedBy(next: Utterance): Utterance? {
        val gap = next.started - ended
        if (gap !in -180L..800L || next.ended - started > 8000 || next.ended <= ended) return null
        val bridge = ((gap.coerceAtLeast(0) * 32).toInt() and -2)
        val skip = ((-gap).coerceAtLeast(0) * 32).toInt().coerceAtMost(next.pcm.size)
        return Utterance(pcm + ByteArray(bridge) + next.pcm.copyOfRange(skip, next.pcm.size), started, next.ended)
    }
}

private const val recordingFrame = 320

internal fun trimRecording(pcm: ShortArray, size: Int = pcm.size): ShortArray? {
    val count = size.coerceIn(0, pcm.size) / recordingFrame
    if (count < 10) return null
    val levels = DoubleArray(count) { frame ->
        var power = 0.0
        for (i in frame * recordingFrame until (frame + 1) * recordingFrame) {
            val value = pcm[i] / 32768.0
            power += value * value
        }
        sqrt(power / recordingFrame)
    }
    val sorted = levels.sorted()
    val peak = sorted[(count - 1) * 95 / 100]
    if (peak < .0012) return null
    val threshold = maxOf(.0008, sorted[count / 5] * 1.65, peak * .085).coerceAtMost(peak * .5)
    val first = levels.indexOfFirst { it >= threshold }
    val last = levels.indexOfLast { it >= threshold }
    if (first < 0 || last - first < 8 || levels.count { it >= threshold } < 7) return null
    val left = (first - 2).coerceAtLeast(0) * recordingFrame
    val right = ((last + 3) * recordingFrame).coerceAtMost(size)
    return pcm.copyOfRange(left, right).takeIf { it.size >= 3200 }
}

/** Compact log-mel cepstral features and duration-tolerant matching for local PCM samples. */
internal object AudioPattern {
    private const val fft = 512
    private const val stride = 320
    private const val bands = 20
    private const val coefficients = 12
    private val window = DoubleArray(stride) { .5 - .5 * cos(2 * PI * it / (stride - 1)) }
    private val cosine = Array(coefficients) { k -> DoubleArray(bands) { i -> cos(PI * (k + 1) * (i + .5) / bands) } }
    private val twiddles = Array(fft / 2) { i -> cos(-2 * PI * i / fft) to sin(-2 * PI * i / fft) }

    private fun mel(hz: Double) = 2595 * log10(1 + hz / 700)
    private val filters = Array(bands) { band ->
        val low = mel(160.0)
        val spacing = (mel(4300.0) - low) / (bands + 1)
        val left = low + band * spacing
        FloatArray(fft / 2) { i ->
            val position = (mel(i * 16000.0 / fft) - left) / spacing
            (1 - abs(position - 1)).coerceAtLeast(0.0).toFloat()
        }
    }

    fun features(pcm: ShortArray): List<DoubleArray> {
        val frames = pcm.size / stride
        if (frames < 9) return emptyList()
        val levels = DoubleArray(frames) { i ->
            var sum = 0.0
            for (j in 0 until stride) {
                val x = pcm[i * stride + j] / 32768.0
                sum += x * x
            }
            sqrt(sum / stride)
        }
        val peak = levels.max()
        if (peak < .0012) return emptyList()
        val lower = levels.sorted()[frames / 5]
        val cutoff = maxOf(peak * .075, lower * 1.65, .0010).coerceAtMost(peak * .40)
        val start = levels.indexOfFirst { it >= cutoff }
        val end = levels.indexOfLast { it >= cutoff }
        if (start < 0 || end - start < 8) return emptyList()
        val spectra = (start..end).map { frame(pcm, it * stride) }
        return spectra.mapIndexed { i, current ->
            val previous = spectra[(i - 1).coerceAtLeast(0)]
            val next = spectra[(i + 1).coerceAtMost(spectra.lastIndex)]
            DoubleArray(coefficients * 2) { j ->
                if (j < coefficients) current[j] else (next[j - coefficients] - previous[j - coefficients]) * .38
            }
        }
    }

    private fun frame(pcm: ShortArray, offset: Int): DoubleArray {
        val real = DoubleArray(fft)
        val imag = DoubleArray(fft)
        for (i in 0 until stride) {
            val current = pcm[offset + i] / 32768.0
            val previous = if (offset + i == 0) 0.0 else pcm[offset + i - 1] / 32768.0
            real[Integer.reverse(i) ushr 23] = (current - .94 * previous) * window[i]
        }
        var span = 2
        while (span <= fft) {
            val half = span / 2
            val increment = fft / span
            for (start in 0 until fft step span) for (j in 0 until half) {
                val l = start + j
                val r = l + half
                val (c, s) = twiddles[j * increment]
                val x = c * real[r] - s * imag[r]
                val y = c * imag[r] + s * real[r]
                real[r] = real[l] - x
                imag[r] = imag[l] - y
                real[l] += x
                imag[l] += y
            }
            span *= 2
        }
        val spectrum = DoubleArray(fft / 2) { real[it] * real[it] + imag[it] * imag[it] }
        val logEnergy = DoubleArray(bands) { b ->
            var sum = 0.0
            for (i in spectrum.indices) sum += spectrum[i] * filters[b][i]
            ln(sum + 1e-8)
        }
        return DoubleArray(coefficients) { k ->
            var sum = 0.0
            for (i in logEnergy.indices) sum += logEnergy[i] * cosine[k][i]
            (sum / bands).coerceIn(-4.0, 4.0)
        }
    }

    fun distance(a: List<DoubleArray>, b: List<DoubleArray>): Double {
        if (a.isEmpty() || b.isEmpty() || a.size.toDouble() / b.size !in .48..2.08) return Double.POSITIVE_INFINITY
        var previous = DoubleArray(b.size + 1) { Double.POSITIVE_INFINITY }
        previous[0] = 0.0
        for ((i, left) in a.withIndex()) {
            val current = DoubleArray(b.size + 1) { Double.POSITIVE_INFINITY }
            val center = i * b.size / a.size
            val radius = maxOf(5, b.size / 3)
            for (j in maxOf(0, center - radius)..minOf(b.lastIndex, center + radius)) {
                val right = b[j]
                var squared = 0.0
                for (d in left.indices) {
                    val delta = left[d] - right[d]
                    squared += delta * delta
                }
                current[j + 1] = sqrt(squared / left.size) + minOf(previous[j], previous[j + 1] + .02, current[j] + .02)
            }
            previous = current
        }
        return previous.last() / maxOf(a.size, b.size)
    }
}
