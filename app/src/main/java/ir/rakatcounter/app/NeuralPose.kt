package ir.rakatcounter.app

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.pose.Pose
import com.google.mlkit.vision.pose.PoseDetection
import com.google.mlkit.vision.pose.PoseLandmark
import com.google.mlkit.vision.pose.accurate.AccuratePoseDetectorOptions
import java.util.concurrent.Executor
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

internal class NeuralPose(context: Context) {
    private val detector = PoseDetection.getClient(AccuratePoseDetectorOptions.Builder()
        .setDetectorMode(AccuratePoseDetectorOptions.STREAM_MODE).build())
    private val samples = PoseSamples(context)
    private var lastLabel: CameraPose? = null
    private var lastAccepted: CameraPose? = null
    private var since = 0L
    private var last = 0L
    private var takeoff = 0L

    fun process(bitmap: Bitmap, fallback: VisualCue, luma: ByteArray, executor: Executor,
        done: (VisualCue) -> Unit) {
        detector.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener(executor) { task ->
            val pose = if (task.isSuccessful) task.result else null
            done(classify(pose, bitmap.width, bitmap.height, fallback, luma))
        }
    }

    private fun classify(pose: Pose?, width: Int, height: Int, fallback: VisualCue, luma: ByteArray): VisualCue {
        val ids = intArrayOf(0, 11, 12, 13, 14, 15, 16, 23, 24, 25, 26, 27, 28)
        val points = ids.map { pose?.getPoseLandmark(it)?.takeIf { k -> k.inFrameLikelihood >= .53f &&
            k.position.x in 0f..width.toFloat() && k.position.y in 0f..height.toFloat() } }
        fun p(index: Int) = points[index]?.position
        fun y(index: Int) = p(index)?.y
        fun z(index: Int) = points[index]?.position3D?.z
        fun mid(a: Float?, b: Float?) = if (a != null && b != null) (a + b) / 2f else a ?: b
        fun gap(a: Int, b: Int): Float? {
            val one = p(a) ?: return null
            val two = p(b) ?: return null
            return hypot(one.x - two.x, one.y - two.y)
        }
        fun angle(a: Int, b: Int, c: Int): Float? {
            val one = p(a) ?: return null
            val vertex = p(b) ?: return null
            val two = p(c) ?: return null
            val x = one.x - vertex.x
            val y = one.y - vertex.y
            val u = two.x - vertex.x
            val v = two.y - vertex.y
            val scale = hypot(x, y) * hypot(u, v)
            if (scale < 1f) return null
            return Math.toDegrees(kotlin.math.acos(((x * u + y * v) / scale).coerceIn(-1f, 1f).toDouble())).toFloat()
        }
        val face = p(0)
        val shoulders = mid(y(1), y(2))
        val hips = mid(y(7), y(8))
        val shouldersWidth = (gap(1, 2) ?: width * .22f).coerceAtLeast(width * .07f)
        val knee = mid(angle(7, 9, 11), angle(8, 10, 12))
        val hip = mid(angle(1, 7, 9), angle(2, 8, 10))
        val faceDepth = z(0)
        val shoulderDepth = mid(z(1), z(2))
        val hipDepth = mid(z(7), z(8))
        val lean = if (shoulderDepth != null && hipDepth != null) abs(shoulderDepth - hipDepth) / shouldersWidth else 0f
        val headNear = faceDepth != null && shoulderDepth != null && faceDepth < shoulderDepth - shouldersWidth * .25f
        val hands = if (face != null && shoulders != null) (5..6).count { i ->
            val hand = p(i)
            hand != null && abs(hand.y - face.y) < shouldersWidth * .64f &&
                hand.y <= shoulders + shouldersWidth * .12f &&
                abs(hand.x - face.x) in (shouldersWidth * .29f)..(shouldersWidth * 1.6f)
        } else 0
        val joined = (gap(5, 6) ?: Float.POSITIVE_INFINITY) < shouldersWidth * .62f
        val handLevel = mid(y(5), y(6))
        val features = signature(luma)
        val learned = samples.match(features, if (face == null) null else face.y / height)
        val model = when {
            knee != null && knee < 125f && hip != null && hip < 130f && headNear && lean > .72f -> CameraPose.Sajda
            knee != null && knee < 126f && (hip == null || hip in 58f..154f) -> CameraPose.Sit
            knee != null && knee > 140f && ((hip != null && hip < 133f) || lean > .72f && headNear) -> CameraPose.Bow
            hands == 2 && !joined && (knee == null || knee > 137f) -> CameraPose.Takbir
            joined && shoulders != null && handLevel != null && handLevel < shoulders + shouldersWidth * .38f &&
                (knee == null || knee > 140f) -> CameraPose.Qunut
            knee != null && knee >= 146f && (hip == null || hip >= 143f) -> CameraPose.Stand
            face != null && shoulders != null && hips == null && shouldersWidth > width * .43f &&
                headNear && fallback.pose == CameraPose.Bow -> CameraPose.Bow
            else -> null
        }
        val (guess, source) = when {
            learned != null && (model == null || learned == model) -> learned to "نمونهٔ برچسب‌دار"
            model != null -> model to "نقاط بدن"
            fallback.pose == CameraPose.Sajda -> CameraPose.Sajda to "پوشش لنز و حرکت پیشین"
            fallback.pose == CameraPose.Stand && face != null -> CameraPose.Stand to "سر و قاب"
            else -> null to "شاهد کافی نیست"
        }
        val at = fallback.at
        if (last == 0L || at - last > 850) {
            lastLabel = null
            lastAccepted = null
            since = at
        }
        last = at
        if (guess != lastLabel) {
            since = at
            lastLabel = guess
        }
        val stable = at - since
        if (guess != null && stable >= 240 && lastAccepted != guess) {
            lastAccepted = guess
            takeoff = since
        }
        return fallback.copy(usable = guess != null, pose = guess,
            confidence = if (guess == null) 0f else if (model != null || learned != null) .92f else .88f,
            stableFor = stable, changedAt = takeoff, framing = points.count { it != null } >= 4,
            model = source, signature = features)
    }

    fun close() { detector.close() }

    companion object {
        private const val grid = 12
        fun signature(luma: ByteArray): FloatArray {
            val sums = IntArray(grid * grid)
            val counts = IntArray(grid * grid)
            for (i in luma.indices) {
                val x = (i % CameraReplay.width) * grid / CameraReplay.width
                val y = (i / CameraReplay.width) * grid / CameraReplay.height
                val slot = y * grid + x
                sums[slot] += luma[i].toInt() and 255
                counts[slot]++
            }
            val values = FloatArray(sums.size) { sums[it].toFloat() / counts[it] / 255f }
            val center = values.average().toFloat()
            val spread = sqrt(values.map { (it - center) * (it - center) }.average().toFloat()).coerceAtLeast(.10f)
            return FloatArray(values.size + 1) { if (it == values.size) center else (values[it] - center) / spread }
        }
    }
}
