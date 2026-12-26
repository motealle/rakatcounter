package ir.rakatcounter.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager

/** Vibration and an optional soft tone for each step. */
class Signals(context: Context) {
    private val vibrator: Vibrator? =
        if (Build.VERSION.SDK_INT >= 31) context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
    private var tone: ToneGenerator? = null

    fun play(cue: Cue, vibrate: Boolean, sound: Boolean) {
        if (vibrate) vibrator?.let { v ->
            val pattern = when (cue) {
                Cue.SAJDA -> longArrayOf(0, 60)
                Cue.RAKAT -> longArrayOf(0, 90, 120, 90)
                Cue.TASHAHHUD -> longArrayOf(0, 90, 120, 90, 120, 90)
                Cue.DONE -> longArrayOf(0, 450)
            }
            runCatching { v.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
        }
        if (sound) runCatching {
            val t = tone ?: ToneGenerator(AudioManager.STREAM_NOTIFICATION, 55).also { tone = it }
            t.startTone(
                when (cue) {
                    Cue.SAJDA -> ToneGenerator.TONE_PROP_BEEP
                    Cue.RAKAT -> ToneGenerator.TONE_PROP_BEEP2
                    Cue.TASHAHHUD -> ToneGenerator.TONE_PROP_ACK
                    Cue.DONE -> ToneGenerator.TONE_PROP_PROMPT
                }, 220
            )
        }
    }

    fun release() { tone?.release(); tone = null }
}
