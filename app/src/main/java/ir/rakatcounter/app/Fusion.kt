package ir.rakatcounter.app

import kotlin.math.*

internal data class Evidence(
    val elapsed: Long, val motion: Float, val tilt: Float, val sound: Float,
    val voice: Float, val noise: Float, val near: Boolean?, val dark: Boolean?
)
internal data class Guess(
    val elapsed: Long, val stage: Int, val name: String, val score: Float, val movement: Float,
    val voice: Float, val timing: Float, val repeat: Boolean, val pocket: Boolean,
    val manual: Boolean = false, val words: String = "", val dwell: Long = 0L
)

internal val stages = listOf("قیام", "رکوع", "برخاستن از رکوع", "سجدهٔ اول", "نشستن", "سجدهٔ دوم")

internal class Fusion(private val floor: Boolean, private val target: Int,
    private val motionWeight: Float = 1f, private val voiceWeight: Float = 1f,
    private val timingProfile: Map<String, Long> = emptyMap()) {
    private val references = mutableMapOf<Int, Motion>()
    private var settled: Motion? = null
    private var quietAt = -1L
    private var movedAt = -1L
    private var previousMove = -1L
    private var peakedAt = -1L
    private var peaked = 0f
    private var endedAt = 0L
    private var previousElapsed = 0L
    private data class Step(val guess: Guess, val vector: Motion?)
    private val past = mutableListOf<Step>()
    private val future = ArrayDeque<Step>()
    private val peaks = ArrayDeque<Pair<Long, Float>>()
    private var wordAt = -10000L
    private var word: PrayerWord? = null
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    fun speech(at: Long, phrase: PrayerWord) { wordAt = at; word = phrase }

    fun manual(at: Long, current: Motion? = null): Guess? {
        if (finished) return null
        val redo = future.removeFirstOrNull()
        val item = redo?.let { Step(it.guess.copy(elapsed = at, manual = true, dwell = at - endedAt), it.vector) } ?:
            Step(Guess(at, phase, stages[phase], 0f, 0f, 0f, 0f, false, false,
                manual = true, dwell = at - endedAt), current)
        commit(item)
        return item.guess
    }

    fun undo(at: Long): Guess? {
        val step = past.removeLastOrNull() ?: return null
        future.addFirst(step)
        phase = past.size % stages.size
        completed = past.size / stages.size
        references.clear()
        past.forEach { entry -> entry.vector?.let { references[entry.guess.stage] = it } }
        settled = past.lastOrNull()?.vector
        reset(at)
        return step.guess
    }

    private fun commit(item: Step) {
        past.add(item)
        if (item.vector != null && !floor) {
            settled = item.vector
            references[phase] = item.vector
        }
        if (phase == stages.lastIndex) completed++
        phase = (phase + 1) % stages.size
        reset(item.guess.elapsed)
    }

    private fun reset(at: Long) {
        endedAt = at
        movedAt = -1
        peakedAt = -1
        peaks.clear()
        wordAt = -10000
    }
    var phase = 0
        private set
    var completed = 0
        private set
    val finished get() = completed >= target
    val expected get() = if (finished) "" else stages[phase]

    fun voice(at: Long, strength: Float, timbre: Float = 0f) {
        if (strength < .48f) return
        if (peakedAt >= 0 && at - peakedAt < 280) return
        peakedAt = at
        peaked = strength
        peaks.addLast(at to timbre)
        while (peaks.isNotEmpty() && at - peaks.first().first > 4400) peaks.removeFirst()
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
        val repeated = peaks.size >= 3 && now - peaks.last().first <= 1050 &&
            peaks.zipWithNext().takeLast(2).all { (a,b) ->
                b.first-a.first in 480..1900 && abs(a.second-b.second) < .22f
            }
        val dwell = now - endedAt
        val opening = phase == 0 && completed == 0
        val window = PrayerTiming.window(phase, completed, target, timingProfile)
        val timing = window.weight(dwell)
        val heard = word?.takeIf { now - wordAt in 0..1550 }
        val lexical = heard?.stages?.contains(phase) == true
        val postureWords = heard in setOf(PrayerWord.Recitation, PrayerWord.Bow, PrayerWord.Prostration, PrayerWord.Tasbih)
        val bonus = if (lexical) .16f else 0f
        val rhythm = if (repeated && phase in listOf(2,4,0)) .07f else 0f
        val score = if (opening && !floor && stable && vector != null) .75f else if (floor)
            (.81f * voice * voiceWeight + .16f * timing + rhythm + bonus)
        else (.70f * movement * motionWeight + .31f * voice * voiceWeight + .16f * timing + bonus + rhythm)
        val required = if (floor) .70f else .57f
        val inconsistent = !floor && reference != null && vector != null && fit < .18f && voice < .72f
        if (inconsistent || dwell < window.min || score < required ||
            (!floor && !opening && movement < .29f) ||
            (floor && (voice < .65f || moving || (postureWords && !lexical) || (repeated && !lexical)))) return null
        val accepted = Guess(now, phase, stages[phase], score.coerceAtMost(1f), movement, voice, timing,
            repeated, pocket, words = heard?.title.orEmpty(), dwell = dwell)
        future.clear()
        commit(Step(accepted, vector))
        return accepted
    }
}
