package ir.rakatcounter.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors

internal data class ReplayFrame(val at: Long, val luma: ByteArray)

internal data class ReviewFrame(val at: Long, val dwell: Long, val reading: String,
    val scheduled: String, val luma: ByteArray)

internal class CameraReplay(cache: File, private val run: String) {
    private val folder = File(cache, "prayer-replays")
    private val recent = ArrayDeque<ReplayFrame>()
    private val pending = linkedSetOf<Long>()

    init {
        disk.execute { folder.deleteRecursively() }
    }

    private var review: ReviewFrame? = null
    private var reviewWrittenAt = 0L
    private var reviewLastAt = 0L
    private var uncertainSince = -1L

    fun reviewFrame(cue: VisualCue, scheduled: String, luma: ByteArray) {
        val reading = cue.pose?.title ?: "نامطمئن"
        if (reviewLastAt > 0 && cue.at - reviewLastAt > 850) closeReview()
        reviewLastAt = cue.at
        uncertainSince = if (cue.pose != null) -1L else uncertainSince.takeIf { it >= 0 } ?: cue.at
        if (review?.reading != reading) {
            if (cue.pose != null && cue.stableFor < 625) return
            if (cue.pose == null && cue.at - uncertainSince < 750) return
            closeReview()
            val next = ReviewFrame(cue.at, if (cue.pose == null) cue.at - uncertainSince else cue.stableFor, reading, scheduled, luma)
            review = next
            reviewWrittenAt = cue.at
            writeReview(next)
        } else {
            val entry = review ?: return
            val next = entry.copy(dwell = maxOf(entry.dwell, cue.stableFor, cue.at - entry.at))
            review = next
            if (cue.at - reviewWrittenAt >= 2000) {
                reviewWrittenAt = cue.at
                writeReview(next)
            }
        }
    }

    private fun closeReview() {
        review?.let(::writeReview)
        review = null
    }

    private fun writeReview(item: ReviewFrame) {
        disk.execute {
            runCatching {
                val dir = File(folder, run).apply { mkdirs() }
                val file = File(dir, "${item.at}.frame")
                val temp = File(dir, "${file.name}.tmp")
                DataOutputStream(temp.outputStream().buffered()).use { out ->
                    out.writeLong(item.at)
                    out.writeLong(item.dwell)
                    out.writeUTF(item.reading)
                    out.writeUTF(item.scheduled)
                    out.write(item.luma)
                }
                if (!temp.renameTo(file)) temp.delete()
            }
        }
    }

    fun frame(at: Long, luma: ByteArray) {
        recent.addLast(ReplayFrame(at, luma))
        while (recent.firstOrNull()?.let { at - it.at > 5000 } == true) recent.removeFirst()
        flush(at)
    }

    fun event(at: Long, now: Long) {
        pending.add(at)
        flush(now)
    }

    fun flush(now: Long, finished: Boolean = false) {
        val events = pending.filter { finished || now > it + halfWindow + 180 }
        for (at in events) {
            pending.remove(at)
            if (at < 0) continue
            val frames = recent.filter { it.at in (at - halfWindow)..(at + halfWindow) }
            if (frames.isEmpty()) continue
            disk.execute {
                runCatching {
                    val file = clipFile(folder, run, at)
                    file.parentFile?.mkdirs()
                    val temp = File(file.parentFile, "${file.name}.tmp")
                    DataOutputStream(temp.outputStream().buffered()).use { output ->
                        output.writeInt(frames.size)
                        for (frame in frames) {
                            output.writeInt((frame.at - at + halfWindow).toInt())
                            output.write(frame.luma)
                        }
                    }
                    if (!temp.renameTo(file)) temp.delete()
                }
            }
        }
        if (finished) {
            closeReview()
            recent.clear()
        }
    }

    companion object {
        const val width = 120
        const val height = 90
        const val halfWindow = 1000L
        private val disk = Executors.newSingleThreadExecutor()

        private fun clipFile(folder: File, run: String, at: Long) = File(File(folder, run), "$at.clip")

        fun reviewFrames(cache: File, run: String): List<ReviewFrame> =
            File(File(cache, "prayer-replays"), run).listFiles().orEmpty()
                .filter { it.extension == "frame" }
                .mapNotNull { file ->
                    runCatching {
                        DataInputStream(file.inputStream().buffered()).use { input ->
                            ReviewFrame(input.readLong(), input.readLong(), input.readUTF(), input.readUTF(),
                                ByteArray(width * height).also(input::readFully))
                        }
                    }.getOrNull()
                }.sortedBy { it.at }

        fun read(cache: File, run: String, at: Long): List<ReplayFrame> = runCatching {
            val file = clipFile(File(cache, "prayer-replays"), run, at)
            DataInputStream(file.inputStream().buffered()).use { input ->
                val count = input.readInt()
                require(count in 1..32)
                List(count) {
                    val offset = input.readInt().toLong()
                    require(offset in 0..2 * halfWindow)
                    ReplayFrame(offset, ByteArray(width * height).also(input::readFully))
                }
            }
        }.getOrDefault(emptyList())
    }
}
