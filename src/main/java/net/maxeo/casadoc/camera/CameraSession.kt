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
import android.util.Range
import android.view.Surface
import androidx.annotation.RequiresApi
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.video.PairPoint
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLongArray

internal data class Controls(
    val zoom: Float = 1f, val locked: Boolean = false, val point: Point? = null, val flash: Flash = Flash.OFF, val zoomIndex: Int = 0,
    val torch: Boolean = false, val face: Boolean = false,
    val exposure: Int = 0, val exposureIndex: Int = 0, val steady: Steady = Steady.ON, val manual: Manual = Manual(),
)
internal data class Point(val index: Int, val x: Float, val y: Float)

/** I callback usano un thread separato dalla coda che aspetta l'apertura e possiede le risorse. */
internal class CameraSession(
    /** Senza la finestra del telefono la fotocamera non si apre: Android la toglierebbe, ma un fotogramma passa. */
    @Suppress("UNUSED_PARAMETER") reserved: Reserved,
    private val manager: CameraManager,
    private val callbacks: Handler,
    private val lenses: List<Lens>,
    private val fps: Int,
    both: Boolean,
    /** Registrando: la qualità del rallentatore, e la misura delle foto che si possono scattare intanto. */
    private val slow: Quality? = null,
    private val snap: FrameSize? = null,
    /** Accelerando il filmato riceve solo i fotogrammi chiesti con [frame]; gli altri vanno all'anteprima. */
    private val sparse: Boolean = false,
    /** L'ultima misura automatica della luce, da cui partono i comandi manuali. */
    @Volatile var measured: Exposure? = null,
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
    /** Non null mentre si aspettano fuoco e luce: i fotogrammi vanno solo all'anteprima. */
    @Volatile private var settling: CompletableFuture<Unit>? = null
    private var still: StillCapture? = null
    private var extended: AutoCloseable? = null
    private var snapper: JpegReader? = null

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
        val photo = lenses.singleOrNull()?.takeIf { it.jpeg != null }
        val extending = photo != null && photo.mode != PhotoMode.NORMAL
        still = if (photo == null || extending) null else StillCapture(photo.jpeg!!, callbacks, if (photo.atFull) 1 else 2)
        snapper = snap?.let { JpegReader(it, callbacks) }
        lenses.forEachIndexed { i, lens ->
            // ad alta velocità anteprima e filmato devono avere la stessa misura
            textures[i].setDefaultBufferSize(slow?.width ?: lens.previewWidth, slow?.height ?: lens.previewHeight)
            targets.add(listOfNotNull(Surface(textures[i]), outputs.getOrNull(i)))
            devices.getOrPut(lens.id) { open(lens.id) }
        }
        if (extending && Build.VERSION.SDK_INT >= 31) {
            extended = ExtendedCapture(devices.getValue(photo.id), characteristics.getValue(photo.id), photo, targets.single().first(), executor, callbacks)
            return
        }
        // Tutte le camere concorrenti devono essere aperte prima di configurare la prima.
        val pending = devices.mapValues { (id, device) ->
            val configs = indices(id).flatMap { i ->
                targets[i].map { surface ->
                    OutputConfiguration(surface).apply { lenses[i].physical?.let { setPhysicalCameraId(it) } }
                }
            } + listOfNotNull(still?.let { OutputConfiguration(it.surface).apply { if (photo?.remosaic == true && Build.VERSION.SDK_INT >= 31) full() } },
                snapper?.takeIf { id == lenses.first().id }?.let { OutputConfiguration(it.surface) })
            val future = CompletableFuture<CameraCaptureSession>()
            device.createCaptureSession(SessionConfiguration(if (slow != null) SessionConfiguration.SESSION_HIGH_SPEED else SessionConfiguration.SESSION_REGULAR, configs, executor,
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
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
            measure(session, result)
            watch(session, request, result)
        }
    }

    private fun measure(session: CameraCaptureSession, result: TotalCaptureResult) {
        if (session.device.id != lenses.first().id || result.get(CaptureResult.CONTROL_AE_MODE) == Q.CONTROL_AE_MODE_OFF) return
        val iso = (result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return) * (result.get(CaptureResult.CONTROL_POST_RAW_SENSITIVITY_BOOST) ?: 100) / 100
        measured = Exposure(iso, result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return)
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
            measure(session, result)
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

    private val settled = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) {
            measure(session, result)
            if (result.sharp() && result.lit()) settling?.complete(Unit)
        }
    }

    /**
     * Cambiando velocità la fotocamera ricomincia a cercare fuoco e luce, e rallentato quel secondo ne dura otto: il filmato parte quando
     * li ha trovati, o comunque dopo poco.
     */
    fun settle(controls: Controls, trigger: Boolean) {
        val ready = CompletableFuture<Unit>().also { settling = it }
        update(controls, trigger)
        runCatching { ready.get(2, TimeUnit.SECONDS) }
        settling = null
    }

    fun update(controls: Controls, trigger: Boolean = false) {
        for (id in sessions.keys) {
            // La seconda può sparire prima che arrivi il suo avviso: la prima non deve accorgersene.
            if (id == lenses.first().id) send(id, controls, trigger) else runCatching { send(id, controls, trigger) }
        }
        if (Build.VERSION.SDK_INT >= 31) (extended as? ExtendedCapture)?.update(controls, trigger)
    }

    /** I flussi che questa fotocamera riempie adesso. */
    private fun streams(id: String) = indices(id).filter { it == 0 || both }

    private fun send(id: String, controls: Controls, trigger: Boolean = false) {
        val streams = streams(id)
        if (streams.isEmpty()) return
        val session = sessions.getValue(id)
        val request = request(id, streams, controls, if (filming) CameraDevice.TEMPLATE_RECORD else CameraDevice.TEMPLATE_PREVIEW)
        val watched = request.get(Q.STATISTICS_FACE_DETECT_MODE) == Q.STATISTICS_FACE_DETECT_MODE_SIMPLE
        val callback = if (settling != null) settled else if (filming) timestamps else if (watched || lenses[streams.first()].manual != null) watching else null
        val aimed = controls.locked || controls.point?.index in streams
        if (trigger && aimed && characteristics.getValue(id).hasAf() && controls.manual.focus == null) {
            request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_START)
            if (session is CameraConstrainedHighSpeedCaptureSession) session.captureBurst(session.createHighSpeedRequestList(request.build()), callback, callbacks)
            else session.capture(request.build(), callback, callbacks)
            request.set(Q.CONTROL_AF_TRIGGER, Q.CONTROL_AF_TRIGGER_IDLE)
        }
        val sequence = if (session is CameraConstrainedHighSpeedCaptureSession) {
            session.setRepeatingBurst(session.createHighSpeedRequestList(request.build()), callback, callbacks)
        } else session.setRepeatingRequest(request.build(), callback, callbacks)
        if (1 in streams) secondSequence = sequence
    }

    private fun request(id: String, streams: List<Int>, controls: Controls, template: Int, movie: Boolean = false): Q.Builder {
        val camera = characteristics.getValue(id)
        val request = devices.getValue(id).createCaptureRequest(template)
        streams.forEach { i -> (if (settling != null || sparse && !movie) targets[i].take(1) else targets[i]).forEach(request::addTarget) }
        request.setTag(if (1 in streams) epoch else 0)
        val local = controls.copy(zoom = if (controls.zoomIndex in streams) controls.zoom else 1f,
            point = controls.point?.takeIf { it.index in streams }, exposure = if (controls.exposureIndex in streams) controls.exposure else 0,
            steady = lenses[streams.first()].steady(controls.steady))
        request.applyControls(camera, local, lenses[streams.first()], fps.takeIf { still == null })
        if (still != null) request.requestedFlash(camera, controls.flash)
        else if (controls.torch && camera.get(C.FLASH_INFO_AVAILABLE) == true) request.set(Q.FLASH_MODE, Q.FLASH_MODE_TORCH)
        if (slow != null) request.set(Q.CONTROL_AE_TARGET_FPS_RANGE, Range(fps, fps))
        if (0 in streams) request.applyManual(controls.manual, lenses[0], measured, if (still == null) 1_000_000_000L / fps else LIVE_TIME)
        if (controls.face && streams.any { lenses[it].front && lenses[it].faces }) request.set(Q.STATISTICS_FACE_DETECT_MODE, Q.STATISTICS_FACE_DETECT_MODE_SIMPLE)
        return request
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
        if (Build.VERSION.SDK_INT >= 31) (extended as? ExtendedCapture)?.let { return it.take(controls, rotation, file) }
        checkNotNull(still).take(sessions.getValue(lens.id), characteristics.getValue(lens.id), lens,
            targets.single().first(), controls, rotation, file, measured)
    }

    /** Tante foto di fila finché [stop] non lo dice; almeno una. */
    fun burst(controls: Controls, rotation: Int, room: Int, stop: () -> Boolean, file: (Int) -> File, taken: (File) -> Unit) {
        val lens = lenses.single()
        checkNotNull(still).burst(sessions.getValue(lens.id), characteristics.getValue(lens.id), lens, targets.single().first(), controls, rotation, measured,
            room, stop, file, taken)
    }

    /** Un fotogramma nel filmato accelerato. */
    fun frame(controls: Controls) {
        val id = lenses.first().id
        sessions.getValue(id).capture(request(id, streams(id), controls, CameraDevice.TEMPLATE_RECORD, movie = true).build(), timestamps, callbacks)
    }

    /** Una foto mentre si registra: nella stessa richiesta c'è anche il filmato, che non perde il fotogramma. */
    fun snap(controls: Controls, rotation: Int, file: File) {
        val lens = lenses.first()
        val reader = checkNotNull(snapper)
        reader.clear()
        val request = request(lens.id, streams(lens.id), controls, CameraDevice.TEMPLATE_VIDEO_SNAPSHOT).apply {
            addTarget(reader.surface)
            set(Q.JPEG_QUALITY, 95.toByte())
            set(Q.JPEG_ORIENTATION, recordingRotation(lens.orientation, rotation, lens.front))
        }
        sessions.getValue(lens.id).capture(request.build(), object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: Q, result: TotalCaptureResult) =
                timestamps.onCaptureCompleted(session, request, result)
            override fun onCaptureFailed(session: CameraCaptureSession, request: Q, failure: CaptureFailure) = reader.fail()
            override fun onCaptureBufferLost(session: CameraCaptureSession, request: Q, target: Surface, frameNumber: Long) {
                timestamps.onCaptureBufferLost(session, request, target, frameNumber)
                if (target == reader.surface) reader.fail()
            }
        }, callbacks)
        reader.save(file, 5_000)
    }

    override fun close() {
        closed = true
        runCatching { extended?.close() }
        for (session in sessions.values) {
            runCatching { session.stopRepeating() }
            runCatching { session.close() }
        }
        devices.values.forEach { runCatching { it.close() } }
        targets.forEach { it.first().release() }
        still?.close()
        snapper?.close()
    }

    private companion object {
        /** Con tempi più lunghi l'anteprima andrebbe a scatti; la foto usa quello scelto. */
        const val LIVE_TIME = 125_000_000L
    }
}

