package ir.rakatcounter.app

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

internal class PoseSamples(context: Context) {
    private val folder = File(context.filesDir, "pose-samples")

    private val calibration = File(folder, "guided-v1.raw")
    val guided get() = calibration.isFile

    private fun readGuided() = runCatching {
        DataInputStream(calibration.inputStream().buffered()).use { input ->
            val poses = if (calibration.length() == 3L * CameraReplay.width * CameraReplay.height * PoseCalibration.legacyOrder.size)
                PoseCalibration.legacyOrder else PoseCalibration.order
            poses.flatMap { pose ->
                List(3) { pose to ByteArray(CameraReplay.width * CameraReplay.height).also(input::readFully) }
            }
        }
    }.getOrNull()

    fun matcher(): ImagePattern {
        val pairs = readGuided()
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

    fun saveGuided(frames: List<Pair<CameraPose, ByteArray>>, qunutOnly: Boolean = false): CameraPose? {
        val foundation = if (qunutOnly) readGuided().orEmpty().filter { it.first != CameraPose.Qunut }
            else frames.filter { it.first != CameraPose.Qunut }
        require(foundation.map { it.first } == PoseCalibration.legacyOrder.flatMap { pose -> List(3) { pose } })
        if (!qunutOnly) uncertain(foundation)?.let { return it }
        val together = foundation + frames.filter { it.first == CameraPose.Qunut }
        val qunutAccepted = together.size == foundation.size + 3 && uncertain(together) == null
        if (qunutOnly && !qunutAccepted) return CameraPose.Qunut
        val selected = if (qunutAccepted) together else {
            val previousQunut = readGuided().orEmpty().filter { it.first == CameraPose.Qunut }
            val combined = foundation + previousQunut
            if (previousQunut.size == 3 && uncertain(combined) == null) combined else foundation
        }
        folder.mkdirs()
        val staging = File(folder, "guided-v1.tmp")
        staging.outputStream().buffered().use { out -> selected.forEach { out.write(it.second) } }
        check(staging.renameTo(calibration))
        return if (qunutAccepted) null else CameraPose.Qunut
    }

    private fun uncertain(frames: List<Pair<CameraPose, ByteArray>>): CameraPose? =
        frames.indices.firstNotNullOfOrNull { heldOut ->
            val other = frames.filterIndexed { index, _ -> index != heldOut }
            val item = frames[heldOut]
            item.first.takeIf { ImagePattern(other, calibrated = true).match(item.second) != item.first }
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
