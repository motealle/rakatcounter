package ir.rakatcounter.app

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * شبیه‌سازی صحنهٔ «گوشی روی زمین، دوربین رو به سقف». داده‌ی واقعی نیست: فقط نشان می‌دهد منطق تشخیص
 * با تغییر نور سقف، رنگ لباس، اندازهٔ بدن و نویز سازگار می‌ماند و ماشین حالت با ترتیب نماز می‌خواند.
 */
class VisionSimulationTest {
    private data class Shape(val height: Float, val width: Float, val luma: Float, val full: Boolean = false)
    private class Seg(val pose: CameraPose, val from: Float, val to: Float)

    private val w = CameraReplay.width
    private val h = CameraReplay.height

    private fun timeline(): List<Seg> {
        var t = 0f
        fun seg(p: CameraPose, d: Float) = Seg(p, t, t + d).also { t += d }
        return listOf(
            seg(CameraPose.Stand, 9f), seg(CameraPose.Bow, 3.2f), seg(CameraPose.Stand, 2.2f),
            seg(CameraPose.Sajda, 4.5f), seg(CameraPose.Sit, 2.6f), seg(CameraPose.Sajda, 4.5f),
            seg(CameraPose.Stand, 9f), seg(CameraPose.Bow, 3.2f), seg(CameraPose.Stand, 2.2f),
            seg(CameraPose.Sajda, 4.5f), seg(CameraPose.Sit, 2.6f), seg(CameraPose.Sajda, 4.5f),
            seg(CameraPose.Sit, 12f))
    }

    private fun shapes(r: Random, sitLooksLikeStand: Boolean, brightnessForCloth: Float): Map<CameraPose, Shape> {
        val cloth = brightnessForCloth * (.25f + r.nextFloat() * .35f)
        val stand = Shape(.12f + r.nextFloat() * .18f, .30f + r.nextFloat() * .2f, cloth)
        return mapOf(
            CameraPose.Stand to stand,
            CameraPose.Bow to Shape(.45f + r.nextFloat() * .25f, .60f + r.nextFloat() * .3f, cloth),
            CameraPose.Sajda to Shape(1.3f, 1.6f, 8f + r.nextFloat() * 25f, true),
            CameraPose.Sit to if (sitLooksLikeStand) stand else Shape(.04f + r.nextFloat() * .08f, .25f + r.nextFloat() * .1f, cloth))
    }

    private fun lerp(a: Shape, b: Shape, f: Float) =
        Shape(a.height + (b.height - a.height) * f, a.width + (b.width - a.width) * f, a.luma + (b.luma - a.luma) * f, a.full || b.full)

    private fun shapeAt(t: Float, line: List<Seg>, map: Map<CameraPose, Shape>, blend: Float): Pair<Shape, CameraPose> {
        val i = line.indexOfFirst { t < it.to }.let { if (it < 0) line.lastIndex else it }
        val cur = line[i]
        val shape = map.getValue(cur.pose)
        val prev = line.getOrNull(i - 1)
        val next = line.getOrNull(i + 1)
        return when {
            prev != null && t - cur.from < blend / 2 -> lerp(map.getValue(prev.pose), shape, .5f + (t - cur.from) / blend)
            next != null && cur.to - t < blend / 2 -> lerp(shape, map.getValue(next.pose), .5f - (cur.to - t) / blend)
            else -> shape
        } to cur.pose
    }

    private fun frame(shape: Shape, ceiling: Float, r: Random, t: Float): ByteArray {
        val out = ByteArray(w * h)
        val sway = (kotlin.math.sin(t * 1.7f) * .02f)
        for (y in 0 until h) for (x in 0 until w) {
            val u = x / (w - 1f) - .5f
            val v = 1f - y / (h - 1f)
            var luma = ceiling * (1f - .28f * (u * u * 2f + (v - .5f) * (v - .5f)))
            val inside = if (shape.full) true else v < shape.height && abs(u - sway) < shape.width / 2 * (1f - .35f * v / shape.height)
            if (inside) luma = shape.luma + (if (shape.full) v * 10 else 0f)
            luma += (r.nextGaussian() * 3.5).toFloat()
            out[y * w + x] = luma.coerceIn(0f, 255f).toInt().toByte()
        }
        return out
    }

    private class Score(var ok: Int = 0, var total: Int = 0) { fun add(g: Boolean) { total++; if (g) ok++ }
        val pct get() = if (total == 0) 0 else ok * 100 / total }

