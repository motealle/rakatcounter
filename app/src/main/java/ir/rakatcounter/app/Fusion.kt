package ir.rakatcounter.app

import kotlin.math.*

internal data class Evidence(
    val elapsed: Long, val motion: Float, val tilt: Float, val sound: Float,
    val voice: Float, val noise: Float, val near: Boolean?, val dark: Boolean?
)
internal data class Guess(
    val elapsed: Long, val stage: Int, val name: String, val score: Float, val movement: Float,
    val voice: Float, val timing: Float, val repeat: Boolean, val pocket: Boolean
)

internal val stages = listOf("قیام", "رکوع", "برخاستن از رکوع", "سجدهٔ اول", "نشستن", "سجدهٔ دوم")

internal class Fusion(private val floor: Boolean, private val target: Int,
    private val motionWeight: Float = 1f, private val voiceWeight: Float = 1f) {
    private val references = mutableMapOf<Int, Motion>()
    private var settled: Motion? = null
    private var quietAt = -1L
    private var movedAt = -1L
    private var previousMove = -1L
    private var peakedAt = -1L
    private var peaked = 0f
    private var endedAt = 0L
    private var previousElapsed = 0L
    private val peaks = ArrayDeque<Long>()
    var phase = 0
        private set
    var completed = 0
        private set
    val finished get() = completed >= target
    val expected get() = if (finished) "" else stages[phase]

    fun voice(at: Long, strength: Float) {
        if (strength < .48f) return
        if (peakedAt >= 0 && at - peakedAt < 280) return
        peakedAt = at
        peaked = strength
        peaks.addLast(at)
        while (peaks.isNotEmpty() && at - peaks.first() > 3400) peaks.removeFirst()
    }

    fun update(e: Evidence, vector: Motion?): Guess? {
        val now = e.elapsed
        if (finished) return null
        if (now - previousElapsed > 900) {
            quietAt = -1
            movedAt = -1
        }
        previousElapsed = now
        val moving = e.motion > .24f
        if (moving) {
            if (movedAt < 0 || now - previousMove > 850) movedAt = now
            previousMove = now
            quietAt = -1
        } else if (quietAt < 0) quietAt = now
        val stable = quietAt >= 0 && now - quietAt >= 430
        val angle = if (vector != null) settled?.angle(vector) ?: 0f else 0f
        val recentMove = movedAt >= 0 && now - previousMove <= 1600 && previousMove - movedAt >= 180
        val reference = when (phase) { 2 -> references[0]; 5 -> references[3]; else -> references[phase] }
        val fit = if (reference != null && vector != null) (1f - reference.angle(vector) / 46f).coerceIn(0f, 1f) else .40f
        val pocket = e.near == true || e.dark == true
        val movement = if (!floor && stable && recentMove)
            ((angle - 7) / 35f).coerceIn(0f, 1f) * (.68f + .25f * fit + if (pocket) .07f else 0f) else 0f
        val voice = if (peakedAt >= 0 && now - peakedAt in 0..950) peaked else 0f
        val repeated = peaks.size >= 3 && now - peaks.last() <= 850 &&
            peaks.zipWithNext().takeLast(2).all { (a,b) -> b-a in 320..1550 }
        val dwell = now - endedAt
        val opening = phase == 0 && completed == 0
        val minGap = when (phase) { 0 -> if (opening) 4200 else 750; 1 -> 6500; 2 -> 950; 3 -> 550; 4 -> 850; else -> 500 }
        val nominal = if (phase == 1) (300_000f / target * .66f) else
            listOf(3200f, 0f, 4800f, 2000f, 4300f, 1800f)[phase]
        val timing = (.20f + .80f * exp(-abs(dwell.toFloat() - nominal) / max(nominal, 1500f))).coerceIn(0f, 1f)
        val score = if (opening && !floor && stable && vector != null) .75f else if (floor)
            (.81f * voice * voiceWeight + .16f * timing + if (repeated && phase in listOf(1,3,5)) .09f else 0f)
        else (.70f * movement * motionWeight + .31f * voice * voiceWeight + .16f * timing)
        val required = if (floor) .70f else .57f
        val inconsistent = !floor && reference != null && vector != null && fit < .18f && voice < .72f
        if (inconsistent || dwell < minGap || score < required || (!floor && !opening && movement < .29f) ||
            (floor && (voice < .65f || moving))) return null
        val accepted = Guess(now, phase, stages[phase], score.coerceAtMost(1f), movement, voice, timing, repeated, pocket)
        if (vector != null && !floor) {
            settled = vector
            references[phase] = vector
        }
        if (phase == stages.lastIndex) completed++
        phase = (phase + 1) % stages.size
        endedAt = now
        movedAt = -1
        peakedAt = -1
        return accepted
    }
}
