package ir.rakatcounter.app

import android.content.Context
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.net.URL
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.net.ssl.HttpsURLConnection

internal class VoskArabic(context: Context, private val heard: (PrayerWord, Long, Long) -> Unit,
    private val status: (String) -> Unit) {
    private val folder = modelPath(context)
    private val worker = ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(120), ThreadPoolExecutor.DiscardOldestPolicy())
    private var model: Model? = null
    private var recognizer: Recognizer? = null
    private var started = 0L
    private var announced = 0
    private var paused = false
    @Volatile private var stopped = false

    init {
        worker.execute {
            runCatching {
                model = Model(folder.path)
                recognizer = Recognizer(model, rate.toFloat())
            }.onSuccess { status("گفتار محلی · Vosk عربی آماده است") }
                .onFailure { status("مدل Vosk باز نشد · مدل را دوباره نصب کنید") }
        }
    }

    fun accept(pcm: ShortArray?, timestamp: Long) {
        if (stopped) return
        val frame = pcm?.copyOf()
        worker.execute {
            val input = recognizer ?: return@execute
            if (frame == null) {
                if (!paused) {
                    input.reset()
                    announced = 0
                    started = 0
                    paused = true
                }
                return@execute
            }
            paused = false
            if (started == 0L) started = timestamp - 40
            val final = input.acceptWaveForm(frame, frame.size)
            val raw = if (final) input.result else input.partialResult
            val key = if (final) "text" else "partial"
            val words = PrayerWord.match(runCatching { JSONObject(raw).optString(key) }.getOrDefault(""))
            if (words.size > announced) {
                words.drop(announced).forEach { heard(it, maxOf(started, timestamp - 1500), timestamp) }
                announced = words.size
            }
            if (final) {
                started = 0
                announced = 0
            }
        }
    }

    fun close() {
        stopped = true
        worker.queue.clear()
        worker.execute {
            recognizer?.close()
            model?.close()
        }
        worker.shutdown()
    }

    companion object {
        private const val pack = "vosk-model-ar-mgb2-0.4"
        private fun modelPath(context: Context) = File(context.filesDir, pack)
        fun ready(context: Context) = File(modelPath(context), ".ready").isFile

        @Synchronized
        fun install(context: Context, status: (String) -> Unit) {
            if (ready(context)) return
            val root = modelPath(context)
            val temp = File(context.filesDir, "$pack.installing")
            temp.deleteRecursively()
            temp.mkdirs()
            val connection = URL("https://alphacephei.com/vosk/models/$pack.zip").openConnection() as HttpsURLConnection
            connection.connectTimeout = 20_000
            connection.readTimeout = 30_000
            try {
                status("در حال دریافت مدل عربی · حدود ۳۱۸ مگابایت")
                var expanded = 0L
                var entries = 0
                val buffer = ByteArray(64 * 1024)
                ZipInputStream(connection.inputStream.buffered()).use { zip ->
                    while (true) {
                        val entry = zip.nextEntry ?: break
                        require(++entries <= 2048)
                        val prefix = "$pack/"
                        require(entry.name.startsWith(prefix))
                        val file = File(temp, entry.name.removePrefix(prefix)).canonicalFile
                        require(file == temp.canonicalFile || file.path.startsWith(temp.canonicalPath + File.separator))
                        if (entry.isDirectory) file.mkdirs()
                        else {
                            file.parentFile?.mkdirs()
                            file.outputStream().buffered().use { output ->
                                while (true) {
                                    val size = zip.read(buffer)
                                    if (size < 0) break
                                    expanded += size
                                    require(expanded <= 1_600_000_000L)
                                    output.write(buffer, 0, size)
                                }
                            }
                        }
                    }
                }
                require(File(temp, "am/final.mdl").isFile && File(temp, "conf/model.conf").isFile)
                File(temp, ".ready").createNewFile()
                root.deleteRecursively()
                check(temp.renameTo(root))
            } finally {
                connection.disconnect()
                temp.deleteRecursively()
            }
        }
    }
}
