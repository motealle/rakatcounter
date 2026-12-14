package ir.rakatcounter.app

internal enum class RhythmEvent { Tasbih, Impact }

/**
 * دو قرینهٔ صوتیِ بدون نمونه، فقط از شدت میکروفن:
 * - «ضربهٔ تکبیر»: جهش ناگهانی شدت از کف نویز (الله‌اکبرِ بلند و کوتاه که موضع را عوض می‌کند).
 * - «سه‌گانهٔ ذکر»: سه انفجار صوتی با فاصله‌های تقریباً برابر (۰٫۴۵ تا ۲٫۸ ثانیه)، مثل سبحان‌ربی‌العظیم سه‌بار
 *   در رکوع و سجده. این الگو واژه را نمی‌شناسد؛ فقط می‌گوید «اکنون ذکر مکرر در جریان است».
 */
internal class AudioRhythm {
    private val onsets = ArrayDeque<Long>()
    private var burst = false
    private var burstAt = 0L
    private var quietSince = 0L
    private var prevLevel = 0f
    private var lastTasbih = -100_000L
    private var lastImpact = -100_000L

    fun reset() { onsets.clear(); burst = false; prevLevel = 0f; lastTasbih = -100_000L; lastImpact = -100_000L }

    fun observe(at: Long, level: Float, noise: Float): RhythmEvent? {
        val floor = noise.coerceAtLeast(.0012f)
        val on = maxOf(floor * 2.8f, .006f)
        val off = on * .6f
        var event: RhythmEvent? = null

        if (level >= maxOf(floor * 7f, .022f) && prevLevel < level * .45f && at - lastImpact > 700) {
            lastImpact = at
            event = RhythmEvent.Impact
        }
        prevLevel = level

        if (!burst && level >= on && at - quietSince >= 100) { burst = true; burstAt = at }
        else if (burst && level < off) {
            burst = false
            quietSince = at
            // انفجار باید دست‌کم ۱۰۰ میلی‌ثانیه و حداکثر ۳ ثانیه طول بکشد.
            val length = at - burstAt
            if (length in 100..3000) {
                onsets.addLast(burstAt)
                while (onsets.size > 5) onsets.removeFirst()
                while (onsets.isNotEmpty() && at - onsets.first() > 9000) onsets.removeFirst()
                if (isTriple() && at - lastTasbih > 3500) {
                    lastTasbih = at
                    onsets.clear()
                    event = RhythmEvent.Tasbih
                }
            }
        }
        return event
    }

    private fun isTriple(): Boolean {
        if (onsets.size < 3) return false
        val t = onsets.toList().takeLast(3)
        val g1 = t[1] - t[0]
        val g2 = t[2] - t[1]
        if (g1 !in 450..2800 || g2 !in 450..2800) return false
        return kotlin.math.abs(g1 - g2) <= maxOf(500L, (maxOf(g1, g2) * .45f).toLong())
    }
}
