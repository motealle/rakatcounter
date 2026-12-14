package ir.rakatcounter.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.media.Image
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.atomic.AtomicBoolean

internal class PixelCamera(
    private val context: Context,
    private val preview: Boolean,
    private val isStillFacingUp: () -> Boolean,
    private val onFrame: (VisualCue, Bitmap?, ByteArray) -> Unit,
    private val onStatus: (String) -> Unit,
    private val learned: LearnedFloorModel? = null,
    private val nearVoice: () -> Float? = { null },
    private val proximityNear: () -> Boolean = { false },
    /** پرچم آزمایشی: قفل نوردهی خودکار (پیش‌فرض خاموش؛ دیافراگم خودکار دست‌نخورده می‌ماند). */
    private val lockExposure: Boolean = false
) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("prayer-pixels").apply { start() }
    private val worker = Handler(thread.looper)
    private val closed = AtomicBoolean()
    @Volatile private var opening = false
    private var camera: CameraDevice? = null
    private var reader: ImageReader? = null
    private var stream: CameraCaptureSession? = null
    private var capture: CaptureRequest? = null
    private var nextAt = 0L
    private var orientation = 0
    private val interval = 125L
    companion object { const val unavailable = "قرینهٔ تصویر در دسترس نیست." }
    @Volatile private var evidence: VisualEvidence? = null

    fun refreshPatterns() {
        worker.post { if (!closed.get()) evidence = VisualEvidence(PoseSamples(context).matcher(), learned, proximityNear).also { it.exposureLocked = locked } }
    }
    @SuppressLint("MissingPermission")
    fun start() {
        worker.post {
            try {
                val lens = manager.cameraIdList.asSequence().mapNotNull { id ->
                    runCatching { id to manager.getCameraCharacteristics(id) }.getOrNull()
                }.firstOrNull { it.second[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT }
                    ?: error("No front lens")
                orientation = lens.second[CameraCharacteristics.SENSOR_ORIENTATION] ?: 0
                val selected = lens.second[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
                    ?.getOutputSizes(ImageFormat.YUV_420_888)?.minByOrNull {
                        val area = it.width * it.height
                        if (minOf(it.width, it.height) >= 480) area else 20_000_000 - area
                    } ?: error("No YUV stream")
                val input = ImageReader.newInstance(selected.width, selected.height, ImageFormat.YUV_420_888, 2)
                reader = input
                input.setOnImageAvailableListener({ process(it) }, worker)
                opening = true
                manager.openCamera(lens.first, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        opening = false
                        if (closed.get()) { device.close(); thread.quitSafely(); return }
                        camera = device
                        val ranges = lens.second[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty()
                        connect(device, input, ranges.filter { it.upper >= 8 }.minByOrNull { it.upper },
                            lens.second[CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE] == true)
                    }
                    override fun onDisconnected(device: CameraDevice) {
                        opening = false; device.close()
                        if (closed.get()) thread.quitSafely() else fail("Camera disconnected")
                    }
                    override fun onError(device: CameraDevice, error: Int) {
                        opening = false; device.close()
                        if (closed.get()) thread.quitSafely() else fail("Camera error $error")
                    }
                }, worker)
            } catch (error: Exception) { opening = false; fail("Camera operation failed", error) }
        }
    }

    private var fpsRange: android.util.Range<Int>? = null
    private var lockAvailable = false
    private var locked = false
    private var settleAt = 0L
    private var relockAt = 0L
    private var lockedAt = 0L
    private var repeating = false

    /**
     * جلسه نیز مثل پیش‌نمایش درخواست «تکرارشونده» می‌گیرد. با `capture()` تک‌فریم، نوردهی و تراز سفیدِ خودکار
     * هرگز جا نمی‌افتند و قاب تاریک یا نامعتبر می‌ماند. پس از جاافتادن نوردهی، قفل می‌شود تا سایهٔ بدن
     * (نه تنظیم خودکار دیافراگم) روشنی قاب را تعیین کند.
     */
    private fun request(device: CameraDevice, surface: android.view.Surface, lock: Boolean): CaptureRequest =
        device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            fpsRange?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, it) }
            if (lock && lockAvailable) set(CaptureRequest.CONTROL_AE_LOCK, true)
        }.build()

    private fun applyRequest(lock: Boolean) {
        val device = camera ?: return
        val session = stream ?: return
        val built = request(device, requireNotNull(reader).surface, lock)
        capture = built
        locked = lock && lockAvailable
        evidence?.exposureLocked = locked
        if (repeating) session.setRepeatingRequest(built, null, worker)
    }

    @Suppress("DEPRECATION")
    private fun connect(device: CameraDevice, input: ImageReader, fps: android.util.Range<Int>?, lockable: Boolean) {
        try {
            fpsRange = fps
            lockAvailable = lockable && lockExposure
            capture = request(device, input.surface, false)
            device.createCaptureSession(listOf(input.surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed.get()) { session.close(); return }
                    stream = session
                    settleAt = SystemClock.elapsedRealtime() + 1800
                    onStatus(if (preview) "دوربین جلو · پیش‌نمایش" else "قرینهٔ تصویر · دوربین جلو رو به بالا")
                    worker.post(cycle)
                }
                override fun onConfigureFailed(session: CameraCaptureSession) { session.close(); fail("Unsupported preview configuration") }
            }, worker)
        } catch (error: Exception) { fail("Camera operation failed", error) }
    }

    private val cycle = object : Runnable {
        override fun run() {
            if (closed.get()) return
            try {
                val now = SystemClock.elapsedRealtime()
                val allowed = preview || isStillFacingUp()
                if (allowed && !repeating) {
                    capture?.let { stream?.setRepeatingRequest(it, null, worker) }
                    repeating = true
                    settleAt = now + 1800
                } else if (!allowed && repeating) {
                    stream?.stopRepeating()
                    repeating = false
                }
                if (repeating && lockAvailable) {
                    val open = evidence?.let { !it.coveredNow } != false
                    when {
                        // پس از یک و نیم ثانیه تنظیم خودکار، نوردهی قفل می‌شود.
                        !locked && relockAt == 0L && now >= settleAt && open -> {
                            applyRequest(true); lockedAt = now; evidence?.exposureChanged()
                        }
                        // هر ۴۰ ثانیه، اگر چیزی روی عدسی نیست، نوردهی دوباره سنجیده می‌شود تا با نور اتاق جابه‌جا شود.
                        locked && now - lockedAt > 40_000 && open && evidence?.calm == true -> {
                            applyRequest(false); relockAt = now + 1400
                        }
                        // اگر در میانهٔ سنجش دوباره چیزی روی عدسی آمد، بی‌درنگ قفل می‌شود تا تاریکیِ سجده «روشن» نشود.
                        !locked && relockAt != 0L && (now >= relockAt || evidence?.coveredNow == true) -> {
                            relockAt = 0L; applyRequest(true); lockedAt = now; evidence?.exposureChanged()
                        }
                    }
                }
                worker.postDelayed(this, interval)
            } catch (error: Exception) { fail("Camera operation failed", error) }
        }
    }

    private fun process(input: ImageReader) {
        if (closed.get()) return
        try {
            input.acquireLatestImage()?.use { image ->
                val now = SystemClock.elapsedRealtime()
                if (now < nextAt) return
                nextAt = now + interval
                val analysing = isStillFacingUp()
                if (!analysing) {
                    // پیش‌نمایش حتی وقتی گوشی هنوز ثابت نشده زنده می‌ماند؛ فقط تحلیل موضع منتظر می‌ماند.
                    if (preview) onFrame(VisualCue(now, 0f, 0f, false, reason = "گوشی هنوز روی سطح ثابت نیست", analysed = false),
                        previewFrame(image), ByteArray(0))
                    return
                }
                val plane = image.planes[0]
                val w = CameraReplay.width
                val h = CameraReplay.height
                val pixels = ByteArray(w * h)
                val offset = plane.buffer.position()
                val side = minOf(image.width, image.height)
                val left = (image.width - side) / 2
                val top = (image.height - side) / 2
                for (y in 0 until h) for (x in 0 until w) {
                    val dx = ((w - 1 - x) * 2 + 1) * side / (w * 2)
                    val dy = (y * 2 + 1) * side / (h * 2)
                    val column = left + when (orientation) {
                        90 -> dy
                        180 -> side - 1 - dx
                        270 -> side - 1 - dy
                        else -> dx
                    }
                    val row = top + when (orientation) {
                        90 -> side - 1 - dx
                        180 -> side - 1 - dy
                        270 -> dx
                        else -> dy
                    }
                    pixels[y * w + x] = plane.buffer.get(offset + row * plane.rowStride + column * plane.pixelStride)
                }
                val bitmap = if (preview) previewFrame(image) else null
                val detector = evidence ?: VisualEvidence(PoseSamples(context).matcher(), learned, proximityNear).also { evidence = it }
                detector.exposureLocked = locked
                onFrame(detector.observe(now, pixels, w, h, nearVoice()), bitmap, pixels)
            }
        } catch (error: Exception) { fail("Camera operation failed", error) }
    }

    /**
     * کل قاب حسگر را (بدون برش) با همان جهت و آینه‌ای که کاربر می‌بیند برمی‌گرداند. تحلیل فقط مربع میانیِ
     * همین قاب را می‌خواند؛ رابط کاربری همان مربع را نشان‌گذاری می‌کند.
     */
    private fun previewFrame(image: Image): Bitmap {
        val longest = 400
        val scale = longest.toFloat() / maxOf(image.width, image.height)
        val w = (image.width * scale).toInt().coerceAtLeast(2)
        val h = (image.height * scale).toInt().coerceAtLeast(2)
        val colors = IntArray(w * h)
        val luma = image.planes[0]
        val lumaOffset = luma.buffer.position()
        for (y in 0 until h) {
            val lumaRow = lumaOffset + (y * image.height / h) * luma.rowStride
            for (x in 0 until w) {
                val light = luma.buffer.get(lumaRow + (x * image.width / w) * luma.pixelStride).toInt() and 255
                colors[y * w + x] = 0xff000000.toInt() or (light * 0x010101)
            }
        }
        val bitmap = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
        return Bitmap.createBitmap(bitmap, 0, 0, w, h, Matrix().apply {
            postRotate(orientation.toFloat())
            postScale(-1f, 1f)
        }, false)
    }

    fun stop() {
        if (!closed.compareAndSet(false, true)) return
        worker.post {
            stream?.close()
            camera?.close()
            reader?.close()
            // اگر بازشدن دوربین هنوز تمام نشده، رشته باید بماند تا onOpened برسد و دوربین بسته شود.
            if (!opening) thread.quitSafely()
        }
    }

    private fun fail(reason: String, error: Exception? = null) {
        if (closed.get()) return
        Log.w("PrayerPixelCamera", reason, error)
        onStatus(unavailable)
        stop()
    }
}
