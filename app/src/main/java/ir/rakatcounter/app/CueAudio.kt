package ir.rakatcounter.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread
import kotlin.math.*

internal enum class Cue(val label: String) {
    Takbir("تکبیر عمومی"), Rise("سمع الله لمن حمده"),
    Bow("تکبیر پیش از رکوع"), Sajda("تکبیر پیش از سجده"),
    Sit("تکبیر هنگام نشستن"), Stand("بحول الله و قوته اقوم و اقعد");

    companion object { val required = listOf(Takbir, Rise) }
}

internal enum class DetectionVoice(val title: String) {
    Takbir("تکبیرةالاحرام تشخیص داده شد"), Stand("قیام تشخیص داده شد"), Bow("رکوع تشخیص داده شد"),
    Sit("قعود تشخیص داده شد"), Sajda("سجده تشخیص داده شد"), Qunut("قنوت تشخیص داده شد");

    companion object {
        fun forPose(pose: CameraPose) = valueOf(pose.name)
    }
}

internal class CueClips(context: Context) {
    private val directory = context.filesDir
    private fun file(name: String) = File(directory, "$name.pcm")
    fun ready() = Cue.required.all { input(it) != null }
    fun input(cue: Cue) = input("cue-${cue.name}")
    fun save(cue: Cue, pcm: ShortArray) = save("cue-${cue.name}", pcm)
    fun announcement(voice: DetectionVoice) = input("announcement-${voice.name}")
    fun saveAnnouncement(voice: DetectionVoice, pcm: ShortArray) = save("announcement-${voice.name}", pcm)

    fun sample(word: PrayerWord) = input("sample-${word.name}")
    fun saveSample(word: PrayerWord, pcm: ShortArray) = save("sample-${word.name}", pcm)

    private fun input(name: String): ShortArray? = runCatching {
        val bytes = file(name).readBytes()
        require(bytes.size in 6400..160000 && bytes.size % 2 == 0)
        ShortArray(bytes.size / 2).also {
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
        }
    }.getOrNull()

    private fun save(name: String, pcm: ShortArray) {
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        bytes.asShortBuffer().put(pcm)
        val staging = File(directory, file(name).name + ".pending")
        staging.writeBytes(bytes.array())
        check(staging.renameTo(file(name)))
    }
}

internal const val rate = 16000
private const val frameSize = 320

internal fun createRecorder(): AudioRecord {
    val minimum = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
    return AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO,
        AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, frameSize * 8))
}

