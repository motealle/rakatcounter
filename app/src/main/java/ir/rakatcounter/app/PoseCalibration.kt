package ir.rakatcounter.app

import kotlin.math.abs

internal class PoseCalibration(val qunutOnly: Boolean = false) {
    val steps = if (qunutOnly) listOf(CameraPose.Qunut) else order
    private val samples = linkedMapOf<CameraPose, List<ByteArray>>()
    private val stable = mutableListOf<ByteArray>()
    private var poseStart: Long? = null
    private var lastFrame = 0L
    val index get() = samples.size
    val pose get() = steps.getOrNull(index)
    val complete get() = index == steps.size
    val armed get() = poseStart != null
    val preparationSeconds get() = if (pose == CameraPose.Qunut) 8 else 5

    /** سه نمونهٔ گرفته‌شده که منتظر تأیید کاربرند؛ تا تأیید، ذخیره نمی‌شوند. */
    var proposal: List<ByteArray>? = null
        private set
    val waiting get() = proposal != null

    fun confirm() {
        val current = pose ?: return
        val taken = proposal ?: return
        samples[current] = taken
        proposal = null
    }

    fun discard() { proposal = null }

    /** هشدار کیفیت برای نمونهٔ میانی؛ خالی یعنی مشکلی دیده نشد. */
    fun warning(): String {
        val frame = proposal?.get(1) ?: return ""
        var sum = 0L
        var white = 0
        for (b in frame) { val v = b.toInt() and 255; sum += v; if (v >= 248) white++ }
        val mean = sum / frame.size
        return when {
            white > frame.size * .35 -> "تصویر بیش از حد سفید (بیش‌نوردهی) است؛ نور مستقیم را کم کنید یا قفل نوردهی را در تنظیمات روشن کنید."
            mean < 18 && pose != CameraPose.Sajda -> "تصویر بسیار تاریک است؛ مطمئن شوید عدسی پوشیده نیست."
            else -> ""
        }
    }

    fun arm(now: Long) {
        if (armed || complete) return
        stable.clear()
        poseStart = now
        lastFrame = 0
    }

    fun remaining(now: Long): Long =
        poseStart?.let { ((it + preparationSeconds * 1000L - now + 999) / 1000).coerceIn(0, preparationSeconds.toLong()) }
            ?: preparationSeconds.toLong()

    fun expired(now: Long) = poseStart?.let { now - it >= preparationSeconds * 1000L + 20_000 } == true
    fun frames() = samples.flatMap { (label, frames) -> frames.map { label to it } }

    fun retry() {
        poseStart = null
        stable.clear()
    }

    fun offer(now: Long, luma: ByteArray) {
        val current = pose ?: return
        val began = poseStart ?: return
        if (proposal != null) return
        if (now < began + preparationSeconds * 1000L || expired(now) || now - lastFrame < 100 ||
            luma.size != CameraReplay.width * CameraReplay.height) return
        if (now - lastFrame > 500) stable.clear()
        lastFrame = now
        val previous = stable.firstOrNull()
        if (previous != null && change(previous, luma) > 12) stable.clear()
        stable.add(luma.copyOf())
        if (stable.size >= 11) {
            proposal = listOf(stable[0], stable[5], stable[10])
            retry()
        }
    }

    private fun change(a: ByteArray, b: ByteArray): Int {
        var total = 0
        for (i in a.indices step 4) total += abs((a[i].toInt() and 255) - (b[i].toInt() and 255))
        return total / (a.size / 4)
    }

    companion object {
        val legacyOrder = listOf(CameraPose.Stand, CameraPose.Bow, CameraPose.Sajda, CameraPose.Sit)
        val order = legacyOrder + CameraPose.Qunut
    }
}
