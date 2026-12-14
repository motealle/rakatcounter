package ir.rakatcounter.app

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.os.Build
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.util.UUID
import javax.net.ssl.HttpsURLConnection
import kotlin.concurrent.thread

internal object FeedbackOutbox {
    private const val endpoint = "https://rc.motealle.ir/feedback.php"
    private const val jobId = 1829
    private val guard = Any()

    private fun directory(context: Context) = File(context.filesDir, "feedback-outbox").apply { mkdirs() }

    private fun event(context: Context, kind: String): JSONObject = JSONObject()
        .put("id", UUID.randomUUID().toString())
        .put("kind", kind)
        .put("version", context.getString(R.string.snapshot_number))

    fun auto(context: Context, finished: Boolean, target: Int, completed: Int,
        moves: Int, voiceMatches: Int, seconds: Long) {
        val consent = context.getSharedPreferences("prayer", Context.MODE_PRIVATE)
        if (!consent.getBoolean("feedback-auto-v2", true)) return
        append(context, event(context, "diagnostic")
            .put("finished", finished).put("target", target).put("completed", completed)
            .put("moves", moves).put("voice_matches", voiceMatches).put("seconds", seconds)
            .put("android", Build.VERSION.SDK_INT).put("model", "${Build.MANUFACTURER} ${Build.MODEL}".take(80)))
    }

    /** خط‌زمان فشردهٔ فنی جلسه (فقط عدد): ویژگی‌های ماسک تصویر، موضع برآوردشده و رویدادهای صدا. بدون تصویر و صدا. */
    fun timeline(context: Context, finished: Boolean, target: Int, completed: Int, seconds: Long, data: SessionTelemetry) {
        val consent = context.getSharedPreferences("prayer", Context.MODE_PRIVATE)
        if (!consent.getBoolean("feedback-auto-v2", true)) return
        fun rows(list: List<IntArray>) = org.json.JSONArray().also { out -> list.forEach { out.put(org.json.JSONArray(it.toList())) } }
        append(context, event(context, "timeline")
            .put("finished", finished).put("target", target).put("completed", completed).put("seconds", seconds)
            .put("android", Build.VERSION.SDK_INT)
            .put("health", org.json.JSONArray(data.health().toList()))
            .put("vis", rows(data.visual())).put("fus", rows(data.posture())).put("snd", rows(data.sounds())))
    }

    fun manual(context: Context, rating: Int, text: String, source: String = "settings") {
        require(rating in 1..5 && text.length <= 1400)
        append(context, event(context, "feedback").put("rating", rating).put("text", text).put("source", source))
    }

    private fun append(context: Context, event: JSONObject) {
        synchronized(guard) {
            val folder = directory(context)
            val queue = folder.listFiles().orEmpty().filter { it.extension == "json" }.sortedBy { it.lastModified() }
            if (queue.size >= 100) {
                val disposable = queue.firstOrNull { it.name.startsWith("diagnostic-") || it.name.startsWith("timeline-") } ?: queue.first()
                check(disposable.delete())
            }
            val path = "${event.getString("kind")}-${event.getString("id")}"
            val pending = File(folder, "$path.tmp")
            pending.writeText(event.toString())
            check(pending.renameTo(File(folder, "$path.json")))
        }
        schedule(context)
    }

    fun schedule(context: Context) {
        if (pending(context) == 0) return
        val scheduler = context.getSystemService(JobScheduler::class.java)
        if (scheduler.getPendingJob(jobId) != null) return
        val job = JobInfo.Builder(jobId, ComponentName(context, FeedbackSender::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true)
            .setBackoffCriteria(30_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build()
        scheduler.schedule(job)
    }

    fun discardDiagnostics(context: Context) = synchronized(guard) {
        directory(context).listFiles().orEmpty().filter { it.name.startsWith("diagnostic-") || it.name.startsWith("timeline-") }
            .forEach { it.delete() }
    }

    fun pending(context: Context) =
        directory(context).listFiles().orEmpty().count { it.extension == "json" }

    fun flush(context: Context, canceled: () -> Boolean): Boolean {
        val files = directory(context).listFiles().orEmpty().filter { it.extension == "json" }
            .sortedBy { it.lastModified() }
        for (file in files) {
            if (canceled()) return false
            val body = synchronized(guard) {
                if (!file.exists()) null else file.readBytes()
            } ?: continue
            if ((file.name.startsWith("diagnostic-") || file.name.startsWith("timeline-")) &&
                !context.getSharedPreferences("prayer", Context.MODE_PRIVATE).getBoolean("feedback-auto-v2", true)) {
                file.delete()
                continue
            }
            val connection = URL(endpoint).openConnection() as HttpsURLConnection
            try {
                connection.connectTimeout = 6000
                connection.readTimeout = 6000
                connection.instanceFollowRedirects = false
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
                val response = connection.responseCode
                if (response in 400..499 && response != 408 && response != 429) {
                    // رد دائمی سرور نباید صف را برای همیشه مسدود کند.
                    file.delete()
                    continue
                }
                if (response != 200 && response != 201) return false
                val acknowledgement = connection.inputStream.bufferedReader().use { it.readText() }
                val id = JSONObject(body.toString(Charsets.UTF_8)).getString("id")
                if (JSONObject(acknowledgement).optString("id") != id) return false
                file.delete()
            } finally {
                connection.disconnect()
            }
        }
        return pending(context) == 0
    }
}

class FeedbackSender : JobService() {
    @Volatile private var generation = 0

    override fun onStartJob(params: JobParameters): Boolean {
        val ticket = ++generation
        thread(name = "feedback-delivery") {
            val delivered = runCatching {
                FeedbackOutbox.flush(this) { generation != ticket }
            }.getOrDefault(false)
            if (generation == ticket) jobFinished(params, !delivered)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        generation++
        return true
    }
}
