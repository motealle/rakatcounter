package ir.rakatcounter.app

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors

internal data class ReplayFrame(val at: Long, val luma: ByteArray)

internal class CameraReplay(cache: File, private val run: String) {
    private val folder = File(cache, "prayer-replays")
    private val recent = ArrayDeque<ReplayFrame>()
    private val pending = linkedSetOf<Long>()

    init {
        disk.execute { folder.deleteRecursively() }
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
        if (finished) recent.clear()
    }

    companion object {
        const val width = 120
        const val height = 90
        const val halfWindow = 1000L
        private val disk = Executors.newSingleThreadExecutor()

        private fun clipFile(folder: File, run: String, at: Long) = File(File(folder, run), "$at.clip")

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
