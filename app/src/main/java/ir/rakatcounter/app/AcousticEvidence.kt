package ir.rakatcounter.app

import android.media.AudioRecord
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.math.*

internal data class Acoustic(val level: Float, val noise: Float, val voice: Float, val peak: Float, val timbre: Float = 0f)


internal class AcousticEvidence(
    private val segment: ((Utterance) -> Unit)? = null,
    private val captureAllowed: (Long) -> Boolean = { true },
    private val record: ((ShortArray, Long) -> Unit)? = null,
    private val update: (Acoustic) -> Unit
) {
    @Volatile private var active = true
    fun stop() { active = false }

    fun start() = thread(name = "acoustic-evidence") {
        val input = runCatching { createRecorder() }.getOrNull() ?: return@thread
        val frame = ShortArray(640)
        val history = ArrayDeque<Float>()
        var floor = .0025f
        var envelope = 0f
        var voiceFrames = 0
        var strength = 0f
        var cooldown = 0
        var lastStart = -1
        var index = 0
        var gap = 5
        var onset = true
        var bestLag: Int
        var speechFrames = 0
        var speechGap = 0
        var speechStart = 0L
        var lastVoicedAt = 0L
        val preroll = ArrayDeque<ShortArray>(3)
        val worker = segment?.let {
            ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(2),
                { task -> Thread(task, "speech-classification") }, ThreadPoolExecutor.DiscardOldestPolicy())
        }
        val speech = if (segment != null) ByteArrayOutputStream() else null
        fun ByteArrayOutputStream.append(samples: ShortArray) {
            for (value in samples) {
                write(value.toInt() and 255)
                write(value.toInt() ushr 8 and 255)
            }
        }
        try {
            input.startRecording()
            while (active && input.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING) == frame.size) {
                index++
                val frameEnd = SystemClock.elapsedRealtime()
                record?.invoke(frame, frameEnd - 40)
                if (!captureAllowed(frameEnd - 40)) {
                    speech?.reset()
                    preroll.clear()
                    speechFrames = 0
                    voiceFrames = 0
                    gap = 6
                    onset = true
                    strength = 0f
                    envelope *= .72f
                    update(Acoustic(envelope, floor, 0f, 0f))
                    continue
                }
                val dc = frame.average() / 32768.0
                var power = 0.0
                var slope = 0.0
                for (i in 2 until frame.size step 2) {
                    val x = frame[i] / 32768.0 - dc
                    val d = x - (frame[i-2] / 32768.0 - dc)
                    power += x*x
                    slope += d*d
                }
                val rms = sqrt(power / 319).toFloat()
                history.addLast(rms)
                if (history.size > 45) history.removeFirst()
                if (index % 5 == 0) floor = history.sorted()[(history.size - 1) / 5].coerceAtLeast(.0009f)
                var harmonic = 0.0
                bestLag = 0
                if (rms > floor * 1.32 && power > 0 && slope / power < 1.08) {
                    for (lag in 34..190 step 3) {
                        var a = 0.0
                        var b = 0.0
                        var c = 0.0
                        for (i in 192 until frame.size step 4) {
                            val x = frame[i] / 32768.0 - dc
                            val y = frame[i-lag] / 32768.0 - dc
                            a += x*y; b += x*x; c += y*y
                        }
                        if (b*c > 0) {
                            val correlation = a / sqrt(b*c)
                            if (correlation > harmonic + .015) { harmonic = correlation; bestLag = lag }
                        }
                    }
                }
                val voiced = harmonic > .52 && rms > max(.0018f, floor * 1.50f)
                if (!voiced) {
                    gap++
                    if (gap >= 3) onset = true
                    if (gap >= 2) { voiceFrames = 0; strength = 0f }
                } else {
                    gap = 0
                    if (voiceFrames == 0) lastStart = index
                    voiceFrames++
                    strength = max(strength, (.43 + harmonic*.28 + ((rms/floor-2)/9).coerceIn(0f, .27f)).toFloat())
                }
                val audible = rms > max(.0011f, floor * 1.40f) ||
                    speechFrames > 0 && rms > max(.0009f, floor * 1.18f)
                if (speech != null && (audible || speech.size() > 0)) {
                    speechGap = if (audible) 0 else speechGap + 1
                    if (audible) {
                        lastVoicedAt = frameEnd
                        if (speechFrames++ == 0) {
                            speechStart = frameEnd - (preroll.size + 1) * 40L
                            preroll.forEach { speech.append(it) }
                            preroll.clear()
                        }
                    }
                    speech.append(frame)
                    if (speechGap >= 4 || speech.size() >= rate * 16) {
                        if (speechFrames >= 3 && lastVoicedAt - speechStart >= 180) {
                            val bytes = speech.toByteArray()
                            val useful = (bytes.size - speechGap * frame.size * 2).coerceAtLeast(0)
                            val utterance = Utterance(bytes.copyOf(useful), speechStart, lastVoicedAt)
                            worker?.execute { if (active) segment?.invoke(utterance) }
                        }
                        speech.reset()
                        speechFrames = 0
                    }
                } else if (speech != null) {
                    if (preroll.size == 3) preroll.removeFirst()
                    preroll.addLast(frame.copyOf())
                }
                var peak = 0f
                if (cooldown > 0) cooldown--
                if (onset && voiceFrames >= 3 && cooldown == 0 && index >= 5) {
                    peak = strength
                    onset = false
                    cooldown = 10
                    voiceFrames = 0
                    strength = 0f
                }
                if (index - lastStart > 7) { voiceFrames = 0; strength = 0f }
                envelope = max(rms, envelope * .82f)
                update(Acoustic(envelope, floor, harmonic.toFloat(), peak, bestLag / 190f))
            }
        } catch (_: RuntimeException) {
            // Motion remains available when the microphone is interrupted.
        } finally {
            worker?.shutdownNow()
            input.release()
        }
    }
}
