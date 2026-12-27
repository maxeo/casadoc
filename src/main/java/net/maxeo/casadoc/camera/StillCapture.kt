package net.maxeo.casadoc.camera

import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.CaptureResult as R
import android.hardware.camera2.TotalCaptureResult
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Il thread Camera2 consegna i risultati; la coda della fotocamera aspetta e scrive il JPEG. */
internal class StillCapture(size: FrameSize, private val callbacks: Handler, images: Int) : AutoCloseable {
    private val reader = JpegReader(size, callbacks, images)
    val surface: Surface get() = reader.surface
    @Volatile private var latest: TotalCaptureResult? = null

    private val results = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
            latest = result
        }
    }

    fun take(
        session: CameraCaptureSession, camera: C, lens: Lens, preview: Surface, controls: Controls, rotation: Int, file: File,
        measured: Exposure?,
    ) {
        val device = session.device
        val metering = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(preview)
            applyControls(camera, controls, lens, null)
            requestedFlash(camera, controls.flash)
            applyManual(controls.manual, lens, measured, 125_000_000)
        }
        val byHand = lens.manual != null && controls.manual.exposed
        try {
            latest = null
            val focus = !controls.locked && controls.manual.focus == null && camera.hasAf()
            if (focus) metering.set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_AUTO)
            session.setRepeatingRequest(metering.build(), results, callbacks)
            if (focus) {
                val started = trigger(session, metering, Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_START)
                awaitResult(started.frameNumber, 1300) {
                    it.get(R.CONTROL_AF_STATE) in listOf(null, R.CONTROL_AF_STATE_FOCUSED_LOCKED, R.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)
                }
            }

            if (latest == null) awaitResult(0, 400) { true }
            val flashNeeded = !byHand && lens.flash && (controls.flash == Flash.ON || controls.flash == Flash.AUTO &&
                latest?.get(R.CONTROL_AE_STATE) == R.CONTROL_AE_STATE_FLASH_REQUIRED)
            if (flashNeeded || !byHand && !controls.locked && !exposed(latest)) {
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

            reader.clear()
            val request = still(device, camera, lens, controls, rotation).apply {
                if (focus) set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_AUTO)
                if (flashNeeded && camera.get(C.CONTROL_AE_LOCK_AVAILABLE) == true) set(Q.CONTROL_AE_LOCK, false)
                requestedFlash(camera, controls.flash)
                if (camera.get(C.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)?.contains(Q.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true)
                    set(Q.NOISE_REDUCTION_MODE, Q.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                if (camera.get(C.EDGE_AVAILABLE_EDGE_MODES)?.contains(Q.EDGE_MODE_HIGH_QUALITY) == true)
                    set(Q.EDGE_MODE, Q.EDGE_MODE_HIGH_QUALITY)
                applyManual(controls.manual, lens, measured, Long.MAX_VALUE)
                if (byHand && lens.flash && controls.flash == Flash.ON) set(Q.FLASH_MODE, Q.FLASH_MODE_SINGLE)
                if (!flashNeeded && !byHand && !lens.atFull && camera.availableCaptureRequestKeys?.contains(Q.CONTROL_ENABLE_ZSL) == true)
                    set(Q.CONTROL_ENABLE_ZSL, true)
                if (lens.atFull && lens.fullSize?.remosaic == true && Build.VERSION.SDK_INT >= 31) fullPixels()
            }
            session.capture(request.build(), failures, callbacks)
            // un tempo lungo scelto a mano si aspetta tutto, e la risoluzione piena ci mette di più
            reader.save(file, 6_000 + (controls.manual.time ?: 0) / 1_000_000 * 3 + if (lens.atFull) 14_000 else 0)
        } finally {
            if (!controls.locked && controls.manual.focus == null && camera.hasAf()) {
                metering.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_CANCEL)
                runCatching { session.capture(metering.build(), null, callbacks) }
            }
        }
    }

    private val failures = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureFailed(session: CameraCaptureSession, request: Q, failure: CaptureFailure) = reader.fail()
        override fun onCaptureBufferLost(session: CameraCaptureSession, request: Q, target: Surface, frameNumber: Long) {
            if (target == surface) reader.fail()
        }
    }

    private fun still(device: CameraDevice, camera: C, lens: Lens, controls: Controls, rotation: Int) =
        device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
            addTarget(surface)
            applyControls(camera, controls, lens, null)
            set(Q.CONTROL_CAPTURE_INTENT, Q.CONTROL_CAPTURE_INTENT_STILL_CAPTURE)
            set(Q.JPEG_QUALITY, 95.toByte())
            set(Q.JPEG_ORIENTATION, recordingRotation(lens.orientation, rotation, lens.front))
        }

    /** Una foto via l'altra col fuoco e la luce dell'anteprima, senza flash: una si scrive mentre la fotocamera fa quella dopo. */
    fun burst(
        session: CameraCaptureSession, camera: C, lens: Lens, preview: Surface, controls: Controls, rotation: Int, measured: Exposure?,
        room: Int, stop: () -> Boolean, file: (Int) -> File, taken: (File) -> Unit,
    ) {
        reader.clear()
        val request = still(session.device, camera, lens, controls, rotation).apply {
            addTarget(preview)
            requestedFlash(camera, Flash.OFF)
            applyManual(controls.manual, lens, measured, 125_000_000)
        }.build()
        var asked = 0
        var done = 0
        var failed = 0
        while (true) {
            while (asked - done < 2 && asked < room && failed < 3 && (asked == 0 || !stop())) {
                session.capture(request, failures, callbacks)
                asked++
            }
            if (asked == done) break
            done++
            val next = file(done)
            if (runCatching { reader.save(next, 4_000) }.onFailure { failed++ }.isSuccess) taken(next)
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
