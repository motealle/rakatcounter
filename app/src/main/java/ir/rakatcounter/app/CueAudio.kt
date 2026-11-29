package ir.rakatcounter.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.*

internal enum class Cue(val label: String) {
    Takbir("الله‌اکبر"), Rise("سمع الله لمن حمده")
}

internal class CueClips(context: Context) {
    private val directory = context.filesDir
    private fun file(cue: Cue) = File(directory, "cue-${cue.name}.pcm")
    fun ready() = Cue.entries.all { file(it).exists() }

    fun input(cue: Cue): ShortArray? = runCatching {
        val bytes = file(cue).readBytes()
        require(bytes.size in 6400..96000 && bytes.size % 2 == 0)
        ShortArray(bytes.size / 2).also {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
        }
    }.getOrNull()

    fun save(cue: Cue, pcm: ShortArray) {
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        val staging = File(directory, file(cue).name + ".pending")
        staging.writeBytes(bytes.array())
        check(staging.renameTo(file(cue)))
    }
}

internal const val rate = 16000
private const val frameSize = 320

internal fun createRecorder(): AudioRecord {
    val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    return AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, frameSize * 8))
}

internal fun recordCue(): ShortArray? {
    val input = createRecorder()
    val raw = ShortArray(rate * 3)
    var size = 0
    try {
        input.startRecording()
        while (size < raw.size) {
            val count = input.read(raw, size, raw.size - size)
            if (count <= 0) break
            size += count
        }
    } finally { input.release() }
    var first = -1
    var last = 0
    for (start in 0 until size - frameSize step frameSize) {
        if (level(raw, start, frameSize) > .014) {
            if (first < 0) first = start
            last = start + frameSize
        }
    }
    if (first < 0 || last - first < 3200) return null
    return raw.copyOfRange(maxOf(0, first - frameSize), minOf(size, last + frameSize))
}

private fun level(pcm: ShortArray, offset: Int = 0, count: Int = pcm.size): Double =
    sqrt((offset until offset + count).sumOf { i -> (pcm[i] / 32768.0).pow(2) } / count)

private val bands = intArrayOf(300, 450, 650, 900, 1250, 1750, 2450, 3400)
private val window = DoubleArray(frameSize) { 0.5 - 0.5 * cos(2 * PI * it / (frameSize - 1)) }
private val coefficients = bands.map { 2 * cos(2 * PI * it / rate) }

private fun spectrum(samples: ShortArray, offset: Int): DoubleArray {
    val vector = DoubleArray(bands.size) { band ->
        val coefficient = coefficients[band]
        var recent = 0.0
        var before = 0.0
        for (frame in 0 until frameSize) {
            val value = samples[offset + frame] / 32768.0 * window[frame] + coefficient * recent - before
            before = recent
            recent = value
        }
        ln(1e-7 + maxOf(0.0, recent * recent + before * before - coefficient * recent * before))
    }
    val center = vector.average()
    return DoubleArray(vector.size) { vector[it] - center }
}

private fun features(pcm: ShortArray): List<DoubleArray> =
    (0..pcm.size - frameSize step frameSize).filter { level(pcm, it, frameSize) > .012 }
        .map { spectrum(pcm, it) }

private fun distance(first: List<DoubleArray>, second: List<DoubleArray>): Double {
    if (first.size < 10 || second.size < 10 || first.size !in (second.size / 2)..(second.size * 2)) return Double.POSITIVE_INFINITY
    var previous = DoubleArray(second.size + 1) { Double.POSITIVE_INFINITY }
    previous[0] = 0.0
    for (left in first) {
        val current = DoubleArray(second.size + 1) { Double.POSITIVE_INFINITY }
        for (i in second.indices) {
            val right = second[i]
            val cost = sqrt(left.indices.sumOf { (left[it] - right[it]).pow(2) } / left.size)
            current[i + 1] = cost + minOf(previous[i], previous[i + 1], current[i])
        }
        previous = current
    }
    return previous.last() / maxOf(first.size, second.size)
}

