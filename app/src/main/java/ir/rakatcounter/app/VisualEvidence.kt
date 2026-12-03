package ir.rakatcounter.app

import kotlin.math.abs

internal enum class CameraPose(val title: String) {
    Takbir("دست‌ها بالا"), Stand("قیام"), Bow("رکوع"), Qunut("قنوت"), Sajda("سجده"), Sit("نشستن");

    companion object {
        fun fromStage(stage: Int): CameraPose = when (stage) {
            1 -> Bow
            3, 5 -> Sajda
            4, 6 -> Sit
            7 -> Qunut
            else -> Stand
        }
    }
}

internal data class VisualCue(
    val at: Long, val motion: Float, val lightChange: Float, val usable: Boolean,
    val pose: CameraPose? = null, val confidence: Float = 0f, val stableFor: Long = 0L,
    val changedAt: Long = 0, val framing: Boolean = false,
    val model: String = ""
) {
    fun sees(target: CameraPose, threshold: Float = .80f) =
        usable && pose == target && confidence >= threshold && stableFor >= 420

    fun supports(stage: Int): Boolean = motion >= .17f && sees(CameraPose.fromStage(stage), .72f)
}

/** A floor-facing-up view, using a local ceiling level and the shape of the silhouette. */
internal class VisualEvidence(private val patterns: ImagePattern = ImagePattern(emptyList()),
    private val learned: LearnedFloorModel? = null) {
    private data class Scene(val mean: Float, val ceiling: Int, val shape: FloatArray,
        val height: Float, val upperWidth: Float, val middleWidth: Float, val lowerWidth: Float,
        val shoulders: Float,
        val tipWidth: Float, val darkFraction: Float)
    private var prior: Scene? = null
    private var lastAt = 0L
    private var ceiling = 0f
    private var candidate: CameraPose? = null
    private var since = 0L
    private var lastStable: CameraPose? = null
    private var changedAt = 0L
    private var covered = false
    private var coverStarted = -10000L
    private var foregroundAt = -10000L

    fun observe(at: Long, pixels: ByteArray, width: Int, height: Int, nearVoice: Float? = null): VisualCue {
        val scene = describe(pixels, width, height)
        val before = prior?.takeIf { at - lastAt <= 550 }
        prior = scene
        lastAt = at
        if (before == null) {
            candidate = null
            lastStable = null
            covered = false
            coverStarted = -10000L
            foregroundAt = -10000L
        }
        val motion = before?.let { previous ->
            scene.shape.indices.map { abs(scene.shape[it] - previous.shape[it]) }.average().toFloat()
        } ?: 0f
        val brightness = before?.let { (scene.mean - it.mean) / 255f } ?: 0f
        val exposureShift = before != null && abs(scene.ceiling - before.ceiling) >= 30 && motion < .12f
        val brightEnough = scene.ceiling >= 95
        if (brightEnough) {
            ceiling = if (ceiling == 0f) scene.ceiling.toFloat() else
                if (scene.ceiling >= ceiling * .73f) ceiling * .985f + scene.ceiling * .015f else ceiling
        }
        val occluded = ceiling >= 105f && scene.mean < ceiling * .49f &&
            scene.ceiling < ceiling * .68f && scene.darkFraction >= .58f
        // A uniform blackout needs a preceding foreground sweep to count as occlusion.
        if (!occluded && !exposureShift && scene.middleWidth >= .45f && motion >= .13f) foregroundAt = at
        val approaching = at - foregroundAt in 0..1000
        if (occluded && !exposureShift && before != null && (approaching ||
                scene.ceiling >= 55 && motion >= .14f && before.ceiling >= ceiling * .73f)) coverStarted = at
        covered = occluded && (covered || at - coverStarted in 0..900)

        val matched = if ((!covered || patterns.calibrated) && motion <= .16f && width == CameraReplay.width &&
            height == CameraReplay.height) patterns.match(pixels) else null
        val personal = if (motion <= .16f && width == CameraReplay.width && height == CameraReplay.height)
            learned?.match(pixels, nearVoice, covered) else null
        val pose = when {
            motion > .18f -> null
            covered -> CameraPose.Sajda
            occluded -> null
            personal != null -> personal
            matched != null -> matched
            patterns.calibrated -> null
            !brightEnough -> null
            scene.height in .05f..0.15f && scene.lowerWidth in .09f..0.29f &&
                scene.middleWidth < .06f -> CameraPose.Sit
            scene.height in 0.10f..0.43f && scene.upperWidth < .12f &&
                scene.lowerWidth >= .15f -> CameraPose.Stand
            scene.height >= .76f && scene.upperWidth in 0.30f..0.55f &&
                scene.middleWidth in 0.55f..0.80f && scene.lowerWidth - scene.upperWidth >= .38f &&
                scene.shoulders - scene.tipWidth < .28f -> CameraPose.Qunut
            scene.height >= .73f && scene.middleWidth >= .80f &&
                scene.shoulders - scene.tipWidth >= .24f -> CameraPose.Bow
            else -> null
        }
        if (candidate != pose || motion > .16f && pose != CameraPose.Sajda) {
            candidate = pose
            since = at
        }
        val stable = if (pose == null) 0L else at - since
        if (pose != null && stable >= (if (patterns.calibrated) 360 else 420) && lastStable != pose) {
            lastStable = pose
            changedAt = since
        }
        return VisualCue(at, motion, brightness, pose != null, pose, if (pose == null) 0f else .88f,
            stable, changedAt, pose != null || brightEnough && scene.height > .07f, when {
                covered && pose != null -> "پوشش قاب پس از حرکت"
                pose != null && pose == personal -> "الگوی آموخته‌شده"
                pose != null && pose == matched && patterns.calibrated -> "نمونهٔ راهنما"
                pose != null && pose == matched -> "تطبیق نمونهٔ تصویری"
                pose != null -> "شکل و موقعیت در قاب"
                else -> "الگوی مشخصی پیدا نشد"
            })
    }

    private fun describe(pixels: ByteArray, width: Int, height: Int): Scene {
        val histogram = IntArray(256)
        var count = 0
        var total = 0
        for (y in 0 until height) for (x in 0 until width) {
            val dx = (x + .5f) / width - .5f
            val dy = (y + .5f) / height - .5f
            if (dx * dx + dy * dy > .46f * .46f) continue
            val v = pixels[y * width + x].toInt() and 255
            histogram[v]++
            total += v
            count++
        }
        var rank = count * 86 / 100
        val background = histogram.indices.firstOrNull { rank -= histogram[it]; rank <= 0 } ?: 255
        val threshold = background - (background * .15f).coerceIn(24f, 35f)
        val bins = FloatArray(25)
        val sizes = IntArray(25)
        val rows = FloatArray(20)
        val rowSizes = IntArray(20)
        for (y in height / 20 until height * 19 / 20) for (x in width / 7 until width * 6 / 7) {
            val row = y * 20 / height
            val cell = (y * 5 / height) * 5 + x * 5 / width
            val v = pixels[y * width + x].toInt() and 255
            sizes[cell]++
            rowSizes[row]++
            if (v <= threshold) {
                rows[row]++
                bins[cell]++
            }
        }
        for (i in rows.indices) rows[i] = rows[i] / rowSizes[i].coerceAtLeast(1)
        for (i in bins.indices) bins[i] = bins[i] / sizes[i].coerceAtLeast(1)
        val top = (2..17).firstOrNull { rows[it] >= .13f && rows[it + 1] >= .16f } ?: 19
        fun mean(from: Int, until: Int) = (from until until).map { rows[it] }.average().toFloat()
        val tip = mean(top, (top + 2).coerceAtMost(20))
        return Scene(total.toFloat() / count, background, bins, (19 - top) / 20f,
            mean(3, 7), mean(8, 13), mean(16, 19), mean(6, 9), tip,
            histogram.take(100).sum().toFloat() / count)
    }
}
