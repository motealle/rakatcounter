package ir.rakatcounter.app

/**
 * خط‌زمانِ فنیِ فشردهٔ یک جلسه برای بهبود تشخیص: فقط عددهای مشتق‌شده (ویژگی‌های ماسک، موضع برآوردشده، رویدادهای صدا).
 * هیچ تصویر، صدا، متن یا موقعیتی در آن نیست. حجم کل زیر چند کیلوبایت می‌ماند.
 */
internal class SessionTelemetry {
    private val vis = ArrayList<IntArray>()
    private val fus = ArrayList<IntArray>()
    private val snd = ArrayList<IntArray>()
    private var lastPose = -1
    private var lastVisAt = -100_000L
    private var lastFused = -1
    private var frames = 0
    private var usable = 0
    private var empty = 0
    private var covered = 0
    private var unstable = 0
    private var disagree = 0

    private fun pct(v: Float) = (v * 100).toInt().coerceIn(0, 999)

    /** هر دور حلقه با تازه‌ترین نشانهٔ دوربین (اگر بود) صدا زده می‌شود. */
    fun vision(elapsed: Long, cue: VisualCue?) {
        frames++
        if (cue == null || !cue.usable || cue.pose == null) { unstable++; return }
        usable++
        if (cue.empty) empty++
        if (cue.coverage >= .5f) covered++
        val pose = cue.pose.ordinal
        if ((pose != lastPose || elapsed - lastVisAt >= 6000) && vis.size < 80) {
            vis.add(intArrayOf((elapsed / 100).toInt(), pose, pct(cue.confidence), pct(cue.coverage), pct(cue.bottomCover),
                pct(cue.centerCover), pct(cue.tip), pct(cue.lumaRatio), pct(cue.extent), pct(cue.motion), if (cue.empty) 1 else 0))
            lastVisAt = elapsed
        }
        lastPose = pose
    }

    /** تغییر موضعِ تأییدشدهٔ ترکیب شواهد، و این‌که موتور شمارش با آن هم‌نظر بود یا نه. */
    fun fused(elapsed: Long, estimate: PostureEstimate, counting: Int) {
        if (estimate.stage == lastFused || fus.size >= 70) return
        lastFused = estimate.stage
        if (estimate.stage != counting) disagree++
        fus.add(intArrayOf((elapsed / 100).toInt(), estimate.stage, pct(estimate.confidence), pct(estimate.margin)))
    }

    /** 0 = ضربهٔ صدا (الله‌اکبر)، 1 = سه‌گانهٔ ذکر. */
    fun sound(elapsed: Long, kind: Int) {
        if (snd.size < 40) snd.add(intArrayOf((elapsed / 100).toInt(), kind))
    }

    fun isEmpty() = vis.isEmpty() && fus.isEmpty()
    fun visual(): List<IntArray> = vis
    fun posture(): List<IntArray> = fus
    fun sounds(): List<IntArray> = snd
    /** [قاب‌ها، قاب‌های قابل‌استفاده، قاب‌های خالی(سقف)، قاب‌های پوشیده، قاب‌های بی‌نتیجه، اختلاف با موتور شمارش] */
    fun health(): IntArray = intArrayOf(frames, usable, empty, covered, unstable, disagree)
}
