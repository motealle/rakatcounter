package ir.rakatcounter.app

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

internal class PoseSamples(context: Context) {
    private val folder = File(context.filesDir, "pose-samples")

    private val calibration = File(folder, "guided-v1.raw")
    val guided get() = calibration.isFile

    fun matcher(): ImagePattern {
        val pairs = runCatching {
            DataInputStream(calibration.inputStream().buffered()).use { input ->
                val poses = if (calibration.length() == 3L * CameraReplay.width * CameraReplay.height * PoseCalibration.legacyOrder.size)
                    PoseCalibration.legacyOrder else PoseCalibration.order
                poses.flatMap { pose ->
                    List(3) { pose to ByteArray(CameraReplay.width * CameraReplay.height).also(input::readFully) }
                }
            }
        }.getOrNull()
        val manual = folder.listFiles().orEmpty().filter { it.extension in extensions }.mapNotNull { file ->
            runCatching {
                DataInputStream(file.inputStream().buffered()).use { input ->
                    val pose = CameraPose.valueOf(input.readUTF())
                    if (pairs != null && pairs.any { it.first == pose } && file.lastModified() < calibration.lastModified())
                        return@use null
                    // Version 21 saved a brightness signature before its raw frame.
                    if (file.extension == "pose") repeat(145) { input.readFloat() }
                    pose to ByteArray(CameraReplay.width * CameraReplay.height).also(input::readFully)
                }
            }.getOrNull()
        }
        return ImagePattern(pairs.orEmpty() + manual, calibrated = pairs != null)
    }

    fun saveGuided(frames: List<Pair<CameraPose, ByteArray>>): String? {
        val uncertain = frames.indices.firstOrNull { heldOut ->
            val other = frames.filterIndexed { index, _ -> index != heldOut }
            val item = frames[heldOut]
            ImagePattern(other, calibrated = true).match(item.second) != item.first
        }
        if (uncertain != null) return frames[uncertain].first.title
        require(frames.map { it.first } == PoseCalibration.order.flatMap { pose -> List(3) { pose } })
        folder.mkdirs()
        val staging = File(folder, "guided-v1.tmp")
        staging.outputStream().buffered().use { out -> frames.forEach { out.write(it.second) } }
        check(staging.renameTo(calibration))
        return null
    }

    fun save(pose: CameraPose, frame: ByteArray) {
        require(frame.size == CameraReplay.width * CameraReplay.height)
        folder.mkdirs()
        val file = File(folder, "${pose.name}-${System.currentTimeMillis()}.pattern")
        val pending = File(folder, "${file.name}.tmp")
        DataOutputStream(pending.outputStream().buffered()).use { output ->
            output.writeUTF(pose.name)
            output.write(frame)
        }
        check(pending.renameTo(file))
        folder.listFiles().orEmpty().filter { it.name.startsWith("${pose.name}-") && it.extension in extensions }
            .sortedByDescending { it.nameWithoutExtension }.drop(16).forEach { it.delete() }
    }

    companion object {
        private val extensions = setOf("pose", "pattern")
    }
}
