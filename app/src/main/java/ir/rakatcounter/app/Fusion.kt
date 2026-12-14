package ir.rakatcounter.app

import kotlin.math.*

internal data class Evidence(
    val elapsed: Long, val motion: Float, val tilt: Float, val sound: Float,
    val voice: Float, val noise: Float, val near: Boolean?, val dark: Boolean?,
    val visual: VisualCue? = null
)
internal data class Guess(
    val elapsed: Long, val stage: Int, val name: String, val score: Float, val movement: Float,
    val voice: Float, val timing: Float, val repeat: Boolean, val pocket: Boolean,
    val manual: Boolean = false, val words: String = "", val dwell: Long = 0L, val timed: Boolean = false,
    val pace: Int = 100, val visualAt: Long? = null
)

internal val stages = listOf("قیام", "رکوع", "برخاستن از رکوع", "سجدهٔ اول", "نشستن", "سجدهٔ دوم")

internal class Fusion(private val floor: Boolean, private val target: Int,
    private val motionWeight: Float = 1f, private val voiceWeight: Float = 1f,
    private val timingProfile: Map<String, Long> = emptyMap(),
    private val first: Map<FirstInterval, Long> = emptyMap(), private val wordsEnabled: Boolean = false,
    private val postureTimes: Map<LearnedPosture, Long> = emptyMap(),
    paceSetting: PaceSetting = PaceSetting(automatic = false), private val wrist: Boolean = false, val visualPriority: Boolean = false,
    private val floorLearnedTiming: Map<FirstInterval, Long> = emptyMap(),
    private val floorLimits: Map<FloorPeriod, FloorLimits> = emptyMap()) {
    private val pace = PrayerPace(paceSetting, visualPriority)
    val speed get() = pace.percent
    val automaticSpeed get() = pace.automatic
    private var paceChangedInPhase = false
    fun setPace(setting: PaceSetting) {
        pace.set(setting)
        paceChangedInPhase = true
    }
    private fun scaled(ms: Long) = ms.atPace(speed)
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
    private data class ReadingState(val elapsed: Long, val hamd: Long, val surah: Long, val qunut: Long)
    private data class Step(val guess: Guess, val vector: Motion?, val cueAt: Long? = null,
        val reading: ReadingState? = null)
    private var currentVision: VisualCue? = null
    private var middleSitAt = -1L
    val middleTashahhudSince get() = middleSitAt
    private val thirdStanding get() = phase == 1 && completed == 2
    private var videoHold = false
    private var iqamaAt = -10000L
    private var qamatAt = -10000L
    private var iqamaEnded = false
    private val recoveredSteps = mutableListOf<Guess>()

    fun takeRecoveredSteps(): List<Guess> = recoveredSteps.toList().also { recoveredSteps.clear() }
    private val opening get() = phase == 0 && completed == 0
    private fun iqamaActive(at: Long) = opening && iqamaAt >= 0 && at - iqamaAt in 0..15_000 && !iqamaEnded

    private fun cameraReading(pose: CameraPose, at: Long, confidence: Float = .82f): Boolean =
        floor && currentVision?.let { at - it.at in 0..550 && it.sees(pose, confidence) && (!visualPriority || it.stableFor >= 625) } == true

    private fun cameraVeto(at: Long): Boolean {
        if (!floor || phase == 0 && completed == 0 && !finished) return false
        val current = when {
            finished -> CameraPose.Sajda
            secondStanding && cameraReading(CameraPose.Qunut, at, .79f) -> CameraPose.Qunut
            else -> CameraPose.fromStage((phase + 5) % 6)
        }
        return cameraReading(current, at, .88f) && (currentVision?.stableFor ?: 0L) >= 680
    }
    private val past = mutableListOf<Step>()
    private val future = ArrayDeque<Step>()
    private val peaks = ArrayDeque<Pair<Long, Float>>()
    private var closeCueAt = -10000L
    fun nearSajdaEnd(at: Long) { closeCueAt = at }
    val expectsSajdaEnd get() = finalSajdaActive || !finished && (phase == 4 || phase == 0 && completed > 0)

    private var wordAt = -10000L
    private var word: PrayerWord? = null
    private var wordSource = ""
    private val tasbih = ArrayDeque<Long>()
    private var protectUntil = 0L
    private var holdReason: PrayerWord? = null
    fun extensionEvidence(at: Long): String? =
        holdReason?.title?.takeIf { at in transitionStart(window()) until protectUntil &&
            (!finished || finalSajdaActive) }

    private fun protect(end: Long, phrase: PrayerWord) {
        protectUntil = maxOf(protectUntil, end + scaled(1800).coerceAtLeast(900))
        holdReason = phrase
    }

    private var lastSalawat = -10_000L
    private var hamdStarted = -1L
    private var surahStarted = -1L
    private var qunutStarted = -1L
    private var lexicalStart = false
    val canUndo get() = past.isNotEmpty()
    val canRedo get() = future.isNotEmpty()
    fun speech(start: Long, end: Long, phrase: PrayerWord, source: String) {
        if (finished && !finalSajdaActive || end < endedAt || end < wordAt - 700) return
        val at = maxOf(endedAt, start)
        val dwell = at - endedAt
        val inBow = phase == 2 && !finished
        val inSajda = phase == 4 || phase == 0 && completed > 0
        when (phrase) {
            PrayerWord.Iqama, PrayerWord.QadQamat, PrayerWord.IqamaEnd -> {
                if (opening) {
                    iqamaAt = end
                    if (phrase == PrayerWord.QadQamat) qamatAt = end
                    iqamaEnded = phrase == PrayerWord.IqamaEnd && qamatAt >= 0
                    word = null
                }
                return
            }
            PrayerWord.Takbir -> {
                if (iqamaActive(end)) return
            }
            PrayerWord.Recitation -> {
                if (phase == 0 && completed == 0) {
                    lexicalStart = true
                    hamdStarted = at
                } else if (phase == 1 && completed in 0..1) {
                    val hamd = duration(FirstInterval.Hamd)
                    if (hamdStarted < 0 && dwell < hamd * 4 / 10) hamdStarted = at
                    else if (surahStarted < 0 && at - maxOf(endedAt, hamdStarted) >= hamd * 55 / 100) {
                        surahStarted = at
                    }
                }
            }
            PrayerWord.Qunut -> {
                if (secondStanding && at >= earliestBowAfterReading(window())) {
                    if (qunutStarted < 0 && at < readingEnd(window())) qunutStarted = at
                    protect(end, phrase)
                }
                return
            }
            PrayerWord.Salawat -> {
                // In a plausible current bow or prostration this extends the hold, not the sequence.
                if (inBow || inSajda || secondStanding) {
                    lastSalawat = end
                    protect(end, phrase)
                }
                return
            }
            PrayerWord.TasbihSequence -> {
                tasbih.clear()
                val spacing = ((end - at) / 3).coerceIn(260, 1900)
                tasbih.addLast(end - 2 * spacing)
                tasbih.addLast(end - spacing)
                tasbih.addLast(end)
                if (inBow || inSajda) protect(end, phrase)
            }
            PrayerWord.Tasbih -> {
                val prior = tasbih.lastOrNull()
                if (prior != null && end - prior < 230) return
                if (prior != null && end - prior > 2800) tasbih.clear()
                tasbih.addLast(end)
                while (tasbih.isNotEmpty() && end - tasbih.first() > 6100) tasbih.removeFirst()
                if (inBow || inSajda) protect(end, phrase)
            }
            PrayerWord.Bow, PrayerWord.Prostration -> {
                if (phrase == PrayerWord.Bow && inBow || phrase == PrayerWord.Prostration && inSajda) {
                    protect(end, phrase)
                    return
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
        val item = redo?.let { Step(it.guess.copy(elapsed = at, manual = true, dwell = at - endedAt, timed = false, visualAt = null, words = ""), null) } ?:
            Step(Guess(at, phase, stages[phase], 0f, 0f, 0f, 0f, false, false,
                manual = true, dwell = at - endedAt), null)
        commit(item)
        rebase = true
        heldUntil = at + 650
        return item.guess
    }

    fun undo(at: Long): Guess? {
        val step = past.removeLastOrNull() ?: return null
        pace.reset()
        future.addFirst(step)
        phase = past.size % stages.size
        completed = past.size / stages.size
        references.clear()
        past.forEach { entry -> entry.vector?.let { references[entry.guess.stage] = it } }
        settled = past.lastOrNull { it.vector != null }?.vector
        reset(at)
        step.reading?.let { saved ->
            endedAt = at - saved.elapsed
            hamdStarted = saved.hamd.takeIf { it >= 0 }?.plus(endedAt) ?: -1
            surahStarted = saved.surah.takeIf { it >= 0 }?.plus(endedAt) ?: -1
            qunutStarted = saved.qunut.takeIf { it >= 0 }?.plus(endedAt) ?: -1
        }
        rebase = true
        heldUntil = at + 4200
        return step.guess
    }

    private fun commit(item: Step) {
        val previousCue = past.lastOrNull()?.cueAt
        val cueTime = item.cueAt
        if (previousCue != null && cueTime != null && !paceChangedInPhase &&
            phase != 0 && !secondStanding) {
            pace.observe(phase, baseWindow().mean, cueTime - previousCue)
        }
        val reading = if (phase == 1) ReadingState(
            (item.guess.elapsed - endedAt).coerceAtLeast(0),
            if (hamdStarted >= 0) hamdStarted - endedAt else -1,
            if (surahStarted >= 0) surahStarted - endedAt else -1,
            if (qunutStarted >= 0) qunutStarted - endedAt else -1
        ) else null
        past.add(item.copy(reading = reading))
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
        finalSajdaDone = false
        currentVision = null
        middleSitAt = -1L
        videoHold = false
        endedAt = at
        paceChangedInPhase = false
        movedAt = -1
        peakedAt = -1
        peaks.clear()
        candidateAfter = null
        wordAt = -10000
        word = null
        wordSource = ""
        tasbih.clear()
        protectUntil = 0
        holdReason = null
        lastSalawat = -10_000
        hamdStarted = -1
        surahStarted = -1
        qunutStarted = -1
        lexicalStart = false
        closeCueAt = -10000
    }
    var phase = 0
        private set
    var completed = 0
        private set
    val finished get() = completed >= target
    private var finalSajdaDone = false
    val finalSajdaActive get() = finished && !finalSajdaDone
    private fun baseDuration(interval: FirstInterval) = first[interval] ?: interval.defaultMs
    private fun duration(interval: FirstInterval) = scaled(baseDuration(interval))
    private fun baseSecondSajda() = (baseDuration(FirstInterval.SecondProstration) +
        ((postureTimes[LearnedPosture.Sajda] ?: baseDuration(FirstInterval.FirstProstration)) -
            baseDuration(FirstInterval.FirstProstration))).coerceAtLeast(500)
    private fun secondSajda() = scaled(baseSecondSajda())
    private fun sajdaDwell() = floorLearnedTiming[FirstInterval.SecondProstration]?.let {
        (baseSecondSajda() * .60 + it.coerceIn(baseSecondSajda() / 2, baseSecondSajda() * 2) * .40).toLong()
    } ?: baseSecondSajda()
    private fun window(): TimingWindow = baseWindow().let {
        TimingWindow(scaled(it.mean), scaled(it.min), scaled(it.max))
    }
    private fun currentFloorPeriod(): FloorPeriod? = when {
        finalSajdaActive -> FloorPeriod.SecondSajda
        opening || thirdStanding || phase == 0 && completed == 2 -> null
        else -> FloorPeriod.from((phase + 5) % 6)
    }

    private fun explicitFloorDeadline(): Long? =
        floorLimits[currentFloorPeriod()]?.let { endedAt + it.max }

    private fun baseWindow(): TimingWindow {
        val window = unboundedWindow()
        val period = currentFloorPeriod() ?: return window
        val learned = floorLearnedTiming[period.interval]
        val adapted = if (learned == null) window
            else window.adjusted((window.mean * .60 + learned * .40).toLong())
        val limit = floorLimits[period] ?: return adapted
        return TimingWindow(adapted.mean.coerceIn(limit.min, limit.max), limit.min, limit.max)
    }

    private fun unboundedWindow(): TimingWindow {
        if (thirdStanding) return TimingWindow(10_000, 5000, 15_000)
        if (phase == 0 && completed == 2) return TimingWindow(baseSecondSajda() + 14_000, 11_000, baseSecondSajda() + 17_000)
        val prior = PrayerTiming.measured(phase, completed, first)
            ?: PrayerTiming.window(phase, completed, target, timingProfile)
        val center = when (phase) {
            0 -> if (completed > 0 && completed != 2) {
                val stand = if (completed == 1) baseDuration(FirstInterval.Stand) else 0L
                baseSecondSajda() + stand
            } else null
            2 -> postureTimes[LearnedPosture.Bow]
            4 -> postureTimes[LearnedPosture.Sajda]
            else -> null
        } ?: return prior
        val min = if (phase == 0 && completed == 1) baseSecondSajda() * 65 / 100 else center * 72 / 100
        return TimingWindow(center, min.coerceAtLeast(450), center + maxOf(1500L, center / 2))
    }

    private fun readingEnd(window: TimingWindow): Long {
        if (phase != 1 || completed !in 0..1) return endedAt + window.mean
        val hamd = maxOf(endedAt, hamdStarted) + duration(FirstInterval.Hamd)
        return ((surahStarted.takeIf { it >= 0 } ?: hamd) +
            duration(if (completed == 0) FirstInterval.Tawhid else FirstInterval.SecondSurah))
            .coerceAtMost(endedAt + window.mean + scaled(25_000L))
    }

    private val secondStanding get() = phase == 1 && completed == 1 && !finished

    private fun surahStart() = surahStarted.takeIf { it >= 0 }
        ?: (maxOf(endedAt, hamdStarted) + duration(FirstInterval.Hamd))

    private fun earliestBowAfterReading(window: TimingWindow) =
        minOf(readingEnd(window), surahStart() + duration(FirstInterval.SecondSurah) * 3 / 5)

    private fun qunutStart(window: TimingWindow) =
        qunutStarted.takeIf { it >= 0 } ?: readingEnd(window)

    private fun qunutDuration() = scaled(maxOf(18_000L, baseDuration(FirstInterval.SecondSurah) + 3000L))

    private fun qunutEnd(window: TimingWindow) = qunutStart(window) + qunutDuration()

    private fun fallbackDeadline(window: TimingWindow): Long {
        val extra = when {
            secondStanding -> 6000L
            phase == 1 -> (baseWindow().mean / 6).coerceIn(4500L, 6500L)
            phase == 0 && completed == 0 -> 2800L
            phase == 0 && completed == 1 -> 3200L
            else -> (baseWindow().mean / 3).coerceIn(2000L, 3500L)
        }
        val normalEnd = if (secondStanding) qunutEnd(window) else readingEnd(window)
        val slowReading = if (automaticSpeed && speed in 85..110 && phase == 1 && completed == 0 &&
            past.lastOrNull()?.cueAt != null) (7000L * speed / 100).coerceAtMost(window.mean / 5) else 0L
        val limit = maxOf(endedAt + window.min + scaled(750), normalEnd + scaled(extra) + slowReading) +
            if (future.isEmpty()) 0L else 6500L
        return maxOf(limit, protectUntil.coerceAtMost(limit + scaled(2600L))).coerceAtMost(explicitFloorDeadline() ?: Long.MAX_VALUE)
    }

    private fun visualDeadline(at: Long): Long {
        if (opening) {
            val ordinary = if (cameraReading(CameraPose.Stand, at)) 12_000L else 22_000L
            val iqama = if (iqamaActive(at) || iqamaEnded) (iqamaAt - endedAt + 6500).coerceIn(0L, 50_000L) else 0L
            return endedAt + maxOf(ordinary, iqama)
        }
        if (thirdStanding) return endedAt + 17_000
        if (phase == 0 && completed == 2 && middleSitAt >= 0) return middleSitAt + 20_000
        val baseline = if (finalSajdaActive) sajdaDwell() else baseWindow().mean
        val paced = baseline.atPace(speed.coerceAtMost(115))
        val normal = if (finalSajdaActive) endedAt + paced else
            maxOf(endedAt + paced, readingEnd(window()))
        val confirmedQunut = secondStanding && qunutStarted >= 0
        val extended = if (confirmedQunut) maxOf(normal, qunutStarted +
            maxOf(14_000L, qunutDuration())) else normal
        val extra = if (phase == 1 && !finalSajdaActive) 6500L else 3600L
        val cap = endedAt + if (phase == 1 && !finalSajdaActive)
            (paced + if (secondStanding) 50_000L else 22_000L) else (paced + 9000L)
        val bonus = if (cameraVeto(at)) 3500L else 0L
        return maxOf(extended + extra + bonus, protectUntil).coerceAtMost(minOf(cap, explicitFloorDeadline() ?: Long.MAX_VALUE))
    }

    private fun transitionStart(window: TimingWindow): Long {
        if (secondStanding) return qunutStart(window) + qunutDuration() * 3 / 5
        if (finalSajdaActive) return endedAt + secondSajda() * 3 / 5
        if (phase == 0 && completed > 0) return endedAt + secondSajda() * 3 / 5
        return endedAt + ((readingEnd(window) - endedAt) * 3 / 5).coerceAtLeast(450)
    }

    private fun namedTransitionStart(window: TimingWindow): Long {
        val regular = transitionStart(window)
        return if (automaticSpeed && !secondStanding && future.isEmpty()) endedAt + (regular - endedAt) * speed / 200
            else regular
    }

    fun reviewClock(at: Long): String {
        val clock = clockForPhase(at)
        if (clock == null) return "تشهد و سلام"
        if (at < clock.normalEnd) return clock.title
        return clock.upcoming.firstOrNull() ?: clock.title
    }

    fun clock(at: Long): PrayerClock? = clockForPhase(at)?.let { clock ->
        if (clock.deadline == null) clock else clock.copy(
            deadline = if (visualPriority) maxOf(clock.normalEnd, visualDeadline(at)) else clock.deadline,
            triggerFrom = transitionStart(window()).coerceIn(clock.start, maxOf(clock.start, clock.normalEnd)))
    }

    private fun clockForPhase(at: Long): PrayerClock? {
        if (finished) return if (finalSajdaActive) finalSajdaClock() else null
        if (thirdStanding) return PrayerClock("قیام رکعت سوم", endedAt, endedAt + 10_000, endedAt + 17_000, listOf("رکوع"))
        if (phase == 0 && completed == 2 && middleSitAt >= 0)
            return PrayerClock("تشهد رکعت دوم", middleSitAt, middleSitAt + 14_000, middleSitAt + 20_000, listOf("قیام رکعت سوم"))
        val window = window()
        val end = readingEnd(window)
        val deadline = fallbackDeadline(window)
        val following = when (phase) {
            0 -> listOf(if (completed < 2) "حمد" else "قیام", "رکوع")
            1 -> listOf("رکوع", "قیام بعد از رکوع")
            2 -> listOf("قیام بعد از رکوع", "سجدهٔ اول")
            3 -> listOf("سجدهٔ اول", "نشستن")
            4 -> listOf("نشستن", "سجدهٔ دوم")
            else -> listOf(if (completed + 1 == target) "سجدهٔ پایانی" else "سجدهٔ دوم",
                if (completed + 1 == target) "تشهد و سلام" else "قیام")
        }
        if (phase == 1 && completed in 0..1) {
            val hamdStart = maxOf(endedAt, hamdStarted)
            val surah = surahStart()
            if (at < surah) return PrayerClock("حمد", hamdStart, surah, upcoming =
                listOf("سوره", if (secondStanding) "قنوت" else "رکوع"))
            if (secondStanding) {
                val qunut = qunutStart(window)
                if (isQunutActive(at)) return PrayerClock("قنوت", qunut, qunutEnd(window), deadline, following)
                return PrayerClock("سوره", surah, if (visualPriority) maxOf(qunut, readingEnd(window)) else qunut,
                    if (visualPriority) deadline else null, listOf("قنوت", "رکوع"))
            }
            return PrayerClock("سوره", surah, end, deadline, following)
        }
        if (phase == 0 && completed in 1..2) {
            val sajdaEnd = endedAt + secondSajda()
            if (at < sajdaEnd) return PrayerClock("سجدهٔ دوم", endedAt, sajdaEnd, upcoming =
                (listOf(if (completed == 2) "تشهد" else "برخاستن") + following).take(2))
            return PrayerClock(if (completed == 2) "تشهد و برخاستن" else "تا قیام رکعت دوم",
                sajdaEnd, maxOf(sajdaEnd + scaled(500), end), deadline, following)
        }
        val title = when (phase) {
            0 -> if (completed == 0) "شروع نماز" else "سجدهٔ دوم"
            1 -> "قرائت در قیام"
            2 -> "رکوع"
            3 -> "قیام بعد از رکوع"
            4 -> "سجدهٔ اول"
            else -> "نشستن بین دو سجده"
        }
        return PrayerClock(title, endedAt, end, deadline, following)
    }

    private fun finalSajdaClock(): PrayerClock {
        val normal = scaled(sajdaDwell())
        val limit = endedAt + normal + scaled((baseSecondSajda() / 2).coerceIn(4200L, 6500L))
        return PrayerClock("سجدهٔ پایانی", endedAt, endedAt + normal,
            maxOf(limit, protectUntil.coerceAtMost(limit + scaled(2600L))), listOf("تشهد و سلام"))
    }

    fun endFinalSajda(at: Long, cue: VisualCue? = null): String? {
        if (!finalSajdaActive || at - endedAt < (floorLimits[FloorPeriod.SecondSajda]?.min ?: 0L)) return null
        if (explicitFloorDeadline()?.let { at >= it } == true) {
            finalSajdaDone = true
            return "گذار زمانی"
        }
        currentVision = cue
        if (visualPriority) {
            val confirmed = (cameraReading(CameraPose.Sit, at) || quickVisual(cue, at)) &&
                cue?.pose == CameraPose.Sit && cue.changedAt > endedAt
            if (confirmed) {
                finalSajdaDone = true
                return "پایان سجده با تصویر"
            }
            val heardRelease = at - endedAt >= baseSecondSajda().atPace(speed) * 3 / 5 &&
                ((word == PrayerWord.Takbir && at - wordAt in 0..1800) || at - closeCueAt in 0..850)
            val deadline = visualDeadline(at)
            if (at >= deadline || heardRelease && !cameraVeto(at) && at >= protectUntil) {
                finalSajdaDone = true
                return if (at >= deadline) "گذار زمانی" else "شاهد صوتی پایان سجده"
            }
            diagnostic = visualWait(CameraPose.Sit, at)
            return null
        }
        if (cameraVeto(at)) {
            diagnostic = "وتوی تصویر · سجده ادامه دارد"
            return null
        }
        val clock = finalSajdaClock()
        val takbir = word == PrayerWord.Takbir && at - wordAt in 0..2400 && wordAt >= namedTransitionStart(window())
        val silence = at - closeCueAt in 0..850 && closeCueAt >= transitionStart(window()) && at >= protectUntil
        val result = when {
            at - endedAt >= scaled(1100) && cameraReading(CameraPose.Sit, at) &&
                (currentVision?.changedAt ?: 0) > endedAt -> "پایان سجده با تصویر"
            takbir -> "تکبیر"
            silence -> "سکوت پس از ذکر نزدیک"
            at >= requireNotNull(clock.deadline) -> "گذار زمانی"
            else -> return null
        }
        finalSajdaDone = true
        return result
    }

    fun manualFinalSajda(): Boolean {
        if (!visualPriority || !finalSajdaActive) return false
        finalSajdaDone = true
        return true
    }

    fun measuredPartAt(at: Long): FirstInterval? = when {
        first.isEmpty() || finished || isQunutActive(at) -> null
        phase == 1 && completed in 0..1 ->
            if (surahStarted < 0 && at - maxOf(endedAt, hamdStarted) < duration(FirstInterval.Hamd)) FirstInterval.Hamd
            else if (completed == 0) FirstInterval.Tawhid else FirstInterval.SecondSurah
        phase == 0 && completed == 1 ->
            if (at - endedAt < secondSajda()) FirstInterval.SecondProstration
            else FirstInterval.Stand
        else -> null
    }

    val expected get() = if (finished) "" else stages[phase]

    fun voice(at: Long, strength: Float, timbre: Float = 0f) {
        if (strength < .48f) return
        if (peakedAt >= 0 && at - peakedAt < 280) return
        peakedAt = at
        peaked = strength
        peaks.addLast(at to timbre)
        while (peaks.isNotEmpty() && at - peaks.first().first > 4400) peaks.removeFirst()
    }

    fun isQunutActive(at: Long) = secondStanding &&
        (if (visualPriority) qunutStarted >= 0 else at >= qunutStart(window()))

    fun recitationConfirmed(part: FirstInterval) = when (part) {
        FirstInterval.Hamd -> hamdStarted >= 0
        FirstInterval.Tawhid, FirstInterval.SecondSurah -> surahStarted >= 0
        else -> false
    }

    fun timedFallback(at: Long): Guess? {
        if (finished || at < heldUntil) return null
        val deadlineReached = explicitFloorDeadline()?.let { at >= it } == true
        if (at - endedAt < (floorLimits[currentFloorPeriod()]?.min ?: 0L)) return null
        val window = window()
        val dwell = at - endedAt
        if (visualPriority) {
            if (at < visualDeadline(at)) return null
        } else if (!deadlineReached && (at < fallbackDeadline(window) || cameraVeto(at) || videoHold &&
            currentVision?.let { at - it.at in 0..550 } == true)) return null
        val guess = Guess(at, phase, stages[phase], 0f, 0f, 0f, window.weight(dwell),
            false, false, dwell = dwell, timed = true, pace = speed)
        diagnostic = ""
        future.clear()
        commit(Step(guess, null))
        return guess
    }

    private fun visualWait(expected: CameraPose, at: Long): String {
        val cue = currentVision?.takeIf { at - it.at in 0..550 }
        val seen = cue?.pose
        return when {
            cue == null -> "تصویر تازه در دسترس نیست · منتظر ${expected.title}"
            seen == null -> "تصویر نامطمئن · منتظر ${expected.title}"
            seen != expected -> "دوربین: ${seen.title} · منتظر ${expected.title}"
            else -> "در حال تأیید ${expected.title} با دوربین"
        }
    }

    private fun quickVisual(cue: VisualCue?, at: Long): Boolean =
        cue != null && cue.model in setOf("نمونهٔ راهنما", "الگوی آموخته‌شده") && cue.usable && cue.confidence >= .86f &&
            cue.pose in listOf(CameraPose.Sajda, CameraPose.Sit, CameraPose.Stand) &&
            cue.stableFor >= 370 && at - cue.at in 0..500

    private fun visualTransition(now: Long): Guess? {
        val cue = currentVision
        val dwell = now - endedAt
        val impact = peakedAt >= endedAt && now - peakedAt in 0..1100 && peaked >= .64f
        val guidedImpact = impact && cue != null && cue.model in setOf("نمونهٔ راهنما", "الگوی آموخته‌شده") && cue.usable &&
            now - cue.at in 0..550 && cue.stableFor >= 425 && cue.confidence >= .86f &&
            abs(cue.changedAt - peakedAt) <= 1100
        val fast = quickVisual(cue, now) && (phase in 2..5 || phase == 0 && completed > 0)
        val seen = cue?.pose?.takeIf { cameraReading(it, now) || guidedImpact || fast }
        if (phase == 0 && completed == 2 && seen == CameraPose.Sit &&
            cue.changedAt > endedAt && middleSitAt < 0) middleSitAt = cue.changedAt

        val lastVisual = past.lastOrNull()?.guess?.visualAt ?: -1
        val changed = cue != null && cue.changedAt > maxOf(endedAt, lastVisual)
        val freshWord = word?.takeIf { now - wordAt in 0..2300 && wordAt >= endedAt }
        val raisedHands = opening && !iqamaActive(now) && changed && cue?.pose == CameraPose.Takbir &&
            cue.stableFor >= 260 && now - cue.at in 0..650
        val started = lexicalStart || (word == PrayerWord.Takbir && now - wordAt in 0..9500 && !iqamaActive(now))
        val targetPose = CameraPose.fromStage(phase)

        if (secondStanding && seen == CameraPose.Qunut && changed && qunutStarted < 0) {
            qunutStarted = cue.changedAt
            protect(now, PrayerWord.Qunut)
        }
        val audioMatches = when (phase) {
            0 -> if (opening) started else freshWord in listOf(PrayerWord.Rising, PrayerWord.Recitation)
            1 -> freshWord == PrayerWord.Bow
            2 -> freshWord == PrayerWord.Rise
            3, 5 -> freshWord == PrayerWord.Prostration
            else -> freshWord == PrayerWord.Takbir && now - closeCueAt in 0..950
        }
        val reconciledOpen = opening && seen == CameraPose.Stand && !iqamaActive(now) &&
            dwell >= 7500 && (iqamaEnded || cue.stableFor >= 1800)
        val startPulse = opening && impact && cue?.model == "نمونهٔ راهنما" &&
            seen == CameraPose.Stand && !iqamaActive(now) && dwell >= 1500
        val afterTashahhud = middleSitAt < 0 || now - middleSitAt >= 11_000
        val canExit = afterTashahhud && (!thirdStanding || dwell >= 4500)
        val direct = raisedHands || seen == targetPose && canExit &&
            (if (opening) started || reconciledOpen || startPulse else changed && dwell >= (if (fast) 400 else 650))
        val strongAudio = canExit && audioMatches && (opening || dwell >= maxOf(1000L,
            baseWindow().mean.atPace(speed.coerceAtMost(125)) * 55 / 100)) &&
            !cameraVeto(now) && (seen == null || seen == targetPose)
        val offset = if (future.isEmpty() && changed && cue != null && (cue.stableFor >= 750 || fast) && canExit &&
            !cameraVeto(now)) recoveryOffset(seen, dwell, freshWord, fast) else 0

        if ((!direct && !strongAudio && offset == 0) || future.isNotEmpty()) {
            diagnostic = if (iqamaActive(now)) "اقامه شنیده شد · منتظر تکبیر آغاز"
                else if (opening && seen == CameraPose.Stand) "قیام دیده شد · بررسی آغاز نماز"
                else visualWait(targetPose, now)
            return null
        }
        if (offset > 0) {
            val previousEnd = endedAt
            repeat(offset) { index ->
                val estimate = previousEnd + dwell * (index + 1) / (offset + 1)
                val missing = Guess(estimate, phase, stages[phase], 0f, 0f, 0f, 0f, false, false,
                    words = "گذار جاافتاده · بازسازی از ترتیب نماز", timed = true, pace = speed)
                recoveredSteps.add(missing)
                commit(Step(missing, null))
            }
        }
        val observed = direct || offset > 0
        val wasOpening = opening && offset == 0
        val words = when {
            offset > 0 -> "تصویر · ${seen?.title} · همگام‌سازی پس از ${offset} گذار"
            reconciledOpen && !started -> "تصویر · قیام پایدار و زمان شروع"
            raisedHands -> "تصویر · بالا بردن هر دو دست در آغاز"
            observed -> "تصویر · ${seen?.title}" + when {
                audioMatches -> " و ${freshWord?.title ?: "نشانهٔ صوتی"}"
                guidedImpact || startPulse -> " و پالس گفتار"
                else -> ""
            }
            else -> freshWord?.title ?: "نشانهٔ صوتی شروع"
        }
        val guess = Guess(now, phase, stages[phase], if (observed) cue?.confidence ?: .84f else .80f,
            cue?.motion ?: 0f, if (audioMatches) .85f else if (guidedImpact || startPulse) peaked else 0f,
            window().weight(now - endedAt),
            false, false, words = words, dwell = now - endedAt, pace = speed,
            visualAt = cue?.at?.takeIf { observed })
        diagnostic = ""
        val physicalStart = when {
            offset > 0 -> null
            wasOpening -> now
            observed -> cue?.changedAt
            else -> wordAt.takeIf { it >= endedAt }
        }
        commit(Step(guess, null, physicalStart))
        return guess
    }

    private fun recoveryOffset(seen: CameraPose?, dwell: Long, heard: PrayerWord?, fast: Boolean): Int {
        if (seen == null || seen == CameraPose.Qunut) return 0
        // Stand repeats twice per rak‘ah and both prostrations look alike.
        // Skip to a repeated pose only where the local order disambiguates it.
        val expected = CameraPose.fromStage(phase)
        val previous = past.lastOrNull()?.guess?.stage?.let(CameraPose::fromStage)
        if (seen == expected || seen == previous && !(phase == 5 && seen == CameraPose.Stand)) return 0
        val allowed = when (seen) {
            CameraPose.Bow -> phase in setOf(0, 5)
            CameraPose.Sajda -> phase in 1..2
            CameraPose.Sit -> phase == 3
            CameraPose.Stand -> phase == 5
            CameraPose.Qunut, CameraPose.Takbir -> false
        }
        if (!allowed) return 0
        val maxLost = if (opening && seen == CameraPose.Bow) 1 else 2
        val limit = (target - completed) * stages.size - phase - 1
        val distance = (1..minOf(maxLost, limit)).firstOrNull {
            CameraPose.fromStage((phase + it) % stages.size) == seen
        } ?: return 0
        val supports = seen == CameraPose.Bow && heard == PrayerWord.Bow ||
            seen == CameraPose.Sajda && heard == PrayerWord.Prostration
        val minimum = when {
            opening -> 6500L
            fast && phase in 2..3 && seen in listOf(CameraPose.Sajda, CameraPose.Sit) -> 550L
            supports -> 1100L
            else -> maxOf(1700L, baseWindow().mean.atPace(speed.coerceAtMost(125)) * 33 / 100)
        }
        return distance.takeIf { dwell >= minimum } ?: 0
    }

    fun update(e: Evidence, vector: Motion?): Guess? {
        val now = e.elapsed
        if (finished) return null
        currentVision = e.visual
        videoHold = false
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
        val moving = e.motion > (if (wrist) .34f else .24f) ||
            (!floor && drift > (if (wrist) .028f else .022f))
        if (moving) {
            if (movedAt < 0 || now - previousMove > 850) movedAt = now
            previousMove = now
            quietAt = -1
        } else if (quietAt < 0) quietAt = now
        val stable = quietAt >= 0 && now - quietAt >= (if (wrist) 540 else 430)
        if (now < heldUntil || now - endedAt < (floorLimits[currentFloorPeriod()]?.min ?: 0L)) return null
        if (visualPriority) return visualTransition(now)
        if (!floor && rebase) {
            if (!stable || vector == null) return null
            settled = vector
            rebase = false
            movedAt = -1
        }
        val angle = if (vector != null) settled?.angle(vector) ?: 0f else 0f
        val recentMove = movedAt >= 0 && now - previousMove <= 1600 && previousMove - movedAt >= (if (wrist) 170 else 120)
        val reference = when (phase) { 2 -> references[0]; 5 -> references[3]; else -> references[phase] }
        val fit = if (reference != null && vector != null) (1f - reference.angle(vector) / 46f).coerceIn(0f, 1f) else .40f
        val pocket = !wrist && (e.near == true || e.dark == true)
        val nearby = reference != null && fit >= .62f
        val movement = if (!floor && stable && recentMove)
            ((angle - (if (wrist) 9 else 4)) / (if (wrist) 34f else 24f)).coerceIn(0f, 1f) * (.79f + .17f * fit + if (pocket) .04f else 0f) else 0f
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
        val visualPose = e.visual
        val imageChanged = floor && visualPose != null && visualPose.changedAt > endedAt &&
            now - visualPose.changedAt in 0..2300 && !moving
        if (secondStanding && imageChanged && qunutStarted < 0 && now >= earliestBowAfterReading(window) &&
            cameraReading(CameraPose.Qunut, now, .78f) && (visualPose?.stableFor ?: 0) >= 660) {
            qunutStarted = now
            protect(now, PrayerWord.Qunut)
        }
        if (!opening && future.isEmpty() && imageChanged && dwell >= scaled(1100) &&
            (phase != 1 || if (secondStanding) now >= earliestBowAfterReading(window)
                else dwell >= (readingEnd(window) - endedAt) / 3)) {
            val nextPose = CameraPose.fromStage(phase)
            if (cameraReading(nextPose, now, .83f)) {
                val guess = Guess(now, phase, stages[phase], .86f, movement, voice, timing,
                    false, pocket, words = "تصویر · ${nextPose.title}", dwell = dwell, pace = speed)
                diagnostic = ""
                commit(Step(guess, vector.takeIf { !floor && movement >= .34f }))
                return guess
            }
        }
        if (!opening && cameraVeto(now)) {
            diagnostic = "وتوی تصویر · وضعیت فعلی ادامه دارد"
            candidateAfter = null
            return null
        }
        if (!opening && imageChanged && visualPose?.usable == true && visualPose.stableFor < 300) {
            videoHold = true
            diagnostic = "منتظر تثبیت تصویر"
            return null
        }
        val heard = word?.takeIf { now - wordAt in 0..(if (opening) 9500L else 2400L) }
        val triple = tasbih.size >= 3 && now - tasbih.last() in 0..2200
        val recovered = when (phase) {
            1 -> heard == PrayerWord.Bow || triple && !secondStanding
            3, 5 -> heard == PrayerWord.Prostration || triple
            else -> false
        }
        val salawatEnded = lastSalawat >= endedAt && now - protectUntil in 0..1100
        val earlyGate = transitionStart(window)
        val namedGate = namedTransitionStart(window)
        val freshForPhase = wordAt >= namedGate - 230
        val confirmedBowDuringQunut = secondStanding && heard == PrayerWord.Bow &&
            wordAt >= earliestBowAfterReading(window)
        val contextWord = heard == PrayerWord.Rise && phase == 2 ||
            (heard == PrayerWord.Rising || heard == PrayerWord.Recitation) && phase == 0 && completed > 0
        val explicit = opening && (heard == PrayerWord.Takbir || lexicalStart) ||
            recovered || contextWord && freshForPhase
        if ((confirmedBowDuringQunut || explicit &&
                (opening || recovered && now >= earlyGate || contextWord && now >= namedGate)) && future.isEmpty()) {
            val label = when {
                recovered && triple && heard != PrayerWord.Bow -> "سه سبحان‌الله · تأیید دیرهنگام"
                recovered -> "${heard?.title} · تأیید دیرهنگام"
                lexicalStart -> PrayerWord.Recitation.title
                else -> heard?.title.orEmpty()
            }
            val eventAt = if (opening) wordAt.coerceIn(endedAt, now) else now
            val guess = Guess(eventAt, phase, stages[phase], .86f, movement, .88f, timing,
                triple, pocket, words = "$label · $wordSource", dwell = eventAt - endedAt, pace = speed)
            diagnostic = ""
            commit(Step(guess, vector.takeIf { movement >= .34f },
                wordAt.takeIf { !recovered && it >= endedAt }))
            return guess
        }
        val freshTakbir = heard == PrayerWord.Takbir && freshForPhase
        if (now < protectUntil && !freshTakbir) {
            diagnostic = "ذکر ادامهٔ موضع را تأیید می‌کند"
            candidateAfter = null
            return null
        }
        val visualAgreement = floor && !moving && now >= earlyGate &&
            (!secondStanding || now >= qunutEnd(window)) &&
            !opening && future.isEmpty() && voice >= .59f &&
            e.visual?.let { it.at > endedAt && now - it.at in 0..1200 &&
                it.supports(phase) && peakedAt >= endedAt && abs(it.at - peakedAt) <= 950 } == true
        if (visualAgreement) {
            val clue = "تغییر تصویر و پالس گفتار"
            val guess = Guess(now, phase, stages[phase], .79f, 0f, voice, timing,
                false, pocket, words = clue, dwell = dwell, pace = speed)
            diagnostic = ""
            commit(Step(guess, null))
            return guess
        }
        val quietAfterSalawat = floor && stable && e.sound <= maxOf(.003f, e.noise * 1.65f) && e.voice < .22f
        if (salawatEnded && phase in listOf(2, 4, 0) && !opening && now >= earlyGate &&
            (closeSajda || movement >= .32f || heard == PrayerWord.Takbir ||
                quietAfterSalawat && dwell >= window.mean * 9 / 10)) {
            val guess = Guess(now, phase, stages[phase], .78f, movement, voice, timing,
                false, pocket, words = "مکث پس از صلوات", dwell = dwell, pace = speed)
            diagnostic = ""
            future.clear()
            commit(Step(guess, vector.takeIf { movement >= .34f }))
            return guess
        }
        val lexical = closeSajda || freshTakbir || contextWord && freshForPhase
        if (freshTakbir && now >= namedGate && future.isEmpty() && !opening &&
            (floor && !moving || movement >= .20f || stable && now - wordAt >= 420)) {
            val guess = Guess(now, phase, stages[phase], .80f, movement, .87f, timing,
                false, pocket, words = "${PrayerWord.Takbir.title} · $wordSource", dwell = dwell, pace = speed)
            diagnostic = ""
            commit(Step(guess, vector.takeIf { movement >= .34f }, wordAt))
            return guess
        }
        val postureWords = heard in setOf(PrayerWord.Recitation, PrayerWord.Bow, PrayerWord.Prostration, PrayerWord.Tasbih, PrayerWord.TasbihSequence)
        val bonus = if (lexical) .16f else 0f
        val rhythm = if (repeated && phase in listOf(2,4,0)) .07f else 0f
        val score = if (opening && !floor && stable && vector != null) .75f else if (floor)
            (.81f * voice * voiceWeight + .16f * timing + rhythm + bonus)
        else (.70f * movement * motionWeight + .31f * voice * voiceWeight + .16f * timing + bonus + rhythm)
        val readiness = when {
            !opening && now < earlyGate -> "حداقل مکث"
            !opening && dwell < window.mean && !lexical &&
                (floor || movement < .62f || voice < .60f && !nearby) -> "منتظر قرینهٔ قوی‌تر برای گذار زودهنگام"
            opening && dwell < window.min -> "حداقل مکث"
            opening && wordsEnabled -> "منتظر تکبیر یا بسم‌الله"
            floor && wordsEnabled && !lexical -> "قرینهٔ واژگانی برای تغییر کافی نیست"
            secondStanding && (now < qunutEnd(window) || wordsEnabled && !lexical &&
                (floor || movement < .62f)) -> "منتظر تکبیر پایان قنوت یا ذکر رکوع"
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
        val strongMotion = movement >= (if (wrist) .62f else .56f)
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
            repeated, pocket, words = when {
                closeSajda -> "سکوت پس از ذکر نزدیک سجده"
                lexical && heard != null -> "${heard.title} · $wordSource"
                movement >= .29f && voice >= .60f -> "حرکت و پالس گفتار"
                movement >= .29f -> if (wrist) "چرخش و سکون مچ" else "تغییر زاویه و سکون"
                voice > 0f -> "پالس گفتار"
                else -> "پایداری حسگر حرکت"
            }, dwell = dwell, pace = speed)
        future.clear()
        commit(Step(accepted, vector))
        return accepted
    }
}
