package ir.rakatcounter.app

import kotlin.math.exp

/** برآورد لحظه‌ای موضع نمازگزار؛ خروجی برای رابط و (در آینده) مکبّر بلوتوثی. */
internal data class PostureEstimate(
    val stage: Int, val confidence: Float, val runnerUp: Int, val runnerUpConfidence: Float,
    val sinceMs: Long, val sources: String
) {
    val name get() = stages[stage]
    val pose get() = CameraPose.fromStage(stage)
    /** مرز دو گزینهٔ برتر؛ هرچه بزرگ‌تر، تشخیص مطمئن‌تر. */
    val margin get() = confidence - runnerUpConfidence
}

/**
 * فیلتر پیش‌رو روی شش وضعیت چرخهٔ هر رکعت (همان `stages`).
 * هر منبع شاهد، فقط احتمال وضعیت‌ها را تغییر می‌دهد: تصویر دوربین و واژه‌های شنیده‌شده «شاهد مستقیم»اند،
 * حرکت گوشی و واژهٔ تکبیر نرخ «گذار» را بالا می‌برند، و مدت ماندن در وضعیت پیشین زمانی (دیرکرد) می‌دهد.
 * به‌خاطر جداسازی از `Fusion`، این لایه تصمیم شمارش را عوض نمی‌کند و فقط برآورد موازی و قابل مقایسه می‌دهد.
 */
internal class PostureBelief(private val speed: () -> Int = { 100 }) {
    /** شش وضعیت چرخه + یک وضعیت درونیِ «نشستن تشهد» که پس از سجدهٔ دوم می‌آید و در خروجی با «نشستن» یکی می‌شود. */
    private val n = stages.size + 1
    private val tashahhud = stages.size
    private val belief = DoubleArray(n) { if (it == 0) .70 else .05 }
    private var at = -1L
    private var best = 0
    private var bestSince = 0L
    private var takbirAt = -100_000L
    private var lastWordAt = -100_000L
    private var lastVisionAt = -100_000L
    private var lastMotion = 0f
    private var impactAt = -100_000L
    private var tasbihAt = -100_000L
    /** پایین‌ترین وضعیتی که تأیید قطعی شده؛ در همین چرخه به عقب برنمی‌گردیم. */
    private var floorStage = 0

    private fun mean(stage: Int): Long = when (stage) {
        0 -> 9000L; 1 -> 5000L; 2 -> 2500L; 3 -> 5000L; 4 -> 3500L; 5 -> 5000L; else -> 9000L
    }.atPace(speed())

    @Synchronized
    fun reset() {
        belief.indices.forEach { belief[it] = if (it == 0) .70 else .05 }
        at = -1L; best = 0; bestSince = 0L; takbirAt = -100_000L; lastWordAt = -100_000L; lastVisionAt = -100_000L
        impactAt = -100_000L; tasbihAt = -100_000L; floorStage = 0
    }

    /** ضربهٔ ناگهانیِ صدا (الله‌اکبر): گذار نزدیک است، ولی مقصد را نمی‌گوید. */
    @Synchronized
    fun impact(now: Long): PostureEstimate { impactAt = now; return estimate(now) }

    /** سه‌گانهٔ ذکر: اکنون در رکوع یا سجده‌ایم (نه قیام و نه برخاستن). */
    @Synchronized
    fun tasbih(now: Long): PostureEstimate {
        tasbihAt = now; lastWordAt = now
        val boost = DoubleArray(n) { 1.0 }
        mark(boost, setOf(1, 3, 5), 3.5)
        multiply(boost)
        return estimate(now)
    }

    /** گذر زمان؛ هر دور حلقهٔ جلسه یک بار با حرکت جاری و (اگر تازه بود) نشانهٔ دوربین صدا زده می‌شود. */
    @Synchronized
    fun step(now: Long, motion: Float, cue: VisualCue?): PostureEstimate {
        val dt = if (at < 0) 0L else (now - at).coerceIn(0L, 600L)
        at = now
        lastMotion = motion
        if (dt > 0) predict(now, dt / 1000.0, motion)
        if (cue != null && cue.usable && cue.pose != null && now - cue.at in 0..600 && cue.at != lastVisionAt) {
            lastVisionAt = cue.at
            applyVision(cue.pose, cue.confidence.coerceIn(.3f, .95f), cue.stableFor, cue.empty)
        }
        return estimate(now)
    }

    @Synchronized
    fun word(now: Long, word: PrayerWord): PostureEstimate {
        lastWordAt = now
        val boost = DoubleArray(n) { 1.0 }
        when (word) {
            PrayerWord.Takbir -> takbirAt = now
            PrayerWord.Bow -> mark(boost, setOf(1), 4.0)
            PrayerWord.Rise -> mark(boost, setOf(2), 5.0)
            PrayerWord.Prostration -> mark(boost, setOf(3, 5), 4.0)
            PrayerWord.Rising -> mark(boost, setOf(0), 3.0)
            PrayerWord.Recitation -> mark(boost, setOf(0), 2.0)
            PrayerWord.Qunut, PrayerWord.Salawat -> mark(boost, setOf(0, 2), 1.8)
            else -> Unit
        }
        multiply(boost)
        return estimate(now)
    }

    private fun mark(boost: DoubleArray, stages: Set<Int>, factor: Double) {
        for (i in boost.indices) boost[i] = if (i in stages) factor else .75
    }

