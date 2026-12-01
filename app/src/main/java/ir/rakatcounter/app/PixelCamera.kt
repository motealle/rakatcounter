package ir.rakatcounter.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicBoolean

internal class PixelCamera(
    context: Context,
    private val preview: Boolean,
    private val isStillFacingUp: (Boolean) -> Boolean,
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
    private var front = true
    private var nextAt = 0L
    private val evidence = VisualEvidence()

    @SuppressLint("MissingPermission")
    fun start() {
        worker.post {
            try {
                val lenses = manager.cameraIdList.map { it to manager.getCameraCharacteristics(it) }
                val lens = lenses.firstOrNull { it.second[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT }
                    ?: lenses.firstOrNull { it.second[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_BACK }
                    ?: error("No usable lens")
                front = lens.second[CameraCharacteristics.LENS_FACING] == CameraCharacteristics.LENS_FACING_FRONT
                val selected = lens.second[CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP]
                    ?.getOutputSizes(ImageFormat.YUV_420_888)?.minByOrNull {
                        val area = it.width * it.height
                        if (area >= 160 * 120) area else 10_000_000 + area
                    } ?: error("No YUV stream")
                val input = ImageReader.newInstance(selected.width, selected.height, ImageFormat.YUV_420_888, 2)
                reader = input
                input.setOnImageAvailableListener({ process(it) }, worker)
                manager.openCamera(lens.first, object : CameraDevice.StateCallback() {
                    override fun onOpened(device: CameraDevice) {
                        if (closed.get()) { device.close(); return }
                        camera = device
                        connect(device, input)
                    }
                    override fun onDisconnected(device: CameraDevice) { device.close(); fail() }
                    override fun onError(device: CameraDevice, error: Int) { device.close(); fail() }
                }, worker)
            } catch (_: Exception) { fail() }
        }
    }

    @Suppress("DEPRECATION")
    private fun connect(device: CameraDevice, input: ImageReader) {
        try {
            val surface = input.surface
            capture = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply { addTarget(surface) }.build()
            device.createCaptureSession(listOf(surface), object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) {
                    if (closed.get()) { session.close(); return }
                    stream = session
                    onStatus(if (front) "قرینهٔ تصویر · دوربین جلو رو به بالا" else "قرینهٔ تصویر · دوربین پشت رو به بالا")
                    worker.post(cycle)
                }
                override fun onConfigureFailed(session: CameraCaptureSession) { session.close(); fail() }
            }, worker)
        } catch (_: Exception) { fail() }
    }

    private val cycle = object : Runnable {
        override fun run() {
            if (closed.get()) return
            try {
                if (isStillFacingUp(front)) {
                    capture?.let { stream?.capture(it, null, worker) }
                }
                worker.postDelayed(this, 250)
            } catch (_: Exception) { fail() }
        }
    }

    private fun process(input: ImageReader) {
        if (closed.get()) return
        try {
            input.acquireLatestImage()?.use { image ->
                val now = SystemClock.elapsedRealtime()
                if (now < nextAt || !isStillFacingUp(front)) return
                nextAt = now + 190
                val plane = image.planes[0]
                val w = 32
                val h = 24
                val pixels = ByteArray(w * h)
                for (y in 0 until h) for (x in 0 until w) {
                    val column = (x * 2 + 1) * image.width / (w * 2)
                    val row = (y * 2 + 1) * image.height / (h * 2)
                    pixels[y * w + x] = plane.buffer.get(row * plane.rowStride + column * plane.pixelStride)
                }
                val bitmap = if (preview) {
                    val colors = IntArray(pixels.size) { i ->
                        val value = pixels[i].toInt() and 255
                        0xff000000.toInt() or (value * 0x010101)
                    }
                    Bitmap.createBitmap(colors, w, h, Bitmap.Config.ARGB_8888)
                } else null
                onFrame(evidence.observe(now, pixels, w, h), bitmap)
            }
        } catch (_: Exception) { fail() }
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

    private fun fail() {
        if (closed.get()) return
        onStatus("قرینهٔ تصویر در دسترس نیست.")
        stop()
    }
}