private val Lens.remosaic get() = atFull && fullSize?.remosaic == true

@RequiresApi(31)
private fun OutputConfiguration.full() = addSensorPixelModeUsed(CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)

/** Quello deciso a mano, dopo tutto il resto. [longest] è il tempo che si può usare senza rallentare i fotogrammi. */
internal fun Q.Builder.applyManual(manual: Manual, lens: Lens, measured: Exposure?, longest: Long) {
    val limits = lens.manual ?: return
    if (manual.white != White.AUTO) set(Q.CONTROL_AWB_MODE, manual.white.awb)
    if (manual.focus != null) {
        set(Q.CONTROL_AF_MODE, Q.CONTROL_AF_MODE_OFF)
        set(Q.LENS_FOCUS_DISTANCE, manual.focus)
    }
    val exposure = manual.exposure(measured ?: Exposure(100, 16_666_667), limits, longest) ?: return
    set(Q.CONTROL_AE_MODE, Q.CONTROL_AE_MODE_OFF)
    val (sensor, boost) = amplified(exposure.iso, limits.sensor ?: return)
    set(Q.SENSOR_SENSITIVITY, sensor)
    // senza dirlo resta spenta, e la foto viene più scura di quella automatica
    if (limits.sensor != limits.iso) set(Q.CONTROL_POST_RAW_SENSITIVITY_BOOST, boost)
    set(Q.SENSOR_EXPOSURE_TIME, exposure.time)
}

