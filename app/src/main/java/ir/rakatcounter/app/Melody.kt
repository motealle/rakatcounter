package ir.rakatcounter.app

import android.content.Context
import android.media.AudioManager
import android.media.AudioDeviceInfo
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin

internal fun beepFor(stage: Int): Melody = when (stage) {
    0 -> Melody.BeepStand
    1 -> Melody.BeepBow
    2 -> Melody.BeepRise
    3, 5 -> Melody.BeepSajda
    else -> Melody.BeepSit
}

internal enum class Melody(val label: String, val notes: List<Pair<Int, Int>>) {
    Begin("شروع نماز", listOf(392 to 100, 494 to 95, 587 to 145)),
    Bow("رکوع", listOf(494 to 100, 370 to 140)),
    Rise("برخاستن", listOf(392 to 95, 523 to 120)),
    Sajda("سجدهٔ اول", listOf(330 to 135, 330 to 90)),
    Sit("نشستن", listOf(440 to 125)),
    Count("سجدهٔ دوم و ثبت رکعت", listOf(440 to 85, 554 to 85, 659 to 145)),
    Done("ثبت رکعت آخر", listOf(392 to 85, 494 to 85, 587 to 90, 784 to 170)),
    /** بوق‌های کوتاه پس از احراز موضع؛ هر موضع نشانهٔ شنیداریِ جدا دارد. */
    BeepStand("بوق قیام", listOf(523 to 70)),
    BeepBow("بوق رکوع", listOf(659 to 60, 659 to 60)),
    BeepRise("بوق برخاستن", listOf(784 to 75)),
    BeepSajda("بوق سجده", listOf(262 to 80, 262 to 80, 262 to 80)),
    BeepSit("بوق نشستن", listOf(440 to 65, 349 to 65));

    val pcm by lazy {
        val gap = rate * 26 / 1000
        val duration = notes.sumOf { (_, ms) -> rate * ms / 1000 + gap }
        val data = ShortArray(duration)
        var cursor = 0
        notes.forEach { (frequency, ms) ->
            val frames = rate * ms / 1000
            for (i in 0 until frames) {
                val time = i.toDouble() / rate
                val angle = 2 * PI * frequency * time
                val envelope = min(1.0, i / 85.0) * min(1.0, (frames - i) / 180.0) * exp(-time * 10)
                data[cursor + i] = ((sin(angle) + .22 * sin(2 * angle) + .07 * sin(3 * angle)) *
                    6200 * envelope).toInt().toShort()
            }
            cursor += frames + gap
        }
        data
    }
}

internal fun bundledTakbir(context: Context): ShortArray = context.resources.openRawResource(R.raw.takbir_default).use {
    val bytes = it.readBytes()
    ShortArray(bytes.size / 2).also { pcm ->
        java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
    }
}

internal class MelodyPlayer(context: Context) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var player: RoutedCueOutput? = null

    fun play(melody: Melody) = play(melody.pcm)

    fun play(pcm: ShortArray, speed: Float = 1f) {
        stop()
        val speaker = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER } ?: return
        player = RoutedCueOutput(audio, speaker.id, bluetooth = false).also {
            it.play(pcm, speed) { }
        }
    }

    fun stop() {
        player?.mute()
        player = null
    }
}
