package ir.rakatcounter.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteOrder

private const val audioBudget = 370_000
private const val imageBudget = 123_000
private const val frameBytes = 10 + FloorImage.pixels / 2

internal class PrayerRecording(private val context: Context, private val run: String) {
    private val folder = LearningReview.folder(context)
    private var images: DataOutputStream? = null
    private var imageAt = -1000L
    private var imageBytes = 0
    private var audio: NarrowbandAudio? = null
    private var audioTried = false
    private var audioStart = 0L
    private var audioProblem = false
    private var closed = false

    init {
        folder.deleteRecursively()
        folder.mkdirs()
    }

    @Synchronized
    fun sound(frame: ShortArray, at: Long) {
        if (closed) return
        if (!audioTried) {
            audioTried = true
            audioStart = at.coerceAtLeast(0)
            audio = runCatching { NarrowbandAudio(File(folder, "full.amr")) }.getOrNull()
            audioProblem = audio == null
        }
        if (!audioProblem) runCatching { audio?.append(frame) }.onFailure { audioProblem = true }
    }

    @Synchronized
    fun image(at: Long, luma: ByteArray, nearVoice: Float?, motion: Float, priority: Boolean) {
        if (closed || at - imageAt < (if (priority) 340 else 1100) || imageBytes + frameBytes > imageBudget) return
        imageAt = at
        val reduced = FloorImage.reduce(luma)
        runCatching {
            val stream = images ?: DataOutputStream(File(folder, "frames.bin").outputStream().buffered()).also { images = it }
            stream.writeLong(at)
            stream.writeByte(nearVoice?.let { (it * 100).toInt() } ?: 255)
            stream.writeByte((motion.coerceIn(0f, 1f) * 100).toInt())
            for (i in reduced.indices step 2)
                stream.writeByte((reduced[i].toInt() and 240) or ((reduced[i + 1].toInt() and 255) shr 4))
            imageBytes += frameBytes
        }
    }

    @Synchronized
    fun finish(elapsed: Long, moments: List<LearningMoment>): Boolean {
        close()
        if (moments.isEmpty() || imageBytes == 0) {
            folder.deleteRecursively()
            return false
        }
        val events = JSONArray()
        moments.sortedBy { it.at }.distinctBy { it.at }.take(72).forEach {
            events.put(JSONArray().put(it.at).put(it.pose.name).put(it.estimated).put(it.phase))
        }
        val metadata = JSONObject().put("run", run).put("end", elapsed)
            .put("audioStart", audioStart).put("partialAudio", audioProblem || audio?.limited != false)
            .put("partialImage", imageBytes + frameBytes > imageBudget).put("moments", events)
        return runCatching {
            val temp = File(folder, "index.tmp")
            temp.writeText(metadata.toString())
            require(temp.length() <= 6000L)
            check(temp.renameTo(File(folder, "index.json")))
        }.onFailure { folder.deleteRecursively() }.isSuccess
    }

    @Synchronized
    fun abandon() {
        if (closed) return
        close()
        folder.deleteRecursively()
    }

    private fun close() {
        if (closed) return
        closed = true
        runCatching { images?.close() }
        runCatching { audio?.close() }.onFailure { audioProblem = true }
    }
}

internal data class LearningReview(val run: String, val end: Long, val audioStart: Long,
    val audio: File?, val partialAudio: Boolean, val partialImage: Boolean,
    val moments: List<LearningMoment>, val frames: List<LearningFrame>) {
    companion object {
        fun folder(context: Context) = File(context.noBackupFilesDir, "prayer-review")
        fun pending(context: Context) = File(folder(context), "index.json").isFile

        fun read(context: Context): LearningReview? = runCatching {
            val dir = folder(context)
            val index = JSONObject(File(dir, "index.json").readText())
            val items = index.getJSONArray("moments")
            val moments = List(items.length()) { i ->
                val row = items.getJSONArray(i)
                LearningMoment(row.getLong(0), CameraPose.valueOf(row.getString(1)), row.getBoolean(2), phase = row.getInt(3))
            }
            val frames = runCatching {
                val file = File(dir, "frames.bin")
                DataInputStream(file.inputStream().buffered()).use { input ->
                    List((file.length() / frameBytes).toInt()) {
                        val at = input.readLong()
                        val near = input.readUnsignedByte().takeIf { it <= 100 }?.div(100f)
                        val motion = input.readUnsignedByte() / 100f
                        val pixels = ByteArray(FloorImage.pixels)
                        for (i in pixels.indices step 2) {
                            val value = input.readUnsignedByte()
                            pixels[i] = (value and 240).toByte()
                            pixels[i + 1] = ((value and 15) shl 4).toByte()
                        }
                        LearningFrame(at, pixels, near, motion)
                    }
                }
            }.getOrDefault(emptyList())
            LearningReview(index.getString("run"), index.getLong("end"), index.getLong("audioStart"),
                File(dir, "full.amr").takeIf { it.length() > 6 }, index.getBoolean("partialAudio"),
                index.getBoolean("partialImage"), moments, frames)
        }.getOrNull()
    }
}

/** Android's built-in AMR-NB encoder at 4.75 kb/s, written in the standard single-channel AMR container. */
private class NarrowbandAudio(file: File) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AMR_NB)
    private val info = MediaCodec.BufferInfo()
    private val output: OutputStream
    private var bytes = 6
    private var timeUs = 0L
    var limited = false
        private set

    init {
        try {
            val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AMR_NB, 8000, 1)
            format.setInteger(MediaFormat.KEY_BIT_RATE, 4750)
            format.setInteger(MediaFormat.KEY_PCM_ENCODING, android.media.AudioFormat.ENCODING_PCM_16BIT)
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 320)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()
            output = file.outputStream().buffered()
            output.write("#!AMR\n".toByteArray(Charsets.US_ASCII))
        } catch (error: Exception) {
            codec.release()
            throw error
        }
    }

    fun append(pcm: ShortArray) {
        if (limited) return
        for (start in pcm.indices step 320) {
            drain(0)
            val slot = codec.dequeueInputBuffer(12000)
            if (slot < 0) {
                limited = true
                return
            }
            val input = checkNotNull(codec.getInputBuffer(slot))
            input.clear()
            input.order(ByteOrder.nativeOrder())
            for (index in start until start + 320 step 2) {
                input.putShort(((pcm[index].toInt() + pcm[index + 1].toInt()) / 2).toShort())
            }
            codec.queueInputBuffer(slot, 0, 320, timeUs, 0)
            timeUs += 20_000
        }
    }

    private fun drain(waitMicros: Long): Boolean {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, waitMicros)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) continue
            if (index < 0) return false
            val end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            try {
                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                    if (bytes + info.size > audioBudget) limited = true
                    if (!limited) {
                        val buffer = checkNotNull(codec.getOutputBuffer(index))
                        buffer.position(info.offset)
                        val payload = ByteArray(info.size).also { buffer.get(it) }
                        output.write(payload)
                        bytes += payload.size
                    }
                }
            } finally {
                codec.releaseOutputBuffer(index, false)
            }
            if (end) return true
        }
    }

    fun close() {
        try {
            if (!limited) {
                drain(0)
                val slot = codec.dequeueInputBuffer(2000)
                if (slot >= 0) codec.queueInputBuffer(slot, 0, 0, timeUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                drain(3000)
            }
        } finally {
            try { codec.release() } finally { output.close() }
        }
    }
}
