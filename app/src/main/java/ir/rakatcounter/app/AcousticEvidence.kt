package ir.rakatcounter.app

import android.media.AudioRecord
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread
import kotlin.math.*

internal data class Acoustic(val level: Float, val noise: Float, val voice: Float, val peak: Float, val timbre: Float = 0f)

internal data class Utterance(val pcm: ByteArray, val started: Long, val ended: Long)

internal class AcousticEvidence(private val segment: ((Utterance) -> Unit)? = null, private val update: (Acoustic) -> Unit) {
    @Volatile private var active = true
    fun stop() { active = false }

    fun start() = thread(name = "acoustic-evidence") {
        val input = runCatching { createRecorder() }.getOrNull() ?: return@thread
        val frame = ShortArray(640)
        val history = ArrayDeque<Float>()
        var floor = .006f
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
        var speechStart = 0L
        var lastVoicedAt = 0L
        val speech = if (segment != null) ByteArrayOutputStream() else null
        try {
            input.startRecording()
            while (active && input.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING) == frame.size) {
                index++
                var power = 0.0
                var slope = 0.0
                for (i in 2 until frame.size step 2) {
                    val x = frame[i] / 32768.0
                    val d = x - frame[i-2] / 32768.0
                    power += x*x
                    slope += d*d
                }
                val rms = sqrt(power / 319).toFloat()
                history.addLast(rms)
                if (history.size > 45) history.removeFirst()
                if (index % 5 == 0) floor = history.sorted()[(history.size - 1) / 5].coerceAtLeast(.0012f)
                var harmonic = 0.0
                bestLag = 0
                if (rms > floor * 1.6 && power > 0 && slope / power < .83) {
                    for (lag in 38..176 step 3) {
                        var a = 0.0
                        var b = 0.0
                        var c = 0.0
                        for (i in 176 until frame.size step 4) {
                            val x = frame[i].toDouble()
                            val y = frame[i-lag].toDouble()
                            a += x*y; b += x*x; c += y*y
                        }
                        if (b*c > 0) {
                            val correlation = a / sqrt(b*c)
                            if (correlation > harmonic + .015) { harmonic = correlation; bestLag = lag }
                        }
                    }
                }
                val voiced = harmonic > .54 && rms > max(.0025f, floor * 1.7f)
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
                if (speech != null && (voiced || speech.size() > 0)) {
                    if (voiced) {
                        lastVoicedAt = SystemClock.elapsedRealtime()
                        if (speechFrames++ == 0) speechStart = lastVoicedAt - 40
                    }
                    for (value in frame) { speech.write(value.toInt() and 255); speech.write(value.toInt() ushr 8 and 255) }
                    if (gap >= 6 || speech.size() >= rate * 10) {
                        if (speechFrames >= 5) segment?.invoke(Utterance(speech.toByteArray(), speechStart, lastVoicedAt))
                        speech.reset()
                        speechFrames = 0
                    }
                }
                var peak = 0f
                if (cooldown > 0) cooldown--
                if (onset && voiceFrames >= 3 && cooldown == 0 && index >= 20) {
                    peak = strength
                    onset = false
                    cooldown = 10
                    voiceFrames = 0
                    strength = 0f
                }
                if (index - lastStart > 7) { voiceFrames = 0; strength = 0f }
                envelope = max(rms, envelope * .82f)
                update(Acoustic(envelope, floor, harmonic.toFloat(), peak, bestLag / 176f))
            }
        } catch (_: RuntimeException) {
            // Motion remains available when the microphone is interrupted.
        } finally { input.release() }
    }
}
