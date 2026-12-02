package ir.rakatcounter.app

import kotlin.math.abs
import kotlin.math.sqrt

/** Spatial edge histograms with local luminance and bounded alignment for a fixed camera. */
internal class ImagePattern(samples: List<Pair<CameraPose, ByteArray>>, val calibrated: Boolean = false) {
    private val templates = samples.mapNotNull { (pose, luma) ->
        describe(luma, 0, 0, calibrated)?.let { pose to it }
    }

    fun match(luma: ByteArray): CameraPose? {
        if (templates.isEmpty()) return null
        fun rank(offsets: List<Pair<Int, Int>>): Pair<CameraPose, Float>? {
            val views = offsets.mapNotNull { (x, y) ->
                describe(luma, x, y, calibrated)?.let { it to ((abs(x) + abs(y)) * .0018f) }
            }
            if (views.isEmpty()) return null
            val ranked = templates.groupBy({ it.first }) { (_, sample) ->
                views.minOf { (view, penalty) -> distance(view, sample) + penalty }
            }.map { (pose, scores) ->
                val nearest = scores.min()
                val agreement = scores.count { it <= nearest + .075f }
                pose to (nearest - if (agreement >= 2) .018f else 0f)
            }.sortedBy { it.second }
            val best = ranked.first()
            val margin = (ranked.getOrNull(1)?.second ?: 1f) - best.second
            val limit = if (templates.count { it.first == best.first } >= 2) .34f else .24f
            return best.takeIf { best.second <= limit && margin >= (if (calibrated) .055f else .075f) }
        }
        return (rank(shifts) ?: rank(shifts + diagonals))?.first
    }

    companion object {
        private val shifts = listOf(0 to 0, -4 to 0, 4 to 0, 0 to -4, 0 to 4)
        private val diagonals = listOf(-4 to -4, -4 to 4, 4 to -4, 4 to 4)
        private const val cells = 36
        private const val bins = 4

        private data class Descriptor(val levels: FloatArray, val edges: FloatArray, val mean: Float, val contrast: Float)

        private fun describe(luma: ByteArray, dx: Int, dy: Int, allowFlat: Boolean): Descriptor? {
            val w = CameraReplay.width
            val h = CameraReplay.height
            if (luma.size != w * h) return null
            val moments = FloatArray(cells)
            val weights = IntArray(cells)
            val edges = FloatArray(cells * bins)
            fun gray(i: Int) = luma[i].toInt() and 255
            var sum = 0f
            var energy = 0f
            var count = 0
            for (y in 5 until h - 5) for (x in 5 until w - 5) {
                val index = (y + dy) * w + x + dx
                val value = gray(index)
                val cell = (y * 6 / h) * 6 + x * 6 / w
                val gx = gray(index + 1) - gray(index - 1)
                val gy = gray(index + w) - gray(index - w)
                val ax = abs(gx)
                val ay = abs(gy)
                val bin = when {
                    ax >= ay * 2 -> 0
                    ay >= ax * 2 -> 1
                    (gx > 0) == (gy > 0) -> 2
                    else -> 3
                }
                edges[cell * bins + bin] += (ax + ay).toFloat()
                moments[cell] += value.toFloat()
                weights[cell]++
                sum += value
                energy += value * value
                count++
            }
            val mean = sum / count
            val contrast = sqrt((energy / count - mean * mean).coerceAtLeast(0f))
            // A featureless or covered view cannot be identified by a stored silhouette alone.
            if (contrast < 8f && !allowFlat) return null
            for (cell in 0 until cells) {
                moments[cell] = (moments[cell] / weights[cell] - mean) / contrast.coerceAtLeast(18f)
                for (i in cell * bins until (cell + 1) * bins)
                    edges[i] = sqrt(edges[i] / weights[cell] / contrast.coerceAtLeast(18f))
            }
            return Descriptor(moments, edges, mean, contrast)
        }

        private fun distance(a: Descriptor, b: Descriptor): Float {
            var levels = 0f
            var edges = 0f
            for (i in a.levels.indices) levels += abs(a.levels[i] - b.levels[i])
            for (i in a.edges.indices) edges += abs(a.edges[i] - b.edges[i])
            val darkMismatch = if ((a.mean < 85f) != (b.mean < 85f) &&
                abs(a.mean - b.mean) > 65f) .22f else 0f
            return .61f * levels / cells + .39f * edges / (cells * bins) + darkMismatch +
                if (minOf(a.contrast, b.contrast) < 8f || a.mean < 67f && b.mean < 67f) abs(a.mean - b.mean) / 130f else 0f
        }
    }
}
