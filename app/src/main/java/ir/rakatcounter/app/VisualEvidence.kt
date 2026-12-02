package ir.rakatcounter.app

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

internal enum class CameraPose(val title: String) {
    Stand("قیام"), Bow("رکوع"), Qunut("قنوت"), Sajda("سجده"), Sit("نشستن");

    companion object {
        fun fromStage(stage: Int): CameraPose = when (stage) {
            1 -> Bow
            3, 5 -> Sajda
            4 -> Sit
            else -> Stand
        }
    }
}

internal data class VisualCue(
    val at: Long, val motion: Float, val lightChange: Float, val usable: Boolean,
    val pose: CameraPose? = null, val confidence: Float = 0f, val stableFor: Long = 0L,
    val changedAt: Long = 0, val framing: Boolean = false
) {
    fun sees(target: CameraPose, threshold: Float = .80f) =
        usable && pose == target && confidence >= threshold && stableFor >= 420

    fun supports(stage: Int): Boolean = usable && motion >= .17f && when (stage) {
        3, 5 -> (pose == CameraPose.Sajda && confidence >= .72f) || motion >= .38f
        0, 4 -> (pose == CameraPose.fromStage(stage) && confidence >= .72f) || motion >= .38f
        else -> motion >= .24f
    }
}

/** Contrast-normalized regional shape, scene history, and local pose references. */
internal class VisualEvidence {
    private data class Frame(val rawMean: Float, val contrast: Float, val shape: FloatArray,
        val shade: Float, val framing: Boolean, val contours: FloatArray)
    private data class Match(val pose: CameraPose?, val confidence: Float)
    private val templates = mutableMapOf<CameraPose, Frame>()
    private var requested: Pair<CameraPose, Long>? = null
    private var previous: Frame? = null
    private var changedAt = 0L
    private var quietSince = -1L
    private var last = 0L
    private var runningPose: CameraPose? = null
    private var poseSince = 0L

    fun expect(pose: CameraPose, at: Long) {
        requested = pose to at
    }

    fun observe(at: Long, pixels: ByteArray, width: Int, height: Int): VisualCue {
        val frame = describe(pixels, width, height)
        val before = previous
        previous = frame
        val continuous = before != null && at - last <= 500
        if (!continuous) {
            changedAt = 0
            quietSince = at
            runningPose = null
        }
        last = at
        val motion = before?.takeIf { continuous }?.let { difference(it, frame) } ?: 0f
        if (motion > .11f) {
            changedAt = at
            quietSince = -1
        } else if (quietSince < 0) quietSince = at
        val standing = templates[CameraPose.Stand]
        val usable = (frame.rawMean >= 25f && frame.rawMean <= 235f && frame.contrast >= 12f && frame.framing) ||
            (standing != null && changedAt > 0 && frame.rawMean >= 14f &&
                frame.contrast >= 10f && frame.rawMean < standing.rawMean * .64f)
        if (!usable) {
            runningPose = null
            return VisualCue(at, motion, 0f, false, framing = frame.framing)
        }

        requested?.let { (pose, since) ->
            if (at - since > 2600) requested = null
            else if (quietSince >= 0 && at - quietSince >= 420 &&
                (pose == CameraPose.Stand || changedAt >= since - 1200)) {
                if (pose == CameraPose.Stand || standing != null && difference(standing, frame) >= .12f) {
                    templates[pose] = frame
                }
                requested = null
            }
        }

        val anchor = templates[CameraPose.Stand]
        val shade = frame.shade - (anchor?.shade ?: before?.shade ?: frame.shade)
        val match = classify(frame, anchor, shade)
        if (match.pose != runningPose) {
            runningPose = match.pose
            poseSince = at
        }
        val stable = if (quietSince >= 0) (at - maxOf(quietSince, poseSince)).coerceAtLeast(0) else 0
        return VisualCue(at, motion, shade, true, match.pose, match.confidence, stable,
            changedAt, frame.framing)
    }

    private fun classify(frame: Frame, standing: Frame?, shade: Float): Match {
        val ranked = templates.map { (pose, reference) ->
            pose to (difference(reference, frame) + abs(reference.shade - frame.shade) * .28f)
        }.sortedBy { it.second }
        val first = ranked.firstOrNull()
        if (first != null && first.second < .14f &&
            (ranked.getOrNull(1)?.second ?: 1f) - first.second > .075f) {
            return Match(first.first, (.98f - first.second).coerceIn(0f, 1f))
        }
        if (standing == null) return Match(null, 0f)
        val regions = FloatArray(9)
        for (i in regions.indices) regions[i] = abs(frame.shape[i] - standing.shape[i]) / 95f
        val center = (regions[1] + regions[4] + regions[7]) / 3
        val upper = (regions[0] + regions[1] + regions[2]) / 3
        val lower = (regions[6] + regions[7] + regions[8]) / 3
        val left = (regions[0] + regions[3]) / 2
        val right = (regions[2] + regions[5]) / 2
        return when {
            shade < -.18f && center > .24f && frame.rawMean < standing.rawMean * .75f -> Match(CameraPose.Sajda, .85f)
            left > .29f && right > .29f && abs(left - right) < .22f && regions[7] < .24f &&
                abs(shade) < .13f && frame.rawMean > standing.rawMean * .8f -> Match(CameraPose.Qunut, .79f)
            upper > .43f && center > .30f && upper > lower * 1.36f && abs(shade) < .28f -> Match(CameraPose.Bow, .84f)
            lower > .42f && lower > upper * 1.44f && center > .24f -> Match(CameraPose.Sit, .83f)
            else -> Match(null, 0f)
        }
    }

    private fun difference(a: Frame, b: Frame): Float {
        val shape = a.shape.indices.sumOf { abs(a.shape[it] - b.shape[it]).toDouble() } / (a.shape.size * 92)
        val contour = a.contours.indices.sumOf { abs(a.contours[it] - b.contours[it]).toDouble() } / a.contours.size
        return (.85 * shape + .15 * contour).toFloat().coerceIn(0f, 1f)
    }

    private fun describe(pixels: ByteArray, width: Int, height: Int): Frame {
        val sums = IntArray(9)
        val counts = IntArray(9)
        val regionalEdges = IntArray(9)
        var total = 0L
        var energy = 0L
        var edges = 0
        var centerEdges = 0
        for (y in 0 until height) for (x in 0 until width) {
            val index = y * width + x
            val v = pixels[index].toInt() and 255
            total += v
            energy += v * v
            val bucket = (y * 3 / height) * 3 + x * 3 / width
            sums[bucket] += v
            counts[bucket]++
            val horizontal = x > 0 && abs(v - (pixels[index - 1].toInt() and 255)) > 21
            val vertical = y > 0 && abs(v - (pixels[index - width].toInt() and 255)) > 21
            if (horizontal || vertical) {
                edges++
                regionalEdges[bucket]++
                if (x in width / 4..width * 3 / 4 && y in height / 7..height * 6 / 7) centerEdges++
            }
        }
        val mean = total.toFloat() / pixels.size
        val contrast = sqrt((energy.toFloat() / pixels.size - mean * mean).coerceAtLeast(0f))
        val center = sums[4].toFloat() / counts[4]
        val shape = FloatArray(9) { (sums[it].toFloat() / counts[it] - mean) * (48f / max(contrast, 17f)) }
        val framing = centerEdges >= pixels.size * .012f && centerEdges >= edges * .23f
        val contours = FloatArray(9) { regionalEdges[it].toFloat() / counts[it] }
        return Frame(mean, contrast, shape, (center - mean) / max(mean, 26f), framing, contours)
    }
}
