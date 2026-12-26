package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.TotalCaptureResult
import android.media.ImageReader
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Il thread Camera2 consegna i risultati; la coda della fotocamera aspetta e scrive il JPEG. */
internal class StillCapture(size: FrameSize, private val callbacks: Handler) : AutoCloseable {
    private val reader = ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 2)
    val surface: Surface get() = reader.surface
    @Volatile private var image: CompletableFuture<ByteArray>? = null
    @Volatile private var latest: TotalCaptureResult? = null

    init {
        reader.setOnImageAvailableListener({ source ->
            runCatching {
                source.acquireNextImage()?.use { jpeg ->
                    val bytes = jpeg.planes[0].buffer
                    image?.complete(ByteArray(bytes.remaining()).also(bytes::get))
                }
            }.onFailure { image?.completeExceptionally(it) }
        }, callbacks)
    }

    private val results = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
            latest = result
        }
    }

    fun take(
        session: CameraCaptureSession, camera: C, lens: Lens, preview: Surface, controls: Controls, rotation: Int, file: File,
    ) {
        val device = session.device
        val metering = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            applyControls(camera, controls, lens, null)
            requestedFlash(camera, controls.flash)
        }
        try {
            latest = null
            val focus = !controls.locked && camera.hasAf()
            if (focus) metering.set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_AUTO)
            session.setRepeatingRequest(metering.build(), results, callbacks)
            if (focus) {
                val started = trigger(session, metering, Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_START)
                awaitResult(started.frameNumber, 1300) {
                    it.get(R.CONTROL_AF_STATE) in listOf(null, R.CONTROL_AF_STATE_FOCUSED_LOCKED, R.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)
                }
            }

            if (latest == null) awaitResult(0, 400) { true }
            val flashNeeded = lens.flash && (controls.flash == Flash.ON || controls.flash == Flash.AUTO &&
                latest?.get(R.CONTROL_AE_STATE) == R.CONTROL_AE_STATE_FLASH_REQUIRED)
            if (flashNeeded || !controls.locked && !exposed(latest)) {
                if (flashNeeded && camera.get(C.CONTROL_AE_LOCK_AVAILABLE) == true) {
                    metering.set(Q.CONTROL_AE_LOCK, false)
                    session.setRepeatingRequest(metering.build(), results, callbacks)
                }
                val started = trigger(session, metering, Q.CONTROL_AE_PRECAPTURE_TRIGGER, Q.CONTROL_AE_PRECAPTURE_TRIGGER_START)
                val first = awaitResult(started.frameNumber, 900) {
                    it.get(R.CONTROL_AE_STATE) == R.CONTROL_AE_STATE_PRECAPTURE || exposed(it)
                }
                if (first != null) awaitResult(first.frameNumber, 1300, ::exposed)
            }

            val jpeg = CompletableFuture<ByteArray>()
            image = jpeg
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(surface)
                applyControls(camera, controls, lens, null)
                if (focus) set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_AUTO)
                if (flashNeeded && camera.get(C.CONTROL_AE_LOCK_AVAILABLE) == true) set(Q.CONTROL_AE_LOCK, false)
                requestedFlash(camera, controls.flash)
                set(Q.CONTROL_CAPTURE_INTENT, Q.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
                if (camera.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.contains(Q.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true)
                    set(Q.NOISE_REDUCTION_MODE, Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                if (camera.get(C.EDGE_AVAILABLE_EDGE_MODES)?.contains(Q.EDGE_MODE_HIGH_QUALITY) == true)
                    set(Q.EDGE_MODE, Q.EDGE_MODE_HIGH_QUALITY)
                if (!flashNeeded && camera.availableCaptureRequestKeys?.contains(Q.CONTROL_ENABLE_ZSL) == true)
                    set(Q.CONTROL_ENABLE_ZSL, true)
                set(Q.JPEG_QUALITY, 95.toByte())
                set(Q.JPEG_ORIENTATION, recordingRotation(lens.orientation, rotation, lens.front))
            }
            session.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
                override fun onCaptureFailed(session: CameraCaptureSession, request: Q, failure: CaptureFailure) {
                    jpeg.completeExceptionally(IllegalStateException())
                }
                override fun onCaptureBufferLost(session: CameraCaptureSession, request: Q, target: Surface, frameNumber: Long) {
                    if (target == surface) jpeg.completeExceptionally(IllegalStateException())
                }
            }, callbacks)
            captureAside(file).writeBytes(jpeg.get(6, TimeUnit.SECONDS))
            publishCapture(file)
        } finally {
            image = null
            captureAside(file).delete()
            if (!controls.locked && camera.hasAf()) {
                metering.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_CANCEL)
                runCatching { session.capture(metering.build(), null, callbacks) }
            }
        }
    }

    private fun trigger(session: CameraCaptureSession, request: Q.Builder, key: Q.Key<Int>, value: Int): TotalCaptureResult {
        val reply = CompletableFuture<TotalCaptureResult>()
        request.set(key, value)
        session.capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
                latest = result
                reply.complete(result)
            }
            override fun onCaptureFailed(session: CameraCaptureSession, request: Q, failure: CaptureFailure) {
                reply.completeExceptionally(IllegalStateException())
            }
        }, callbacks)
        request.set(key, 0)
        return reply.get(2, TimeUnit.SECONDS)
    }

    private fun awaitResult(frame: Long, timeout: Long, ready: (TotalCaptureResult) -> Boolean): TotalCaptureResult? {
        val limit = SystemClock.elapsedRealtime() + timeout
        do {
            val result = latest
            if (result != null && result.frameNumber >= frame && ready(result)) return result
            Thread.sleep(25)
        } while (SystemClock.elapsedRealtime() < limit)
        return null
    }

    private fun exposed(result: TotalCaptureResult?) = result == null || result.get(R.CONTROL_AE_STATE) in
        listOf(null, R.CONTROL_AE_STATE_CONVERGED, R.CONTROL_AE_STATE_FLASH_REQUIRED, R.CONTROL_AE_STATE_LOCKED)

    override fun close() = reader.close()
}

internal fun Q.Builder.requestedFlash(camera: C, flash: Flash) {
    if (camera.get(C.FLASH_INFO_AVAILABLE) != true) return
    val mode = when (flash) {
        Flash.AUTO -> Q.CONTROL_AE_MODE_ON_AUTO_FLASH
        Flash.ON -> Q.CONTROL_AE_MODE_ON_ALWAYS_FLASH
        Flash.OFF -> Q.CONTROL_AE_MODE_ON
    }
    if (camera.get(C.CONTROL_AE_AVAILABLE_MODES)?.contains(mode) == true) set(Q.CONTROL_AE_MODE, mode)
}
