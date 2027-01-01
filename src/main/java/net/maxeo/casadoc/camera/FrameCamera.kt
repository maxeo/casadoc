package net.maxeo.casadoc.camera

import android.annotation.SuppressLint
import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import java.util.concurrent.Executor
import net.maxeo.casadoc.ui.Reserved

/** La fotocamera di dietro, o quella che c'è; null se non ce n'è una che si possa usare. */
internal fun frameLens(manager: CameraManager): Lens? = runCatching { manager.catalog(still = true).singles.firstOrNull() }.getOrNull()

/**
 * La fotocamera che guarda soltanto: l'anteprima e, accanto, i suoi fotogrammi in grigio uno alla volta, saltando quelli che arrivano
 * mentre [frame] lavora. Non scatta, non registra e non scrive niente; foto e video hanno la loro [CameraSession].
 */
internal class FrameCamera(
    @Suppress("UNUSED_PARAMETER") reserved: Reserved,
    private val manager: CameraManager,
    private val frame: (luma: ByteArray, width: Int, height: Int) -> Unit,
    private val failed: () -> Unit,
) : AutoCloseable {
    private val camera = HandlerThread("codici-camera").apply { start() }
    private val reading = HandlerThread("codici-lettura").apply { start() }
    private val handler = Handler(camera.looper)
    private val reader = Handler(reading.looper)
    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var frames: ImageReader? = null
    private var preview: Surface? = null
    private var lens: Lens? = null
    private var zoom = 1f
    private var torch = false
    @Volatile private var closed = false

    @SuppressLint("MissingPermission")
    fun open(lens: Lens, texture: SurfaceTexture) = post {
        this.lens = lens
        texture.setDefaultBufferSize(lens.previewWidth, lens.previewHeight)
        preview = Surface(texture)
        val size = frameSize(lens)
        frames = ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2).also { it.setOnImageAvailableListener(::arrived, reader) }
        manager.openCamera(lens.id, object : CameraDevice.StateCallback() {
            override fun onOpened(opened: CameraDevice) {
                if (closed) return opened.close()
                device = opened
                post(::configure)
            }
            override fun onDisconnected(gone: CameraDevice) = fail(gone)
            override fun onError(gone: CameraDevice, error: Int) = fail(gone)
        }, handler)
    }

    fun set(zoom: Float, torch: Boolean) = post {
        this.zoom = zoom
        this.torch = torch
        request()
    }

    private fun frameSize(lens: Lens): FrameSize {
        val offered = manager.getCameraCharacteristics(lens.id).get(C.SCALER_STREAM_CONFIGURATION_MAP)
            ?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty().map { FrameSize(it.width, it.height) }
        val wanted = FrameSize(lens.previewWidth, lens.previewHeight)
        return if (wanted in offered) wanted
        else offered.filter { it.width <= 1920 && it.height <= 1440 }.maxByOrNull { it.width * it.height } ?: wanted
    }

    private fun configure() {
        val opened = device ?: return
        val outputs = listOf(preview!!, frames!!.surface).map(::OutputConfiguration)
        opened.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, Executor { handler.post(it) },
            object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    if (closed) return
                    session = configured
                    post(::request)
                }
                override fun onConfigureFailed(configured: CameraCaptureSession) = fail(opened)
            }))
    }

    private fun request() {
        val opened = device ?: return
        val current = session ?: return
        val lens = lens ?: return
        val request = opened.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW)
        request.addTarget(preview!!)
        request.addTarget(frames!!.surface)
        val characteristics = manager.getCameraCharacteristics(lens.id)
        request.applyControls(characteristics, Controls(zoom = zoom), lens, null)
        if (characteristics.get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE) == true)
            request.set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
        if (torch && lens.flash) request.set(Q.FLASH_MODE, Q.FLASH_MODE_TORCH)
        current.setRepeatingRequest(request.build(), null, handler)
    }

    private fun arrived(source: ImageReader) {
        if (closed) return
        val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return
        val width = image.width
        val height = image.height
        val luma = image.use(::luma)
        if (!closed) frame(luma, width, height)
    }

    private fun luma(image: Image): ByteArray {
        val plane = image.planes[0]
        val bytes = plane.buffer
        val out = ByteArray(image.width * image.height)
        for (y in 0 until image.height) {
            bytes.position(y * plane.rowStride)
            bytes.get(out, y * image.width, image.width)
        }
        return out
    }

    // gli errori di Android non portano niente di quello che si sta guardando, ma non servono nemmeno: chi aspetta sa solo che non va
    private fun post(block: () -> Unit) {
        handler.post {
            if (closed) return@post
            try {
                block()
            } catch (e: Exception) {
                failed()
            }
        }
    }

    private fun fail(gone: CameraDevice) {
        gone.close()
        if (!closed) failed()
    }

    override fun close() {
        closed = true
        handler.post {
            runCatching { session?.close() }
            runCatching { device?.close() }
            preview?.release()
            // il lettore di fotogrammi si chiude dal suo filo, finito quello che sta guardando
            val used = frames
            reader.post {
                used?.close()
                reading.quitSafely()
            }
            camera.quitSafely()
        }
    }
}
