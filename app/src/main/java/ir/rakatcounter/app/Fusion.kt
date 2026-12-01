package ir.rakatcounter.app

import kotlin.math.*

internal data class Evidence(
    val elapsed: Long, val motion: Float, val tilt: Float, val sound: Float,
    val voice: Float, val noise: Float, val near: Boolean?, val dark: Boolean?
)
internal data class Guess(
    val elapsed: Long, val stage: Int, val name: String, val score: Float, val movement: Float,
    val voice: Float, val timing: Float, val repeat: Boolean, val pocket: Boolean,
    val manual: Boolean = false, val words: String = "", val dwell: Long = 0L, val timed: Boolean = false
)

internal val stages = listOf("قیام", "رکوع", "برخاستن از رکوع", "سجدهٔ اول", "نشستن", "سجدهٔ دوم")

internal class Fusion(private val floor: Boolean, private val target: Int,
    private val motionWeight: Float = 1f, private val voiceWeight: Float = 1f,
    private val timingProfile: Map<String, Long> = emptyMap(),
    private val first: Map<FirstInterval, Long> = emptyMap()) {
    private val references = mutableMapOf<Int, Motion>()
    private var settled: Motion? = null
    private var quietAt = -1L
    private var movedAt = -1L
    private var previousMove = -1L
    private var peakedAt = -1L
    private var peaked = 0f
    private var endedAt = 0L
    private var previousElapsed = 0L
    private var previousVector: Motion? = null
    private var heldUntil = 0L
    private var rebase = false
    private var candidateAfter: Long? = null
    private var candidatePhase = -1
    var diagnostic = ""
        private set
    private data class Step(val guess: Guess, val vector: Motion?)
    private val past = mutableListOf<Step>()
    private val future = ArrayDeque<Step>()
    private val peaks = ArrayDeque<Pair<Long, Float>>()
    private var closeCueAt = -10000L
    fun nearSajdaEnd(at: Long) { closeCueAt = at }
    val expectsSajdaEnd get() = !finished && (phase == 4 || phase == 0 && completed > 0)

    private var wordAt = -10000L
    private var word: PrayerWord? = null
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    fun speech(at: Long, phrase: PrayerWord) { wordAt = at; word = phrase }

    fun manual(at: Long): Guess? {
        if (finished) return null
        val redo = future.removeFirstOrNull()
        val item = redo?.let { Step(it.guess.copy(elapsed = at, manual = true, dwell = at - endedAt, timed = false), null) } ?:
            Step(Guess(at, phase, stages[phase], 0f, 0f, 0f, 0f, false, false,
                manual = true, dwell = at - endedAt), null)
        commit(item)
        rebase = true
        heldUntil = at + 650
        return item.guess
    }

    fun undo(at: Long): Guess? {
        val step = past.removeLastOrNull() ?: return null
        future.addFirst(step)
        phase = past.size % stages.size
        completed = past.size / stages.size
        references.clear()
        past.forEach { entry -> entry.vector?.let { references[entry.guess.stage] = it } }
        settled = past.lastOrNull { it.vector != null }?.vector
        reset(at)
        rebase = true
        heldUntil = at + 4200
        return step.guess
    }

    private fun commit(item: Step) {
        past.add(item)
        if (item.vector != null && !floor) {
            settled = item.vector
            val prior = references[phase]
            if (prior == null || prior.angle(item.vector) <= 28f) references[phase] = item.vector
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
        candidateAfter = null
        wordAt = -10000
        closeCueAt = -10000
    }
    var phase = 0
        private set
    var completed = 0
        private set
    val finished get() = completed >= target
    private fun window() = PrayerTiming.measured(phase, completed, first)
        ?: PrayerTiming.window(phase, completed, target, timingProfile)
    fun gateAt(): Long = endedAt + window().min
    fun nearThreshold(at: Long): Boolean =
        !finished && (phase != 0 || completed > 0) && at >= gateAt()
    fun measuredPartAt(at: Long): FirstInterval? = when {
        first.isEmpty() || finished -> null
        phase == 1 && completed in 0..1 ->
            if (at - endedAt < first.getValue(FirstInterval.Hamd)) FirstInterval.Hamd
            else if (completed == 0) FirstInterval.Tawhid else FirstInterval.SecondSurah
        phase == 0 && completed == 1 ->
            if (at - endedAt < first.getValue(FirstInterval.SecondProstration)) FirstInterval.SecondProstration
            else FirstInterval.Stand
        else -> null
    }
    fun estimateLeft(at: Long) = (endedAt + window().mean - at).coerceAtLeast(0L)

    val expected get() = if (finished) "" else stages[phase]

    fun voice(at: Long, strength: Float, timbre: Float = 0f) {
        if (strength < .48f) return
        if (peakedAt >= 0 && at - peakedAt < 280) return
        peakedAt = at
        peaked = strength
        peaks.addLast(at to timbre)
        while (peaks.isNotEmpty() && at - peaks.first().first > 4400) peaks.removeFirst()
    }

    fun seatedTimeout(at: Long): Guess? {
        if (phase != 5 || finished || at < heldUntil || future.isNotEmpty()) return null
        val window = window()
        val limit = maxOf(window.min + 2000, window.mean + maxOf(3000, window.mean * 3 / 4))
        val dwell = at - endedAt
        if (dwell < limit) return null
        val guess = Guess(at, phase, stages[phase], 0f, 0f, 0f, window.weight(dwell),
            false, false, dwell = dwell, timed = true)
        diagnostic = ""
        commit(Step(guess, null))
        return guess
    }

    fun update(e: Evidence, vector: Motion?): Guess? {
        val now = e.elapsed
        if (finished) return null
        if (now - previousElapsed > 900) {
            quietAt = -1
            movedAt = -1
        }
        val delta = now - previousElapsed
        val drift = if (vector != null && delta in 25..200) {
            previousVector?.angle(vector)?.div(delta.toFloat()) ?: 0f
        } else 0f
        previousVector = vector
        previousElapsed = now
        val moving = e.motion > .24f || (!floor && drift > .022f)
        if (moving) {
            if (movedAt < 0 || now - previousMove > 850) movedAt = now
            previousMove = now
            quietAt = -1
        } else if (quietAt < 0) quietAt = now
        val stable = quietAt >= 0 && now - quietAt >= 430
        if (now < heldUntil) return null
        if (!floor && rebase) {
            if (!stable || vector == null) return null
            settled = vector
            rebase = false
            movedAt = -1
        }
        val angle = if (vector != null) settled?.angle(vector) ?: 0f else 0f
        val recentMove = movedAt >= 0 && now - previousMove <= 1600 && previousMove - movedAt >= 120
        val reference = when (phase) { 2 -> references[0]; 5 -> references[3]; else -> references[phase] }
        val fit = if (reference != null && vector != null) (1f - reference.angle(vector) / 46f).coerceIn(0f, 1f) else .40f
        val pocket = e.near == true || e.dark == true
        val nearby = reference != null && fit >= .62f
        val movement = if (!floor && stable && recentMove)
            ((angle - 4) / 24f).coerceIn(0f, 1f) * (.79f + .17f * fit + if (pocket) .04f else 0f) else 0f
        val closeSajda = floor && expectsSajdaEnd && now - closeCueAt in 0..850
        val voice = if (closeSajda) .90f else if (peakedAt >= 0 && now - peakedAt in 0..1400) peaked else 0f
        val repeated = peaks.size >= 3 && now - peaks.last().first <= 1050 &&
            peaks.zipWithNext().takeLast(2).all { (a,b) ->
                b.first-a.first in 480..1900 && abs(a.second-b.second) < .22f
            }
        val dwell = now - endedAt
        val opening = phase == 0 && completed == 0
        if (opening && future.isNotEmpty() && !floor && (movement < .34f || voice < .75f)) {
            diagnostic = "اصلاح دستی · منتظر حرکت یا انجام دوباره"
            return null
        }
        val window = window()
        val timing = window.weight(dwell)
        val heard = word?.takeIf { now - wordAt in 0..1550 }
        val lexical = closeSajda || heard?.stages?.contains(phase) == true
        val postureWords = heard in setOf(PrayerWord.Recitation, PrayerWord.Bow, PrayerWord.Prostration, PrayerWord.Tasbih)
        val bonus = if (lexical) .16f else 0f
        val rhythm = if (repeated && phase in listOf(2,4,0)) .07f else 0f
        val score = if (opening && !floor && stable && vector != null) .75f else if (floor)
            (.81f * voice * voiceWeight + .16f * timing + rhythm + bonus)
        else (.70f * movement * motionWeight + .31f * voice * voiceWeight + .16f * timing + bonus + rhythm)
        val readiness = when {
            dwell < window.min -> "حداقل مکث"
            floor && voice < .65f -> "در انتظار پالس گفتار"
            floor && moving -> "گوشی در حال حرکت است"
            floor && (postureWords || repeated) && !lexical -> "ذکرِ موضع جاری"
            !floor && !opening && (!stable || !recentMove) -> "در انتظار حرکت و سکون"
            !floor && !opening && movement < .24f -> "تغییر زاویه کافی نیست"
            else -> ""
        }
        if (readiness.isNotEmpty()) {
            diagnostic = readiness
            candidateAfter = null
            return null
        }
        // Early standing speech can be recitation or qunut. Hold for stronger evidence.
        val earlyReading = phase == 1 && dwell < window.mean *
            (if (floor && completed == 0 && first.isNotEmpty()) .87 else .52)
        val strongMotion = movement >= .56f
        val firstStandWithoutMotion = floor && phase == 0 && completed == 1 &&
            dwell < window.mean * .72 && heard != PrayerWord.Rising && !closeSajda
        val strongVoice = voice >= .77f && !firstStandWithoutMotion && (lexical || !earlyReading)
        val required = if (floor) .72f else .48f
        val supported = if (floor) strongVoice else opening && stable && vector != null ||
            strongMotion || (nearby && movement >= .34f) || (movement >= .29f && voice >= .65f)
        val uncertainty = !floor && earlyReading && !lexical && voice < .65f &&
            (reference == null || !nearby)
        if (!supported || uncertainty || score < required) {
            diagnostic = if (firstStandWithoutMotion) "در انتظار قرینهٔ برخاستن"
                else if (uncertainty || (floor && earlyReading)) "قیام ادامه دارد؛ قرینهٔ رکوع کافی نیست"
                else "شواهد برای تغییر کافی نیست"
            candidateAfter = null
            return null
        }
        if (floor && !lexical) {
            val due = candidateAfter
            if (due == null || candidatePhase != phase) {
                candidateAfter = now + 320
                candidatePhase = phase
                diagnostic = "در حال بررسی پالس صوتی"
                return null
            }
            if (now < due) return null
        }
        diagnostic = ""
        val accepted = Guess(now, phase, stages[phase], score.coerceAtMost(1f), movement, voice, timing,
            repeated, pocket, words = if (closeSajda) "سکوت پس از ذکر نزدیک سجده" else heard?.title.orEmpty(), dwell = dwell)
        future.clear()
        commit(Step(accepted, vector))
        return accepted
    }
}
