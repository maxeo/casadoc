package net.maxeo.casadoc.camera

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CaptureRequest as Q
import android.hardware.camera2.params.MeteringRectangle
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.view.Surface
import net.maxeo.casadoc.video.PairPoint
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLongArray

internal data class Controls(
    val zoom: Float = 1f, val locked: Boolean = false, val point: Point? = null, val flash: Flash = Flash.OFF, val zoomIndex: Int = 0,
    val torch: Boolean = false, val face: Boolean = false,
    val exposure: Int = 0, val exposureIndex: Int = 0, val steady: Steady = Steady.ON,
)
internal data class Point(val index: Int, val x: Float, val y: Float)

/** I callback usano un thread separato dalla coda che aspetta l'apertura e possiede le risorse. */
internal class CameraSession(
    private val manager: CameraManager,
    private val callbacks: Handler,
    private val lenses: List<Lens>,
    private val fps: Int,
    both: Boolean,
    private val seen: (index: Int, face: PairPoint) -> Unit = { _, _ -> },
    private val lost: (second: Boolean) -> Unit,
) : AutoCloseable {
    @Volatile private var both = both
    private val executor = Executor { callbacks.post(it) }
    private val characteristics = lenses.associate { it.id to manager.getCameraCharacteristics(it.id) }
    private val devices = mutableMapOf<String, CameraDevice>()
    private val sessions = mutableMapOf<String, CameraCaptureSession>()
    private val targets = mutableListOf<List<Surface>>()
    private val first = AtomicLongArray(lenses.size)
    fun firstNs(index: Int) = if (index < lenses.size) first.get(index) else 0
    fun latestNs(index: Int) = if (index < lenses.size) latest.get(index) else 0
    private val latest = AtomicLongArray(lenses.size)
    private val last = AtomicLongArray(lenses.size)

    // Alcuni dispositivi restano aperti anche quando la coda dei fotogrammi si blocca.
    fun stalled(index: Int, start: Long, now: Long) = frameStalled(start, last.get(index), now)
    @Volatile private var closed = false
    private var filming = false
    private var still: StillCapture? = null

    // Ogni accensione della seconda ha il suo numero: i risultati rimasti indietro da quella prima non contano.
    @Volatile private var epoch = if (both) 1 else 0
    @Volatile private var secondSequence = -1
    @Volatile private var drained = CompletableFuture<Unit>()

    fun device(id: String) = devices[id]

    /** Adesso, sull'orologio che questa fotocamera scrive sui fotogrammi. */
    fun nowNs(): Long {
        val source = characteristics.getValue(lenses.first().id).get(C.SENSOR_INFO_TIMESTAMP_SOURCE)
        return if (source == C.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME) SystemClock.elapsedRealtimeNanos() else System.nanoTime()
    }

    @SuppressLint("MissingPermission")
    private fun open(id: String): CameraDevice {
        val future = CompletableFuture<CameraDevice>()
        manager.openCamera(id, executor, object : CameraDevice.StateCallback() {
            override fun onOpened(device: CameraDevice) {
                if (!future.complete(device)) device.close()
            }
            override fun onError(device: CameraDevice, error: Int) = onDisconnected(device)
            override fun onDisconnected(device: CameraDevice) {
                device.close()
                if (!future.completeExceptionally(IllegalStateException()) && !closed) lost(id != lenses.first().id)
            }
        })
        try {
            return future.get(8, TimeUnit.SECONDS)
        } catch (e: Exception) {
            if (!future.cancel(false) && !future.isCompletedExceptionally) future.getNow(null)?.close()
            throw e
        }
    }

    fun configure(textures: List<SurfaceTexture>, outputs: List<Surface>) {
        filming = outputs.isNotEmpty()
        still = lenses.singleOrNull()?.jpeg?.let { StillCapture(it, callbacks) }
        lenses.forEachIndexed { i, lens ->
            textures[i].setDefaultBufferSize(lens.previewWidth, lens.previewHeight)
            targets.add(listOfNotNull(Surface(textures[i]), outputs.getOrNull(i)))
            devices.getOrPut(lens.id) { open(lens.id) }
        }
        // Tutte le camere concorrenti devono essere aperte prima di configurare la prima.
        val pending = devices.mapValues { (id, device) ->
            val configs = indices(id).flatMap { i ->
                targets[i].map { surface ->
                    OutputConfiguration(surface).apply { lenses[i].physical?.let { setPhysicalCameraId(it) } }
                }
            } + listOfNotNull(still?.let { OutputConfiguration(it.surface) })
            val future = CompletableFuture<CameraCaptureSession>()
            device.createCaptureSession(SessionConfiguration(SessionConfiguration.SESSION_REGULAR, configs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(session: CameraCaptureSession) {
                        if (closed || !future.complete(session)) session.close()
                    }
                    override fun onConfigureFailed(session: CameraCaptureSession) {
                        future.completeExceptionally(IllegalStateException())
                    }
                }))
            future
        }
        pending.forEach { (id, future) -> sessions[id] = future.get(8, TimeUnit.SECONDS) }
    }

    private fun indices(id: String) = lenses.indices.filter { lenses[it].id == id }

    private val watching = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) = watch(session, request, result)
    }

    /** Il volto più grande visto dalla fotocamera davanti, in parti della sua immagine com'è sul sensore. */
    private fun watch(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
        if (closed || request.get(Q.STATISTICS_FACE_DETECT_MODE) != Q.STATISTICS_FACE_DETECT_MODE_SIMPLE) return
        val face = result.get(CaptureResult.STATISTICS_FACES)?.maxByOrNull { it.bounds.width() * it.bounds.height() }?.bounds ?: return
        val id = session.device.id
        val index = lenses.indexOfFirst { it.id == id && it.front }.takeIf { it >= 0 } ?: return
        val area = characteristics.getValue(id).area(request.get(Q.SCALER_CROP_REGION))?.let { streamed(it, lenses[index]) } ?: return
        seen(index, PairPoint((face.exactCenterX() - area.left) / area.width(), (face.exactCenterY() - area.top) / area.height()))
    }

    private val timestamps = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureSequenceCompleted(session: CameraCaptureSession, sequenceId: Int, frameNumber: Long) =
            ended(session, sequenceId)
        override fun onCaptureSequenceAborted(session: CameraCaptureSession, sequenceId: Int) = ended(session, sequenceId)
        private fun ended(session: CameraCaptureSession, sequence: Int) {
            if (!both && session.device.id == lenses.last().id && sequence == secondSequence) drained.complete(Unit)
        }

        private val missing = mutableSetOf<Pair<Long, Surface>>()
        override fun onCaptureBufferLost(session: CameraCaptureSession, request: Q, target: Surface, frameNumber: Long) {
            if (targets.any { it.last() == target }) missing.add(frameNumber to target)
        }

        @Suppress("DEPRECATION")
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
            if (closed) return
            watch(session, request, result)
            for (i in lenses.indices) {
                if (lenses[i].id != session.device.id || i == 1 && request.tag != epoch || missing.remove(result.frameNumber to targets[i].last())) continue
                last.set(i, SystemClock.elapsedRealtime())
                val id = lenses[i].physical
                val sensor = when {
                    id == null -> result
                    Build.VERSION.SDK_INT >= 31 -> result.physicalCameraTotalResults[id]
                    else -> result.physicalCameraResults[id]
                }
                val stamp = sensor?.get(CaptureResult.SENSOR_TIMESTAMP) ?: result.get(CaptureResult.SENSOR_TIMESTAMP)
                stamp?.let {
                    first.compareAndSet(i, 0, it)
                    latest.set(i, it)
                }
            }
        }
    }

    fun update(controls: Controls, trigger: Boolean = false) {
        for (id in sessions.keys) {
            // La seconda può sparire prima che arrivi il suo avviso: la prima non deve accorgersene.
            if (id == lenses.first().id) send(id, controls, trigger) else runCatching { send(id, controls, trigger) }
        }
    }

    private fun send(id: String, controls: Controls, trigger: Boolean = false) {
        val streams = indices(id).filter { it == 0 || both }
        if (streams.isEmpty()) return
        val session = sessions.getValue(id)
        val camera = characteristics.getValue(id)
        val request = devices.getValue(id).createCaptureRequest(if (filming) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        streams.forEach { i -> targets[i].forEach(request::addTarget) }
        request.setTag(if (1 in streams) epoch else 0)
        val local = controls.copy(zoom = if (controls.zoomIndex in streams) controls.zoom else 1f,
            point = controls.point?.takeIf { it.index in streams }, exposure = if (controls.exposureIndex in streams) controls.exposure else 0,
            steady = lenses[streams.first()].steady(controls.steady))
        request.applyControls(camera, local, lenses[streams.first()], fps.takeIf { still == null })
        if (still != null) request.requestedFlash(camera, controls.flash)
        else if (controls.torch && camera.get(C.FLASH_INFO_AVAILABLE) == true) request.set(Q.FLASH_MODE, Q.FLASH_MODE_TORCH)
        val watched = controls.face && streams.any { lenses[it].front && lenses[it].faces }
        if (watched) request.set(Q.STATISTICS_FACE_DETECT_MODE, Q.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        val callback = if (filming) timestamps else if (watched) watching else null
        if (trigger && (local.point != null || local.locked) && camera.hasAf()) {
            request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_START)
            session.capture(request.build(), callback, callbacks)
            request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_IDLE)
        }
        val sequence = session.setRepeatingRequest(request.build(), callback, callbacks)
        if (1 in streams) secondSequence = sequence
    }

    /** Accende o spegne la seconda cambiando solo le richieste: le sessioni restano quelle. */
    fun second(on: Boolean, controls: Controls) {
        val id = lenses[1].id
        if (on) {
            listOf(first, latest, last).forEach { it.set(1, 0) }
            drained = CompletableFuture()
            epoch++
            both = true
            send(id, controls)
        } else {
            both = false
            if (id == lenses.first().id) send(id, controls) else sessions.getValue(id).stopRepeating()
        }
    }

    /** Aspetta gli ultimi fotogrammi della seconda appena spenta: chiudendo prima il suo filmato, resterebbero in coda. */
    fun drain() {
        runCatching { drained.get(1500, TimeUnit.MILLISECONDS) }
    }

    fun shoot(controls: Controls, rotation: Int, file: File) {
        val lens = lenses.single()
        checkNotNull(still).take(sessions.getValue(lens.id), characteristics.getValue(lens.id), lens,
            targets.single().first(), controls, rotation, file)
    }

    override fun close() {
        closed = true
        for (session in sessions.values) {
            runCatching { session.stopRepeating() }
            runCatching { session.close() }
        }
        devices.values.forEach { runCatching { it.close() } }
        targets.forEach { it.first().release() }
        still?.close()
    }
}

