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
    private val first: Map<FirstInterval, Long> = emptyMap(), private val wordsEnabled: Boolean = false) {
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
    private var wordSource = ""
    private val tasbih = ArrayDeque<Long>()
    private var protectUntil = 0L
    private var lastSalawat = -10_000L
    private var hamdStarted = -1L
    private var surahStarted = -1L
    private var lexicalStart = false
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    fun speech(start: Long, end: Long, phrase: PrayerWord, source: String) {
        if (finished || end < endedAt || end < wordAt - 700) return
        val at = maxOf(endedAt, start)
        val dwell = at - endedAt
        when (phrase) {
            PrayerWord.Recitation -> {
                if (phase == 0 && completed == 0) {
                    lexicalStart = true
                    hamdStarted = at
                } else if (phase == 1 && completed in 0..1) {
                    val hamd = first[FirstInterval.Hamd] ?: 26_060L
                    if (hamdStarted < 0 && dwell < hamd * 4 / 10) hamdStarted = at
                    else if (surahStarted < 0 && at - maxOf(endedAt, hamdStarted) >= hamd * 55 / 100) {
                        surahStarted = at
                    }
                }
            }
            PrayerWord.Salawat -> {
                // In a plausible current bow or prostration this extends the hold, not the sequence.
                if (phase in 1..5 || phase == 0 && completed > 0) {
                    lastSalawat = end
                    protectUntil = maxOf(protectUntil, end + 820)
                }
                return
            }
            PrayerWord.TasbihSequence -> {
                tasbih.clear()
                val spacing = ((end - at) / 3).coerceIn(260, 1900)
                tasbih.addLast(end - 2 * spacing)
                tasbih.addLast(end - spacing)
                tasbih.addLast(end)
                if (phase in listOf(2, 4) || phase == 0 && completed > 0) {
                    protectUntil = maxOf(protectUntil, end + 850)
                }
            }
            PrayerWord.Tasbih -> {
                val prior = tasbih.lastOrNull()
                if (prior != null && end - prior < 230) return
                if (prior != null && end - prior > 2800) tasbih.clear()
                tasbih.addLast(end)
                while (tasbih.isNotEmpty() && end - tasbih.first() > 6100) tasbih.removeFirst()
                if (phase in listOf(2, 4) || phase == 0 && completed > 0) {
                    protectUntil = maxOf(protectUntil, end + 850)
                }
            }
            PrayerWord.Bow, PrayerWord.Prostration -> {
                if (phase in listOf(2, 4) || phase == 0 && completed > 0) {
                    protectUntil = maxOf(protectUntil, end + 850)
                }
            }
            else -> Unit
        }
        // Unrelated recitation or a single tasbih must not erase a fresh transition cue.
        if (phrase in setOf(PrayerWord.Recitation, PrayerWord.Tasbih) &&
            (word == PrayerWord.Takbir || word == PrayerWord.Rise) && end - wordAt in 0..1500) return
        if (phrase == PrayerWord.Takbir && end < lastSalawat) return
        wordAt = end
        wordSource = source
        word = phrase
    }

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
        val recognizedHamd = hamdStarted.takeIf { lexicalStart && phase == 1 }
        reset(item.guess.elapsed)
        if (recognizedHamd != null) hamdStarted = item.guess.elapsed
    }

    private fun reset(at: Long) {
        endedAt = at
        movedAt = -1
        peakedAt = -1
        peaks.clear()
        candidateAfter = null
        wordAt = -10000
        word = null
        wordSource = ""
        tasbih.clear()
        protectUntil = 0
        lastSalawat = -10_000
        hamdStarted = -1
        surahStarted = -1
        lexicalStart = false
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
            if (surahStarted < 0 && at - maxOf(endedAt, hamdStarted) < first.getValue(FirstInterval.Hamd)) FirstInterval.Hamd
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

    fun possibleQunut(at: Long) = !finished && phase == 1 && completed == 1 &&
        at - endedAt >= window().mean

    fun recitationConfirmed(part: FirstInterval) =
        if (part == FirstInterval.Hamd) hamdStarted >= 0 else surahStarted >= 0

    fun timedFallback(at: Long): Guess? {
        if (finished || at < heldUntil) return null
        val window = window()
        val dwell = at - endedAt
        val extra = when {
            phase == 0 && completed == 0 -> 4500L
            phase == 1 && completed == 1 -> maxOf(30_000L, window.mean / 2)
            window.mean >= 16_000L -> maxOf(6500L, window.mean / 4)
            else -> maxOf(3000L, window.mean * 3 / 4)
        }
        val origin = if (phase == 1 && surahStarted >= 0)
            maxOf(0L, surahStarted - endedAt - (first[FirstInterval.Hamd] ?: 26_060L)) else 0L
        val limit = maxOf(window.min + 2000, window.mean + extra + origin.coerceAtMost(25_000L)) +
            if (future.isEmpty()) 0L else 20_000L
        if (dwell < limit || at < protectUntil && dwell < limit + 6000L) return null
        val guess = Guess(at, phase, stages[phase], 0f, 0f, 0f, window.weight(dwell),
            false, false, dwell = dwell, timed = true)
        diagnostic = ""
        future.clear()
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
        val heard = word?.takeIf { now - wordAt in 0..(if (opening) 9500L else 2400L) }
        val triple = tasbih.size >= 3 && now - tasbih.last() in 0..2200
        val recovered = when (phase) {
            1 -> heard == PrayerWord.Bow || triple
            3, 5 -> heard == PrayerWord.Prostration || triple
            else -> false
        }
        val salawatEnded = lastSalawat >= endedAt && now - protectUntil in 0..1100
        val explicit = opening && (heard == PrayerWord.Takbir || lexicalStart) ||
            recovered || heard == PrayerWord.Rise && phase == 2 ||
            heard == PrayerWord.Rising && phase == 0 && completed > 0
        val minimum = if (opening && explicit) 0L else if (recovered) window.min * 4 / 5 else window.min
        if (explicit && dwell >= minimum && future.isEmpty()) {
            val label = when {
                recovered && triple -> "سه سبحان‌الله · تأیید دیرهنگام"
                recovered -> "${heard?.title} · تأیید دیرهنگام"
                lexicalStart -> PrayerWord.Recitation.title
                else -> heard?.title.orEmpty()
            }
            val eventAt = if (opening) wordAt.coerceIn(endedAt, now) else now
            val guess = Guess(eventAt, phase, stages[phase], .86f, movement, .88f, timing,
                triple, pocket, words = "$label · $wordSource", dwell = eventAt - endedAt)
            diagnostic = ""
            commit(Step(guess, vector.takeIf { movement >= .34f }))
            return guess
        }
        if (now < protectUntil && heard != PrayerWord.Takbir) {
            diagnostic = "ذکر ادامهٔ موضع را تأیید می‌کند"
            candidateAfter = null
            return null
        }
        val quietAfterSalawat = floor && stable && e.sound <= maxOf(.003f, e.noise * 1.65f) && e.voice < .22f
        if (salawatEnded && phase in listOf(2, 4, 0) && !opening && dwell >= window.min &&
            (closeSajda || movement >= .32f || heard == PrayerWord.Takbir ||
                quietAfterSalawat && dwell >= window.mean * 9 / 10)) {
            val guess = Guess(now, phase, stages[phase], .78f, movement, voice, timing,
                false, pocket, words = "مکث پس از صلوات", dwell = dwell)
            diagnostic = ""
            commit(Step(guess, vector.takeIf { movement >= .34f }))
            return guess
        }
        val lexical = closeSajda || heard?.stages?.contains(phase) == true
        if (lexical && heard == PrayerWord.Takbir && dwell >= window.min && future.isEmpty() &&
            !opening && (floor && !moving || movement >= .25f || possibleQunut(now))) {
            val guess = Guess(now, phase, stages[phase], .80f, movement, .87f, timing,
                false, pocket, words = "${heard.title} · $wordSource", dwell = dwell)
            diagnostic = ""
            commit(Step(guess, vector.takeIf { movement >= .34f }))
            return guess
        }
        val postureWords = heard in setOf(PrayerWord.Recitation, PrayerWord.Bow, PrayerWord.Prostration, PrayerWord.Tasbih, PrayerWord.TasbihSequence)
        val bonus = if (lexical) .16f else 0f
        val rhythm = if (repeated && phase in listOf(2,4,0)) .07f else 0f
        val score = if (opening && !floor && stable && vector != null) .75f else if (floor)
            (.81f * voice * voiceWeight + .16f * timing + rhythm + bonus)
        else (.70f * movement * motionWeight + .31f * voice * voiceWeight + .16f * timing + bonus + rhythm)
        val readiness = when {
            dwell < window.min -> "حداقل مکث"
            opening && wordsEnabled -> "منتظر تکبیر یا بسم‌الله"
            floor && wordsEnabled && !lexical -> "قرینهٔ واژگانی برای تغییر کافی نیست"
            phase == 1 && completed == 1 && wordsEnabled && !lexical &&
                (floor || movement < .62f) -> "قنوت یا قرائت محتمل؛ منتظر تکبیر یا ذکر رکوع"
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
            repeated, pocket, words = if (closeSajda) "سکوت پس از ذکر نزدیک سجده" else if (heard != null) "${heard.title} · $wordSource" else "", dwell = dwell)
        future.clear()
        commit(Step(accepted, vector))
        return accepted
    }
}
