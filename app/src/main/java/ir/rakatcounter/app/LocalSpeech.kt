package ir.rakatcounter.app

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import kotlin.concurrent.thread

internal class LocalSpeech(private val context: Context, private val result: (String) -> Unit) {
    private val handler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var input: ParcelFileDescriptor? = null
    private var writer: ParcelFileDescriptor? = null
    private val timeout = Runnable { release() }

    fun send(pcm: ByteArray) {
        if (Build.VERSION.SDK_INT < 33 || !SpeechRecognizer.isOnDeviceRecognitionAvailable(context) ||
            recognizer != null) return
        try {
            val pipes = ParcelFileDescriptor.createPipe()
            input = pipes[0]
            writer = pipes[1]
            val stream = pipes[1]
            val engine = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            recognizer = engine
            engine.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() = Unit
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() = Unit
                override fun onError(error: Int) { if (recognizer === engine) release() }
                override fun onResults(bundle: Bundle?) {
                    if (recognizer !== engine) return
                    bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(result)
                    release()
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar")
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipes[0])
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, rate)
            engine.startListening(intent)
            handler.postDelayed(timeout, 6000)
            thread(name = "local-speech-pipe", isDaemon = true) {
                runCatching { ParcelFileDescriptor.AutoCloseOutputStream(stream).use { it.write(pcm) } }
            }
        } catch (_: Exception) {
            release()
        }
    }

    fun release() {
        handler.removeCallbacks(timeout)
        val old = recognizer
        recognizer = null
        old?.destroy()
        runCatching { input?.close() }
        runCatching { writer?.close() }
        input = null
        writer = null
    }
}