/** Le zone del fuoco hanno le misure del sensore letto come sempre: con tutti i punti cadrebbero altrove. */
@RequiresApi(31)
internal fun Q.Builder.fullPixels() {
    set(Q.SENSOR_PIXEL_MODE, CameraMetadata.SENSOR_PIXEL_MODE_MAXIMUM_RESOLUTION)
    set(Q.CONTROL_AF_REGIONS, null)
    set(Q.CONTROL_AE_REGIONS, null)
    set(Q.SCALER_CROP_REGION, null)
}

private fun CaptureResult.sharp() = get(CaptureResult.CONTROL_AF_MODE) == Q.CONTROL_AF_MODE_OFF || get(CaptureResult.CONTROL_AF_STATE) in
    listOf(null, CaptureResult.CONTROL_AF_STATE_PASSIVE_FOCUSED, CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED, CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED)

private fun CaptureResult.lit() = get(CaptureResult.CONTROL_AE_MODE) == Q.CONTROL_AE_MODE_OFF || get(CaptureResult.CONTROL_AE_STATE) in
    listOf(null, CaptureResult.CONTROL_AE_STATE_CONVERGED, CaptureResult.CONTROL_AE_STATE_FLASH_REQUIRED, CaptureResult.CONTROL_AE_STATE_LOCKED)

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
