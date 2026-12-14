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
    val model: String = "",
    /** سهم خانه‌های تاریک‌تر از پس‌زمینهٔ خالی (۰ تا ۱)؛ با نوردهی قفل‌شده معیار مستقیم پوشاندن عدسی است. */
    val coverage: Float = 0f,
    /** میانگین روشنایی قاب نسبت به پس‌زمینهٔ خالی. */
    val lumaRatio: Float = 1f,
    /** بلندای ردیف‌های پیوستهٔ تاریک از لبهٔ پایین قاب (۰ تا ۱). */
    val extent: Float = 0f,
    /** علت خالی‌ماندن موضع، برای نمایش به کاربر. */
    val reason: String = ""
) {
    fun sees(target: CameraPose, threshold: Float = .80f) =
        usable && pose == target && confidence >= threshold && stableFor >= 420

    fun supports(stage: Int): Boolean = motion >= .17f && sees(CameraPose.fromStage(stage), .72f)
}

/**
 * تشخیص موضع از دید دوربین جلوی گوشی که روی زمین و رو به سقف است؛ بدون هیچ نمونهٔ از پیش‌ثبت‌شده کار می‌کند.
 *
 * ایده: نوردهی خودکار قفل می‌شود، پس تاریک‌شدن قاب فقط از سایهٔ بدن می‌آید. یک «پس‌زمینهٔ خالی» برای هر خانه
 * نگه می‌داریم (بیشینهٔ بلندمدت روشنایی) و هر خانه‌ای که به‌روشنی تاریک‌تر از آن باشد «بدن» است. از این نقشه چهار ویژگی
 * می‌آید: پوشش (سهم خانه‌های تاریک)، بلندا از لبهٔ پایین، نسبت روشنایی کل و تغییر نقشه میان فریم‌ها.
 * - سجده: پوشش بالا و قاب تاریک (سر و تنه روی عدسی).
 * - رکوع: پوشش میانی که تا میانهٔ قاب بالا آمده (حدود یک‌سوم تا نیمی از قاب).
 * - قیام: پوشش کم، فقط ردیف‌های پایینِ قاب. مبنای قیام از همان ثانیه‌های آغاز نماز خودآموخته می‌شود.
 * - نشستن: پوشش کمتر از قیام پس از سجده (سقف روشن‌ترین حالت).
 * نمونهٔ راهنما یا آموخته‌شده اگر باشد برتری دارد و این مسیر پشتوانهٔ آن (و تنها مسیر در حالت بدون نمونه) است.
 */
