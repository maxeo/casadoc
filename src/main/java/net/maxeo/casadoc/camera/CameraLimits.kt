package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.HardwareBuffer
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.media.ImageReader
import android.os.Build
import android.view.Surface

/**
 * Il telefono accetta queste due fotocamere insieme, ognuna con anteprima e registrazione? Null se non lo sa dire. Un sì può essere
 * smentito all'apertura, quindi serve solo a togliere qualità, mai ad aggiungerne. [device] è la prima fotocamera, già aperta.
 */
internal fun CameraManager.accepts(lenses: List<Lens>, quality: Quality, device: CameraDevice?, snap: FrameSize? = null): Boolean? {
    val closing = mutableListOf<() -> Unit>()
    return try {
        val tracks = tracksFor(lenses, quality)
        val outputs = lenses.mapIndexed { i, lens ->
            val texture = SurfaceTexture(false).apply { setDefaultBufferSize(lens.previewWidth, lens.previewHeight) }
            val preview = Surface(texture)
            // Stessa misura e stesso uso dell'ingresso di un encoder, senza occuparne uno.
            val movie = ImageReader.newInstance(tracks[i].width, tracks[i].height, ImageFormat.PRIVATE, 2, HardwareBuffer.USAGE_VIDEO_ENCODE)
            val still = snap?.takeIf { i == 0 }?.let { ImageReader.newInstance(it.width, it.height, ImageFormat.JPEG, 1) }
            closing += { preview.release(); texture.release(); movie.close(); still?.close() }
            listOfNotNull(preview, movie.surface, still?.surface).map { surface ->
                OutputConfiguration(surface).apply { lens.physical?.let { setPhysicalCameraId(it) } }
            }
        }
        if (lenses.map { it.id }.distinct().size == 1) device?.isSessionConfigurationSupported(session(outputs.flatten()))
        else if (Build.VERSION.SDK_INT >= 30) {
            isConcurrentSessionConfigurationSupported(lenses.indices.associate { lenses[it].id to session(outputs[it]) })
        } else null
    } catch (_: Exception) {
        null
    } finally {
        closing.forEach { it() }
    }
}

private fun session(outputs: List<OutputConfiguration>) =
    SessionConfiguration(SessionConfiguration.SESSION_REGULAR, outputs, Runnable::run, object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) = Unit
        override fun onConfigureFailed(session: CameraCaptureSession) = Unit
    })