internal fun recordCue(seconds: Int = 3, keepRecording: () -> Boolean = { true }): ShortArray? {
    val input = createRecorder()
    val raw = ShortArray(rate * seconds)
    var size = 0
    try {
        input.startRecording()
        while (size < raw.size && keepRecording()) {
            val count = input.read(raw, size, minOf(640, raw.size - size))
            if (count <= 0) break
            size += count
        }
    } finally { input.release() }
    var first = -1
    var last = 0
    val threshold = speechFloor(raw, size)
    for (start in 0..size - frameSize step frameSize) {
        if (level(raw, start, frameSize) > threshold) {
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
private val coefficients = bands.map { band -> doubleArrayOf(.86, 1.0, 1.16).map { 2 * cos(2 * PI * band * it / rate) } }

private fun spectrum(samples: ShortArray, offset: Int): DoubleArray {
    val vector = DoubleArray(bands.size) { band ->
        val energy = coefficients[band].sumOf { coefficient ->
            var recent = 0.0
            var before = 0.0
            for (frame in 0 until frameSize) {
                val value = samples[offset + frame] / 32768.0 * window[frame] + coefficient * recent - before
                before = recent
                recent = value
            }
            maxOf(0.0, recent * recent + before * before - coefficient * recent * before)
        }
        ln(1e-7 + energy)
    }
    val center = vector.average()
    return DoubleArray(vector.size) { (vector[it] - center).coerceIn(-7.0, 7.0) }
}

private fun speechFloor(pcm: ShortArray, size: Int = pcm.size): Double {
    val levels = (0..size - frameSize step frameSize).map { level(pcm, it, frameSize) }.sorted()
    return ((levels.firstOrNull()?.let { levels[levels.size / 5] } ?: 0.0) * 2.0)
        .coerceIn(.0018, .025)
}

private fun features(pcm: ShortArray): List<DoubleArray> {
    val starts = (0..pcm.size - frameSize step frameSize).toList()
    val levels = starts.map { level(pcm, it, frameSize) }
    val peak = levels.maxOrNull() ?: return emptyList()
    if (peak < .0018) return emptyList()
    val threshold = speechFloor(pcm).coerceIn(peak * .10, peak * .43)
    return starts.filterIndexed { index, _ -> levels[index] > threshold }
        .map { spectrum(pcm, it) }
}

private fun distance(first: List<DoubleArray>, second: List<DoubleArray>): Double {
    if (first.size < 10 || second.size < 10 || first.size !in (second.size / 2)..(second.size * 2)) return Double.POSITIVE_INFINITY
    var previous = DoubleArray(second.size + 1) { Double.POSITIVE_INFINITY }
    previous[0] = 0.0
    for ((index, left) in first.withIndex()) {
        val current = DoubleArray(second.size + 1) { Double.POSITIVE_INFINITY }
        val center = index * second.size / first.size
        val radius = maxOf(6, second.size / 3)
        for (i in maxOf(0, center - radius)..minOf(second.lastIndex, center + radius)) {
            val right = second[i]
            val cost = sqrt(left.indices.sumOf { (left[it] - right[it]).pow(2) } / left.size)
            current[i + 1] = cost + minOf(previous[i], previous[i + 1], current[i])
        }
        previous = current
    }
    return previous.last() / maxOf(first.size, second.size)
}

internal class PersonalSpeech(clips: CueClips) {
    private val templates = PrayerWord.samples.flatMap { word ->
        val recording = clips.sample(word)
        val cues = when (word) {
            PrayerWord.Takbir -> listOf(Cue.Takbir, Cue.Bow, Cue.Sajda, Cue.Sit)
            PrayerWord.Rise -> listOf(Cue.Rise)
            PrayerWord.Rising -> listOf(Cue.Stand)
            else -> emptyList()
        }
        (listOfNotNull(recording) + cues.mapNotNull(clips::input))
            .map { word to features(it) }.filter { it.second.size >= 10 }
    }
    val ready get() = templates.isNotEmpty()

    fun match(bytes: ByteArray): PrayerWord? {
        val pcm = ShortArray(bytes.size / 2)
        ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
        val heard = features(pcm)
        val ranked = templates.groupBy({ it.first }, { distance(heard, it.second) })
            .map { (word, scores) -> word to scores.min() }.sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return null
        val margin = (ranked.getOrNull(1)?.second ?: Double.POSITIVE_INFINITY) - best.second
        return best.first.takeIf { best.second < if (ranked.size == 1) 1.82 else 2.15 }
            ?.takeIf { margin > .24 }
    }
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

    fun play(clip: ShortArray, speed: Float = 1f, onResult: (Boolean) -> Unit) {
        val ticket = ++generation
        thread(name = "bluetooth-cue") {
            val ok = runCatching { stream(clip, ticket, speed) }.getOrDefault(false)
            onResult(ok)
        }
    }

    private fun stream(clip: ShortArray, ticket: Int, speed: Float): Boolean {
        val device = candidates().firstOrNull { it.id == deviceId } ?: return false
        val output = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(maxOf(1280, AudioTrack.getMinBufferSize(rate,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * if (speed > 1f) 3 else 1))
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
            if (speed > 1f) output.playbackParams = PlaybackParams().allowDefaults().setSpeed(speed).setPitch(1f)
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