internal fun C.hasAf() = get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(Q.CONTROL_AF_MODE_AUTO) == true

/** Dove stanno i volti: con lo zoom di Android 11 le misure sono già quelle dell'immagine ingrandita, prima era il ritaglio a dirlo. */
private fun C.area(crop: Rect?) =
    if (Build.VERSION.SDK_INT >= 30 && get(C.CONTROL_ZOOM_RATIO_RANGE) != null) get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
    else crop ?: get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE)

/** La fascia del sensore che finisce nell'immagine. */
private fun streamed(area: Rect, lens: Lens): Rect {
    val w = if (lens.jpeg == null) 16 else lens.previewWidth
    val h = if (lens.jpeg == null) 9 else lens.previewHeight
    val height = minOf(area.height(), area.width() * h / w)
    val width = minOf(area.width(), area.height() * w / h)
    return Rect(area.centerX() - width / 2, area.centerY() - height / 2, area.centerX() + width / 2, area.centerY() + height / 2)
}

internal fun Q.Builder.applyControls(camera: C, controls: Controls, lens: Lens, fps: Int?) {
    if (fps != null) camera.get(C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.filter { it.upper == fps }?.maxByOrNull { it.lower }
        ?.let { set(Q.CONTROL_AE_TARGET_FPS_RANGE, it) }
    if (fps != null && controls.steady == Steady.OFF) {
        set(Q.CONTROL_VIDEO_STABILIZATION_MODE, Q.CONTROL_VIDEO_STABILIZATION_MODE_OFF)
        set(Q.LENS_OPTICAL_STABILIZATION_MODE, Q.LENS_OPTICAL_STABILIZATION_MODE_OFF)
    } else if (fps != null && controls.steady == Steady.STRONG && Build.VERSION.SDK_INT >= 33)
        set(Q.CONTROL_VIDEO_STABILIZATION_MODE, Q.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION)
    else if (fps != null && camera.get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)?.contains(Q.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true)
        set(Q.CONTROL_VIDEO_STABILIZATION_MODE, Q.CONTROL_VIDEO_STABILIZATION_MODE_ON)
    else if (camera.get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(Q.LENS_OPTICAL_STABILIZATION_MODE_ON) == true)
        set(Q.LENS_OPTICAL_STABILIZATION_MODE, Q.LENS_OPTICAL_STABILIZATION_MODE_ON)
    if (camera.get(C.CONTROL_AE_LOCK_AVAILABLE) == true) set(Q.CONTROL_AE_LOCK, controls.locked)
    if (camera.hasAf() && (controls.locked || controls.point != null)) set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_AUTO)
    camera.get(C.CONTROL_AE_COMPENSATION_RANGE)?.let { set(Q.CONTROL_AE_EXPOSURE_COMPENSATION, it.clamp(controls.exposure)) }
    var area = camera.get(C.SENSOR_INFO_ACTIVE_ARRAY_SIZE) ?: return
    if (Build.VERSION.SDK_INT >= 30 && camera.get(C.CONTROL_ZOOM_RATIO_RANGE) != null) {
        set(Q.CONTROL_ZOOM_RATIO, camera.get(C.CONTROL_ZOOM_RATIO_RANGE)!!.clamp(controls.zoom))
    } else {
        val ratio = controls.zoom.coerceAtLeast(1f)
        val w = (area.width() / (2 * ratio)).toInt()
        val h = (area.height() / (2 * ratio)).toInt()
        area = Rect(area.centerX() - w, area.centerY() - h, area.centerX() + w, area.centerY() + h)
        set(Q.SCALER_CROP_REGION, area)
    }
    val point = controls.point ?: return
    // Il punto dell'anteprima appartiene alla fascia del sensore usata dal flusso.
    area = streamed(area, lens)
    val size = (minOf(area.width(), area.height()) / 8).coerceAtLeast(1)
    val x = (area.left + point.x * area.width()).toInt() - size / 2
    val y = (area.top + point.y * area.height()).toInt() - size / 2
    val regions = arrayOf(MeteringRectangle(x.coerceIn(area.left, area.right - size),
        y.coerceIn(area.top, area.bottom - size), size, size, MeteringRectangle.METERING_WEIGHT_MAX))
    if ((camera.get(C.CONTROL_MAX_REGIONS_AF) ?: 0) > 0) set(Q.CONTROL_AF_REGIONS, regions)
    if ((camera.get(C.CONTROL_MAX_REGIONS_AE) ?: 0) > 0) set(Q.CONTROL_AE_REGIONS, regions)
}
