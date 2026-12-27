package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraExtensionCharacteristics as X
import android.hardware.camera2.CameraExtensionSession
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.params.ExtensionSessionConfiguration
import android.hardware.camera2.params.OutputConfiguration
import android.os.Build
import android.os.Handler
import android.view.Surface
import androidx.annotation.RequiresApi
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit

private val PhotoMode.extension get() = when (this) {
    PhotoMode.NIGHT -> X.EXTENSION_NIGHT
    PhotoMode.HDR -> X.EXTENSION_HDR
    PhotoMode.PORTRAIT -> X.EXTENSION_BOKEH
    PhotoMode.NORMAL -> error("nessuna elaborazione")
}

/** Le elaborazioni che questa fotocamera dichiara, con le misure con cui le fa. */
internal fun CameraManager.photoModes(id: String): Map<PhotoMode, ModeSizes> {
    if (Build.VERSION.SDK_INT < 31) return emptyMap()
    return runCatching {
        val all = getCameraExtensionCharacteristics(id)
        val offered = all.supportedExtensions
        buildMap {
            for (mode in PhotoMode.entries.drop(1)) {
                val kind = mode.extension
                if (kind !in offered) continue
                val previews = all.getExtensionSupportedSizes(kind, SurfaceTexture::class.java).map { FrameSize(it.width, it.height) }
                val jpegs = all.getExtensionSupportedSizes(kind, ImageFormat.JPEG).map { FrameSize(it.width, it.height) }
                val zoom = Build.VERSION.SDK_INT >= 33 && Q.CONTROL_ZOOM_RATIO in all.getAvailableCaptureRequestKeys(kind)
                put(mode, ModeSizes(photoPreview(previews) ?: continue, jpegSize(jpegs) ?: continue, zoom))
            }
        }
    }.getOrDefault(emptyMap())
}

/** Anteprima e scatto con un'elaborazione del telefono. Le richieste che non prevede le ignora lui. */
@RequiresApi(31)
internal class ExtendedCapture(
    private val device: CameraDevice, private val camera: C, private val lens: Lens, private val preview: Surface, private val executor: Executor,
    callbacks: Handler,
) : AutoCloseable {
    private val reader = JpegReader(checkNotNull(lens.jpeg), callbacks)
    private val session: CameraExtensionSession
    private val ignored = object : CameraExtensionSession.ExtensionCaptureCallback() {}

    init {
        val ready = CompletableFuture<CameraExtensionSession>()
        try {
            device.createExtensionSession(ExtensionSessionConfiguration(lens.mode.extension, listOf(OutputConfiguration(preview), OutputConfiguration(reader.surface)),
                executor, object : CameraExtensionSession.StateCallback() {
                    override fun onConfigured(session: CameraExtensionSession) { if (!ready.complete(session)) session.close() }
                    override fun onConfigureFailed(session: CameraExtensionSession) { ready.completeExceptionally(IllegalStateException()) }
                }))
            session = ready.get(8, TimeUnit.SECONDS)
        } catch (e: Exception) {
            ready.cancel(false)
            reader.close()
            throw e
        }
    }

    fun update(controls: Controls, trigger: Boolean) {
        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            applyControls(camera, controls, lens, null)
        }
        if (trigger && controls.point != null && camera.hasAf() && Build.VERSION.SDK_INT >= 33) runCatching {
            request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_START)
            session.capture(request.build(), executor, ignored)
        }
        request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_IDLE)
        session.setRepeatingRequest(request.build(), executor, ignored)
    }

    fun take(controls: Controls, rotation: Int, file: File) {
        reader.clear()
        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(reader.surface)
            applyControls(camera, controls, lens, null)
            set(Q.JPEG_QUALITY, 95.toByte())
            set(Q.JPEG_ORIENTATION, recordingRotation(lens.orientation, rotation, lens.front))
        }
        session.capture(request.build(), executor, object : CameraExtensionSession.ExtensionCaptureCallback() {
            override fun onCaptureFailed(session: CameraExtensionSession, request: Q) = reader.fail()
        })
        // di notte il telefono somma gli scatti per parecchi secondi
        reader.save(file, 40_000)
    }

    override fun close() {
        runCatching { session.stopRepeating() }
        runCatching { session.close() }
        reader.close()
    }
}