    private fun run(seed: Long, sitLooksLikeStand: Boolean, brightness: Float, report: StringBuilder): Map<String, Score> {
        val r = Random(seed)
        val line = timeline()
        val map = shapes(r, sitLooksLikeStand, brightness)
        val vision = VisualEvidence()
        vision.exposureLocked = true
        val belief = PostureBelief()
        val scores = CameraPose.entries.filter { it != CameraPose.Takbir && it != CameraPose.Qunut }
            .associate { it.name to Score() } + ("belief" to Score())
        var t = 0f
        val end = line.last().to
        var lastCue: VisualCue? = null
        val stageOf = mapOf(CameraPose.Stand to listOf(0, 2), CameraPose.Bow to listOf(1), CameraPose.Sajda to listOf(3, 5), CameraPose.Sit to listOf(4))
        while (t < end) {
            val (shape, truth) = shapeAt(t, line, map, .8f)
            val seg = line.first { t < it.to || it === line.last() }
            val settled = t - seg.from > .9f && seg.to - t > .3f
            val cue = vision.observe((t * 1000).toLong() + 1000, frame(shape, brightness, r, t), w, h)
            lastCue = cue
            if (seed == 7L && brightness == 150f && !sitLooksLikeStand && (t * 8).toInt() % 4 == 0) report.append("t=%.1f %s -> %s cov=%.2f ext=%.2f stable=%d r=%s\n".format(t, truth, cue.pose, cue.coverage, cue.extent, cue.stableFor, cue.reason))
            val fused = belief.step((t * 1000).toLong() + 1000, if (!settled) .6f else .05f, cue)
            if (settled) {
                scores[truth.name]?.add(cue.pose == truth)
                if (t > 6f) {
                    val expected = stageOf.getValue(truth)
                    scores.getValue("belief").add(fused.stage in expected)
                }
            }
            t += .125f
        }
        report.append("seed=$seed sitLooksLikeStand=$sitLooksLikeStand ceiling=${brightness.toInt()}: ")
        scores.forEach { (k, v) -> report.append("$k=${v.pct}% ") }
        report.append("\n")
        return scores
    }

    @Test fun zeroSampleVisionAcrossRooms() {
        val report = StringBuilder()
        val totals = mutableMapOf<String, Score>()
        for (seed in 1L..24L) for (bright in listOf(95f, 150f, 215f)) {
            run(seed, false, bright, report).forEach { (k, v) ->
                totals.getOrPut(k) { Score() }.let { it.ok += v.ok; it.total += v.total }
            }
        }
        val harsh = mutableMapOf<String, Score>()
        for (seed in 1L..24L) run(seed, true, 150f, report).forEach { (k, v) ->
            harsh.getOrPut(k) { Score() }.let { it.ok += v.ok; it.total += v.total }
        }
        println("== تشخیص بدون نمونه (نشستن با شکل متمایز)")
        totals.forEach { (k, v) -> println("$k: ${v.pct}% از ${v.total} فریم") }
        println("== حالت سخت (نشستن شبیه قیام)")
        harsh.forEach { (k, v) -> println("$k: ${v.pct}% از ${v.total} فریم") }
        java.io.File("build/vision-sim.txt").also { it.parentFile?.mkdirs() }.writeText(report.toString())
        assertTrue("Sajda", totals.getValue("Sajda").pct >= 90)
        assertTrue("Bow", totals.getValue("Bow").pct >= 85)
        assertTrue("Stand", totals.getValue("Stand").pct >= 85)
    }

    /** نشستنِ واقعی: بدن کاملاً از قاب بیرون است (ماسک صفر). باید بی‌درنگ و با اطمینان بالا «نشستن» دیده شود. */
    @Test fun emptyFrameAfterSajdaIsSit() {
        val r = Random(3)
        val vision = VisualEvidence()
        vision.exposureLocked = true
        val belief = PostureBelief()
        val ceiling = 150f
        val stand = Shape(.14f, .35f, 40f)
        val sajda = Shape(1.3f, 1.6f, 15f, true)
        val none = Shape(0f, 0f, 0f)
        var t = 1000L
        var cue: VisualCue? = null
        fun feed(shape: Shape, ms: Long) {
            val end = t + ms
            while (t < end) { cue = vision.observe(t, frame(shape, ceiling, r, t / 1000f), w, h); belief.step(t, .05f, cue); t += 125 }
        }
        feed(stand, 9000); feed(sajda, 4500)
        feed(none, 2500)
        val sit = cue!!
        assertTrue("pose=${sit.pose} cover=${sit.coverage} luma=${sit.lumaRatio}", sit.pose == CameraPose.Sit)
        assertTrue("empty flag", sit.empty)
        assertTrue("conf=${sit.confidence}", sit.confidence >= .9f)
    }
}
