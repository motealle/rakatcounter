package ir.rakatcounter.app

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

internal class PoseSamples(context: Context) {
    private val folder = File(context.filesDir, "pose-samples")

    fun matcher() = ImagePattern(folder.listFiles().orEmpty().filter { it.extension in extensions }.mapNotNull { file ->
        runCatching {
            DataInputStream(file.inputStream().buffered()).use { input ->
                val pose = CameraPose.valueOf(input.readUTF())
                // Version 21 saved an older brightness signature followed by the same raw frame.
                if (file.extension == "pose") repeat(145) { input.readFloat() }
                pose to ByteArray(CameraReplay.width * CameraReplay.height).also(input::readFully)
            }
        }.getOrNull()
    })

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