internal class VisualEvidence(private val patterns: ImagePattern = ImagePattern(emptyList()),
    private val learned: LearnedFloorModel? = null) {
    companion object {
        const val gridW = 30
        const val gridH = 22
        private const val bodyRatio = .72f
    }
    private class StandBase(var cover: Float, var extent: Float)

    private val grid = FloatArray(gridW * gridH)
    private val dark = BooleanArray(gridW * gridH)
    private var background: FloatArray? = null
    private var prevBins: FloatArray? = null
    private var lastAt = 0L
    private var covered = false
    private var coverSince = -1L
    private var candidate: CameraPose? = null
    private var rawPrev: CameraPose? = null
    private var since = 0L
    private var lastStable: CameraPose? = null
    private var changedAt = 0L
    private var stand: StandBase? = null
    private var calmSince = -1L
    private var lastStrong: CameraPose? = null
    private var strongSince = 0L
    private var rescalePending = false
    private var prevMean = -1f

    /** دوربین هنگام قفل‌بودن نوردهی true می‌گذارد؛ فقط برای گزارش. */
    @Volatile var exposureLocked = false

    /** هم‌اکنون چیزی عدسی را پوشانده است؟ تا آن زمان نوردهی دوباره سنجیده نمی‌شود. */
    @Volatile var coveredNow = false
        private set
    /** چند ثانیه است که قاب آرام و بی‌حرکت است. */
    @Volatile var calm = false
        private set

    /** پس از آزادسازی و قفل دوباره‌ی نوردهی، روشنی پس‌زمینه با فریم بعدی هم‌سطح می‌شود. */
    fun exposureChanged() { rescalePending = true }

    fun observe(at: Long, pixels: ByteArray, width: Int, height: Int, nearVoice: Float? = null): VisualCue {
        downsample(pixels, width, height)
        val gap = at - lastAt > 550
        lastAt = at
        // بدن از پایین وارد قاب می‌شود؛ سه ردیف بالای هر ستون معمولاً سقفِ خالی است و مبنای روشنیِ همان ستون می‌شود.
        // به همین دلیل بدنِ حاضر از همان فریم نخست تاریک دیده می‌شود و منتظر «یادگیری پس‌زمینه» نمی‌ماند.
        val ceilingRef = FloatArray(gridW) { x -> (grid[x] + grid[gridW + x] + grid[2 * gridW + x]) / 3f * .94f }
        val bg = background ?: FloatArray(grid.size) { i -> maxOf(grid[i], ceilingRef[i % gridW]) }.also { background = it }
        if (gap) { prevBins = null; candidate = null; rawPrev = null; calmSince = -1L; covered = false; coverSince = -1L; prevMean = -1f }
        if (rescalePending) rescale(bg)
        val meanG = grid.average().toFloat()
        var meanB = bg.average().toFloat()
        val ratio0 = meanG / meanB.coerceAtLeast(1f)

        // پس‌زمینه: روشن‌تر شدن را سریع می‌پذیرد؛ تاریک‌شدن را فقط وقتی نور کل اتاق (نه بدن) تغییر کرده.
        var spread = 0f
        for (i in grid.indices) spread += kotlin.math.abs(grid[i] / bg[i].coerceAtLeast(8f) - ratio0)
        spread /= grid.size
        val roomDimmer = ratio0 in .15f..0.95f && spread < .06f
        val longBlackout = coverSince >= 0 && at - coverSince > 20_000
        if (!covered) for (i in bg.indices) bg[i] = maxOf(bg[i], ceilingRef[i % gridW])
        for (i in grid.indices) {
            if (grid[i] > bg[i]) bg[i] += (grid[i] - bg[i]) * .30f
            else if (roomDimmer && !covered || longBlackout) bg[i] += (grid[i] - bg[i]) * .08f
        }
        meanB = bg.average().toFloat()
        val lumaRatio = meanG / meanB.coerceAtLeast(1f)

        var informative = 0
        var body = 0
        val rows = FloatArray(gridH)
        val bins = FloatArray(25)
        val binSizes = IntArray(25)
        for (y in 0 until gridH) for (x in 0 until gridW) {
            val i = y * gridW + x
            val usable = bg[i] >= 32f
            val isDark = usable && grid[i] < bg[i] * bodyRatio - 3f
            dark[i] = isDark
            val bin = (y * 5 / gridH) * 5 + x * 5 / gridW
            binSizes[bin]++
            if (usable) informative++
            if (isDark) { body++; rows[y]++; bins[bin]++ }
        }
        for (y in 0 until gridH) rows[y] /= gridW
        for (b in bins.indices) bins[b] /= binSizes[b].coerceAtLeast(1)
        val cover = if (informative < gridW * gridH / 3) 0f else body.toFloat() / informative
        var run = 0
        while (run < gridH && rows[gridH - 1 - run] >= .30f) run++
        val extent = run / gridH.toFloat()
        val motion = prevBins?.let { previous -> bins.indices.map { kotlin.math.abs(bins[it] - previous[it]) }.average().toFloat() } ?: 0f
        prevBins = bins
        val brightness = if (prevMean >= 0) (meanG - prevMean) / 255f else 0f
        prevMean = meanG

        val roomBright = meanB >= 55f
        val coverNow = roomBright && cover >= (if (covered) .38f else .56f) && lumaRatio <= (if (covered) .72f else .58f)
        if (coverNow && !covered) coverSince = at
        if (!coverNow) coverSince = -1L
        covered = coverNow
        val coverDwell = if (covered && coverSince >= 0) at - coverSince else 0L

        val still = motion <= .16f && width == CameraReplay.width && height == CameraReplay.height
        val matched = if (still && (!covered || patterns.calibrated)) patterns.match(pixels) else null
        val personal = if (still) learned?.match(pixels, nearVoice, covered) else null

        var confidence = .88f
        var reason = ""
        var zero: CameraPose? = null
        when {
            !roomBright -> reason = "نور اتاق برای دوربین کم است"
            motion > .18f -> reason = "حرکت در قاب"
            covered -> { confidence = .70f + .22f * (coverDwell / 4000f).coerceAtMost(1f); zero = CameraPose.Sajda }
            else -> {
                val guess = zeroSample(cover, extent)
                zero = guess.first
                confidence = guess.second
            }
        }
        val pose = when {
            motion > .18f -> null
            covered -> CameraPose.Sajda
            else -> personal ?: matched ?: zero
        }
        val fromSamples = pose != null && !covered && (pose == personal || pose == matched)
        val conf = when {
            pose == null -> 0f
            fromSamples -> .88f
            else -> confidence
        }
        if (pose == null && reason.isEmpty()) reason = "الگوی مشخصی پیدا نشد"

        // یک فریم نویزی موضع را عوض نمی‌کند؛ تغییر باید دو فریم پیاپی بیاید.
        val switching = pose != candidate
        val accept = !switching || candidate == null || pose == null || pose == rawPrev
        rawPrev = pose
        if (accept && (switching || motion > .16f && pose != CameraPose.Sajda)) { candidate = pose; since = at }
        val stable = if (candidate == null) 0L else at - since
        val held = candidate
        if (held != null && stable >= 360 && lastStable != held) {
            lastStable = held
            changedAt = since
        }
        if (held != null && stable >= 700) {
            // «نشستن» جای سجده را نمی‌گیرد؛ پس تا قیام یا رکوعی نیاید، هنوز پس از سجده‌ایم.
            if (held != CameraPose.Sit && lastStrong != held) { lastStrong = held; strongSince = at }
            if (held == CameraPose.Stand && motion <= .06f && !covered) learnStand(at, cover, extent) else calmSince = -1L
        }
        val shown = held
        coveredNow = covered
        calm = motion <= .06f && !covered && stable >= 2000
        return VisualCue(at, motion, brightness, shown != null, shown, if (shown == null) 0f else conf, stable, changedAt,
            shown != null || meanB >= 55f && cover > .03f, when {
                shown == null -> reason.ifEmpty { "الگوی مشخصی پیدا نشد" }
                shown == personal && personal != null -> "الگوی آموخته‌شده"
                shown == matched && matched != null && patterns.calibrated -> "نمونهٔ راهنما"
                shown == matched && matched != null -> "تطبیق نمونهٔ تصویری"
                covered -> "قاب تاریک · سایهٔ بدن"
                else -> "پوشش قاب و جای بدن"
            }, cover, lumaRatio, extent, reason)
    }

    private fun zeroSample(cover: Float, extent: Float): Pair<CameraPose?, Float> {
        val s = stand
        val bowLow = if (s != null) s.cover + .11f else .26f
        val grown = cover >= bowLow || s != null && extent >= s.extent + .20f
        if (grown && extent >= .25f && cover < .62f) {
            val c = .56f + .30f * ((cover - bowLow) / .2f).coerceIn(0f, 1f)
            return CameraPose.Bow to c
        }
        val afterSajda = lastStrong == CameraPose.Sajda
        val lower = if (s != null) cover <= s.cover * .62f && extent <= s.extent + .02f else cover < .14f && extent < .20f
        return if (afterSajda && lower) CameraPose.Sit to .62f
        else CameraPose.Stand to if (s != null && kotlin.math.abs(cover - s.cover) < .08f) .74f else .58f
    }

    private fun learnStand(at: Long, cover: Float, extent: Float) {
        if (calmSince < 0) calmSince = at
        if (at - calmSince < 1500) return
        val s = stand
        if (s == null) stand = StandBase(cover, extent)
        else { s.cover += (cover - s.cover) * .05f; s.extent += (extent - s.extent) * .05f }
    }

    private fun downsample(pixels: ByteArray, width: Int, height: Int) {
        val bw = (width / gridW).coerceAtLeast(1)
        val bh = (height / gridH).coerceAtLeast(1)
        for (gy in 0 until gridH) for (gx in 0 until gridW) {
            var sum = 0
            var n = 0
            for (y in gy * bh until minOf(height, gy * bh + bh)) for (x in gx * bw until minOf(width, gx * bw + bw)) {
                sum += pixels[y * width + x].toInt() and 255
                n++
            }
            grid[gy * gridW + gx] = if (n == 0) 0f else sum.toFloat() / n
        }
    }

    private fun rescale(bg: FloatArray) {
        rescalePending = false
        fun bright(a: FloatArray) = a.sortedDescending().take(a.size / 4).average().toFloat()
        val ratio = bright(grid) / bright(bg).coerceAtLeast(1f)
        if (ratio in .3f..3f) for (i in bg.indices) bg[i] *= ratio
    }
}