internal class CueListener(clips: CueClips, private val onMatch: (Cue?) -> Unit) {
    private val templates = Cue.entries.mapNotNull { cue -> clips.input(cue)?.let { cue to features(it) } }
    @Volatile private var live = false

    fun start() {
        if (templates.size != Cue.entries.size) return
        live = true
        thread(name = "local-cue-listener") {
            val input = runCatching { createRecorder() }.getOrNull() ?: return@thread
            try {
                input.startRecording()
                val frame = ShortArray(frameSize)
                val utterance = ArrayList<ShortArray>()
                var silence = 0
                while (live) {
                    if (input.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING) != frame.size) break
                    if (level(frame) > .018) {
                        utterance.add(frame.copyOf())
                        silence = 0
                    } else if (utterance.isNotEmpty()) silence++
                    if (silence < 8 && utterance.size < 120) continue
                    if (utterance.size in 10..119) {
                        val samples = ShortArray(utterance.size * frameSize)
                        utterance.forEachIndexed { i, block -> block.copyInto(samples, i * frameSize) }
                        val heard = features(samples)
                        val ranked = templates.map { (cue, template) -> cue to distance(heard, template) }
                            .sortedBy { it.second }
                        val best = ranked.first()
                        onMatch(best.first.takeIf { best.second < 1.65 && ranked[1].second - best.second > .35 })
                    }
                    utterance.clear()
                    silence = 0
                }
            } catch (_: RuntimeException) {
                // Motion counting continues if capture is interrupted.
            } finally { input.release() }
        }
    }

    fun stop() { live = false }
}

internal fun AudioManager.bluetoothOutputs(): List<AudioDeviceInfo> =
    getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
        it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP || it.type == AudioDeviceInfo.TYPE_HEARING_AID ||
            (Build.VERSION.SDK_INT >= 31 && (it.type == AudioDeviceInfo.TYPE_BLE_HEADSET ||
                it.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
    }

internal class RoutedCueOutput(
    private val manager: AudioManager, private val deviceId: Int, private val bluetooth: Boolean = true
) {
    private fun candidates() = if (bluetooth) manager.bluetoothOutputs()
        else manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }

    @Volatile private var playing: AudioTrack? = null
    @Volatile private var generation = 0
    fun mute() {
        generation++
        runCatching { playing?.setVolume(0f) }
    }

    fun play(clip: ShortArray, onResult: (Boolean) -> Unit) {
        val ticket = ++generation
        thread(name = "bluetooth-cue") {
            val ok = runCatching { stream(clip, ticket) }.getOrDefault(false)
            onResult(ok)
        }
    }

    private fun stream(clip: ShortArray, ticket: Int): Boolean {
        val device = candidates().firstOrNull { it.id == deviceId } ?: return false
        val output = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(1280, AudioTrack.getMinBufferSize(rate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
            .setTransferMode(AudioTrack.MODE_STREAM).build()
        fun routed() = generation == ticket && output.routedDevice?.id == deviceId
        fun available() = candidates().any { it.id == deviceId }
        val routing = android.media.AudioRouting.OnRoutingChangedListener {
            if (!routed()) runCatching { output.setVolume(0f) }
        }
        try {
            playing = output
            output.addOnRoutingChangedListener(routing, Handler(Looper.getMainLooper()))
            if (!output.setPreferredDevice(device)) return false
            output.setVolume(0f)
            output.play()
            val silence = ShortArray(frameSize)
            repeat(20) {
                if (!routed() && generation == ticket && available()) output.write(silence, 0, silence.size)
            }
            if (!routed() || !available()) return false
            output.setVolume(0.85f)
            var offset = 0
            while (offset < clip.size) {
                if (!routed() || !available()) return false
                val written = output.write(clip, offset, minOf(frameSize, clip.size - offset))
                if (written <= 0) return false
                offset += written
            }
            repeat(10) {
                if (!routed() || !available()) return false
                output.write(silence, 0, silence.size)
            }
            return true
        } finally {
            if (playing === output) playing = null
            output.removeOnRoutingChangedListener(routing)
            output.setVolume(0f)
            runCatching { output.pause(); output.flush() }
            output.release()
        }
    }
}
