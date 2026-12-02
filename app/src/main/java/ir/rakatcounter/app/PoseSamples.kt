package ir.rakatcounter.app

import android.content.Context
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

internal class PoseSamples(context: Context) {
    private val folder = File(context.filesDir, "pose-samples")

    private val profiles by lazy {
        folder.listFiles().orEmpty().filter { it.extension == "pose" }.mapNotNull { file ->
            runCatching {
                DataInputStream(file.inputStream().buffered()).use { input ->
                    CameraPose.valueOf(input.readUTF()) to FloatArray(145) { input.readFloat() }
                }
            }.getOrNull()
        }
    }

    fun match(signature: FloatArray, faceY: Float?): CameraPose? {
        val ranked = profiles
            .filter { (pose, _) -> pose != CameraPose.Stand || faceY != null }
            .groupBy({ it.first }) { (_, sample) ->
                val shape = sqrt((0 until signature.lastIndex).sumOf {
                    val distance = (signature[it] - sample[it]).toDouble()
                    distance * distance
                } / signature.lastIndex).toFloat()
                shape + abs(signature.last() - sample.last()) * .55f
            }.mapNotNull { (label, distances) ->
                if (distances.size < 2) null else label to distances.sorted().take(2).average()
            }.sortedBy { it.second }
        val best = ranked.firstOrNull() ?: return null
        val second = ranked.getOrNull(1)?.second ?: .60
        return best.first.takeIf { best.second <= .38 && second - best.second >= .12 }
    }

    fun save(pose: CameraPose, signature: FloatArray, frame: ByteArray) {
        folder.mkdirs()
        val file = File(folder, "${pose.name}-${System.currentTimeMillis()}.pose")
        val pending = File(folder, "${file.name}.tmp")
        DataOutputStream(pending.outputStream().buffered()).use { output ->
            output.writeUTF(pose.name)
            signature.forEach(output::writeFloat)
            output.write(frame)
        }
        check(pending.renameTo(file))
        folder.listFiles().orEmpty().filter { it.name.startsWith("${pose.name}-") && it.extension == "pose" }
            .sortedByDescending { it.name }.drop(16).forEach { it.delete() }
    }
}
