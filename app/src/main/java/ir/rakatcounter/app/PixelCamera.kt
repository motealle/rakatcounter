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
    context: Context,
    private val preview: Boolean,
    private val isStillFacingUp: () -> Boolean,
    private val onFrame: (VisualCue, Bitmap?) -> Unit,
    private val onStatus: (String) -> Unit
) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val thread = HandlerThread("prayer-pixels").apply { start() }
    private val worker = Handler(thread.looper)
    private val closed = AtomicBoolean()
    private var camera: CameraDevice? = null
    private var reader: ImageReader? = null
    private var stream: CameraCaptureSession? = null
    private var capture: CaptureRequest? = null
    private var nextAt = 0L
    private var orientation = 0
    private val interval = 125L
    companion object { const val unavailable = "قرینهٔ تصویر در دسترس نیست." }
    private val evidence = VisualEvidence()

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
                        if (preview) {
                            if (minOf(it.width, it.height) >= 480) area else 20_000_000 - area
                        } else if (area >= 160 * 120) area else 10_000_000 + area
                    } ?: error("No YUV stream")
                val input = ImageReader.newInstance(selected.width, selected.height, ImageFormat.YUV_420_888, 2)
                reader = input
                input.setOnImageAvailableListener({ process(it) }, worker)
                manager.openCamera(lens.first, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (closed.get()) { device.close(); return }
                        camera = device
                        val ranges = lens.second[CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES].orEmpty()
                        connect(device, input, ranges.filter { it.upper >= 8 }.minByOrNull { it.upper })
                    }
                    override fun onDisconnected(device: CameraDevice) { device.close(); fail("Camera disconnected") }
                    override fun onError(device: CameraDevice, error: Int) { device.close(); fail("Camera error $error") }
                }, worker)
            } catch (error: Exception) { fail("Camera operation failed", error) }
        }
    }

    @Suppress("DEPRECATION")
    private fun connect(device: CameraDevice, input: ImageReader, fps: android.util.Range<Int>?) {
        try {
            val surface = input.surface
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                if (preview && fps != null) set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
            }.build()
            capture = request
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed.get()) { session.close(); return }
                    stream = session
                    onStatus(if (preview) "دوربین جلو · پیش‌نمایش" else "قرینهٔ تصویر · دوربین جلو رو به بالا")
                    if (preview && isStillFacingUp()) {
                        try {
                            session.setRepeatingRequest(request, null, worker)
                            repeating = true
                        } catch (error: Exception) { fail("Preview could not start", error) }
                    }
                    worker.post(cycle)
                }
                override fun onConfigureFailed(session: CameraCaptureSession) { session.close(); fail("Unsupported preview configuration") }
            }, worker)
        } catch (error: Exception) { fail("Camera operation failed", error) }
    }

    private var repeating = false
    private val cycle = object : Runnable {
        override fun run() {
            if (closed.get()) return
            try {
                val allowed = isStillFacingUp()
                if (preview) {
                    if (allowed && !repeating) {
                        capture?.let { stream?.setRepeatingRequest(it, null, worker) }
                        repeating = true
                    } else if (!allowed && repeating) {
                        stream?.stopRepeating()
                        repeating = false
                    }
                } else if (allowed) {
                    capture?.let { stream?.capture(it, null, worker) }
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
                if (now < nextAt || !isStillFacingUp()) return
                nextAt = now + interval
                val plane = image.planes[0]
                val w = 32
                val h = 24
                val pixels = ByteArray(w * h)
                val offset = plane.buffer.position()
                for (y in 0 until h) for (x in 0 until w) {
                    val column = (x * 2 + 1) * image.width / (w * 2)
                    val row = (y * 2 + 1) * image.height / (h * 2)
                    pixels[y * w + x] = plane.buffer.get(offset + row * plane.rowStride + column * plane.pixelStride)
                }
                val bitmap = if (preview) previewFrame(image) else null
                onFrame(evidence.observe(now, pixels, w, h), bitmap)
            }
        } catch (error: Exception) { fail("Camera operation failed", error) }
    }

    private fun previewFrame(image: Image): Bitmap {
        val side = minOf(image.width, image.height)
        val cropX = (image.width - side) / 2
        val cropY = (image.height - side) / 2
        val size = 500
        val colors = IntArray(size * size)
        val (luma, u, v) = image.planes
        val columns = IntArray(size) { x -> cropX + x * side / size }
        val lumaOffset = luma.buffer.position()
        val uOffset = u.buffer.position()
        val vOffset = v.buffer.position()
        for (y in 0 until size) {
            val row = cropY + y * side / size
            val lumaRow = lumaOffset + row * luma.rowStride
            val uRow = uOffset + row / 2 * u.rowStride
            val vRow = vOffset + row / 2 * v.rowStride
            for (x in 0 until size) {
                val column = columns[x]
                val light = ((luma.buffer.get(lumaRow + column * luma.pixelStride).toInt() and 255) - 16).coerceAtLeast(0)
                val blue = (u.buffer.get(uRow + column / 2 * u.pixelStride).toInt() and 255) - 128
                val red = (v.buffer.get(vRow + column / 2 * v.pixelStride).toInt() and 255) - 128
                val r = ((298 * light + 409 * red + 128) shr 8).coerceIn(0, 255)
                val g = ((298 * light - 100 * blue - 208 * red + 128) shr 8).coerceIn(0, 255)
                val b = ((298 * light + 516 * blue + 128) shr 8).coerceIn(0, 255)
                colors[y * size + x] = (0xff shl 24) or (r shl 16) or (g shl 8) or b
            }
        }
        val bitmap = Bitmap.createBitmap(colors, size, size, Bitmap.Config.ARGB_8888)
        return Bitmap.createBitmap(bitmap, 0, 0, size, size, Matrix().apply {
            postRotate(orientation.toFloat())
            postScale(-1f, 1f)
        }, false)
    }

    fun stop() {
        if (!closed.compareAndSet(false, true)) return
        worker.post {
            worker.removeCallbacksAndMessages(null)
            stream?.close()
            camera?.close()
            reader?.close()
            thread.quitSafely()
        }
    }

    private fun fail(reason: String, error: Exception? = null) {
        if (closed.get()) return
        Log.w("PrayerPixelCamera", reason, error)
        onStatus(unavailable)
        stop()
    }
}