    private fun predict(now: Long, seconds: Double, motion: Float) {
        val dwell = (now - bestSince).coerceAtLeast(0L).toDouble() / mean(best).coerceAtLeast(1L)
        var rate = when {
            dwell < .4 -> .04
            dwell < .8 -> .35
            dwell < 1.3 -> .9
            else -> 1.5
        }
        rate *= when { motion > .55f -> 2.6; motion > .25f -> 1.5; motion < .10f -> .55; else -> 1.0 }
        if (now - takbirAt in 0..1600) rate *= 6.0
        else if (now - impactAt in 0..1200) rate *= 3.0
        val hazard = 1.0 - exp(-rate * seconds)
        val next = DoubleArray(n)
        for (s in 0 until n) {
            next[s] += belief[s] * (1.0 - hazard)
            val moved = belief[s] * hazard
            when (s) {
                // پس از سجدهٔ دوم: یا برخاستن (رکعت بعد)، یا نشستن تشهد.
                5 -> { next[0] += moved * .6; next[tashahhud] += moved * .4 }
                tashahhud -> next[0] += moved
                else -> next[s + 1] += moved
            }
        }
        next.copyInto(belief)
        normalize()
    }

    private fun applyVision(pose: CameraPose, confidence: Float, stable: Long, empty: Boolean) {
        // اگر تصویر پایدار نیست، فقط نیمی از وزن را بدهیم تا لرزش قاب برآورد را نپراند.
        val weight = if (stable >= 420) 1.0 else .55
        val like = DoubleArray(n) { stage -> likelihood(pose, stage, confidence.toDouble()) }
        for (i in like.indices) like[i] = Math.pow(like[i], weight)
        // حق وتو: سجدهٔ تأییدشده (پوشش کامل و پایدار) همه‌چیز جز سجده و رکوع‌ِ ناتمام را تقریباً حذف می‌کند.
        // رکوعِ تأییدشده هم قیام و سجده و نشستن را کنار می‌گذارد. وتو به عقب برنمی‌گردد.
        if (pose == CameraPose.Sajda && confidence >= .85f && stable >= 700) {
            for (i in intArrayOf(0, 1, 2, 4, tashahhud)) like[i] *= .03
            floorStage = maxOf(floorStage, if (best >= 4) 5 else 3)
        } else if (pose == CameraPose.Sit && empty && confidence >= .9f && stable >= 700 && best in 3..4) {
            // قاب کاملاً خالی بلافاصله پس از سجدهٔ اول: نشستن میان دو سجده است، نه قیام و نه رکوع.
            for (i in intArrayOf(0, 1, 2, 3, 5)) like[i] *= .03
            floorStage = maxOf(floorStage, 4)
        } else if (pose == CameraPose.Bow && confidence >= .85f && stable >= 1200) {
            for (i in intArrayOf(0, 3, 4, 5, tashahhud)) like[i] *= .1
            floorStage = maxOf(floorStage, 1)
        }
        multiply(like)
        // بازگشت به عقب ممنوع: وضعیت‌های پیش از کفِ تأییدشده در همین چرخه تقریباً حذف می‌شوند.
        for (i in (if (floorStage >= 5) 1 else 0) until floorStage) belief[i] *= .05
        normalize()
    }

    private fun likelihood(pose: CameraPose, stage: Int, c: Double): Double {
        val expected = CameraPose.fromStage(stage)
        val match = 0.10 + 0.88 * c
        val miss = (1.0 - c) * .35 + .04
        return when {
            pose == expected -> match
            // قنوت و دست‌های بالا هر دو «ایستاده»اند و فقط با قیام‌های چرخه هم‌خوانی دارند.
            (pose == CameraPose.Qunut || pose == CameraPose.Takbir) && expected == CameraPose.Stand -> match * .8
            // قیام و نشستن هر دو «پوشش کم»‌اند و گاه از تصویر جدا نمی‌شوند؛ ترتیب چرخه (پس از سجده فقط نشستن یا برخاستن) تصمیم می‌گیرد.
            pose == CameraPose.Stand && expected == CameraPose.Sit -> match
            pose == CameraPose.Sit && expected == CameraPose.Stand -> miss * 1.8
            // سجده و نشستن از بالا شبیه‌اند؛ اشتباه میان آن دو محتمل‌تر از اشتباه با قیام است.
            pose == CameraPose.Sajda && expected == CameraPose.Sit || pose == CameraPose.Sit && expected == CameraPose.Sajda -> miss * 1.8
            else -> miss
        }
    }

    private fun multiply(factor: DoubleArray) {
        for (i in belief.indices) belief[i] *= factor[i]
        normalize()
    }

    private fun normalize() {
        var sum = 0.0
        for (i in belief.indices) { belief[i] = belief[i].coerceAtLeast(1e-4); sum += belief[i] }
        for (i in belief.indices) belief[i] /= sum
    }

    private fun estimate(now: Long): PostureEstimate {
        val shown = DoubleArray(stages.size) { belief[it] }
        shown[4] += belief[tashahhud]
        var top = 0
        for (i in 1 until shown.size) if (shown[i] > shown[top]) top = i
        if (top != best) { best = top; bestSince = now }
        if (top == 0 && shown[0] > .6) floorStage = 0
        var second = if (top == 0) 1 else 0
        for (i in shown.indices) if (i != top && shown[i] > shown[second]) second = i
        val sources = buildList {
            if (now - lastVisionAt in 0..2000) add("تصویر")
            if (now - lastWordAt in 0..4000) add(if (now - tasbihAt in 0..4000) "ذکر سه‌گانه" else "صدا")
            if (now - impactAt in 0..1500) add("ضربهٔ صدا")
            if (lastMotion > .25f) add("حرکت")
            add("زمان")
        }.joinToString("+")
        return PostureEstimate(top, shown[top].toFloat(), second, shown[second].toFloat(),
            (now - bestSince).coerceAtLeast(0L), sources)
    }
}
