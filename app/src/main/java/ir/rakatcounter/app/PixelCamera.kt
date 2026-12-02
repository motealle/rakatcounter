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
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

internal class PixelCamera(
    context: Context,
    private val preview: Boolean,
    private val isStillFacingUp: () -> Boolean,
    private val onFrame: (VisualCue, Bitmap?, ByteArray) -> Unit,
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
    private val neural = NeuralPose(context)
    private var processing = false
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
                if (processing || now < nextAt || !isStillFacingUp()) return
                nextAt = now + interval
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
                val fallback = evidence.observe(now, pixels, w, h)
                processing = true
                neural.process(modelFrame(image), fallback, pixels, Executor { worker.post(it) }) { cue ->
                    processing = false
                    if (!closed.get()) onFrame(cue, bitmap, pixels)
                }
            }
        } catch (error: Exception) { fail("Camera operation failed", error) }
    }

    private fun modelFrame(image: Image): Bitmap {
        val width = image.width
        val height = image.height
        val step = maxOf(1, minOf(width, height) / 480)
        val w = width / step
        val h = height / step
        val colors = IntArray(w * h)
        val (y, u, v) = image.planes
        val y0 = y.buffer.position()
        val u0 = u.buffer.position()
        val v0 = v.buffer.position()
        for (row in 0 until h) for (col in 0 until w) {
            val srcX = col * step
            val srcY = row * step
            val yi = y0 + srcY * y.rowStride + srcX * y.pixelStride
            val ui = u0 + srcY / 2 * u.rowStride + srcX / 2 * u.pixelStride
            val vi = v0 + srcY / 2 * v.rowStride + srcX / 2 * v.pixelStride
            val l = ((y.buffer.get(yi).toInt() and 255) - 16).coerceAtLeast(0) * 298
            val a = (u.buffer.get(ui).toInt() and 255) - 128
            val b = (v.buffer.get(vi).toInt() and 255) - 128
            val r = ((l + 409 * b + 128) shr 8).coerceIn(0, 255)
            val g = ((l - 100 * a - 208 * b + 128) shr 8).coerceIn(0, 255)
            val bl = ((l + 516 * a + 128) shr 8).coerceIn(0, 255)
            colors[row * w + col] = android.graphics.Color.rgb(r, g, bl)
        }
        val bitmap = Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
        return Bitmap.createBitmap(bitmap, 0, 0, w, h, Matrix().apply {
            postRotate(orientation.toFloat())
            postScale(-1f, 1f)
        }, false)
    }

    private fun previewFrame(image: Image): Bitmap {
        val side = minOf(image.width, image.height)
        val cropX = (image.width - side) / 2
        val cropY = (image.height - side) / 2
        val size = 500
        val colors = IntArray(size * size)
        val luma = image.planes[0]
        val columns = IntArray(size) { x -> cropX + x * side / size }
        val lumaOffset = luma.buffer.position()
        for (y in 0 until size) {
            val row = cropY + y * side / size
            val lumaRow = lumaOffset + row * luma.rowStride
            for (x in 0 until size) {
                val column = columns[x]
                val light = luma.buffer.get(lumaRow + column * luma.pixelStride).toInt() and 255
                val gray = ((light - 124) * 1.34f + 124).toInt().coerceIn(0, 255)
                colors[y * size + x] = 0xff000000.toInt() or (gray * 0x010101)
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
            neural.close()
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
