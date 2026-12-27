package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.CamcorderProfile
import android.media.MediaRecorder
import android.os.Build
import android.util.Size

/** Le prove sull'emulatore la cambiano per mettere insieme due fotocamere che lui non dichiara compatibili. */
internal var catalogSource: (CameraManager, Boolean) -> CameraPlan = CameraManager::catalog

internal fun CameraManager.catalog(still: Boolean = false): CameraPlan {
    val singles = mutableListOf<Lens>()
    val physical = mutableListOf<Lens>()
    for (id in cameraIdList) {
        val camera = runCatching { getCameraCharacteristics(id) }.getOrNull() ?: continue
        val lens = runCatching { camera.lens(id, null, still) }.getOrNull()?.copy(magnifications = magnifications(camera),
            modes = if (still) photoModes(id) else emptyMap()) ?: continue
        singles.add(lens)
        if (!still && !lens.front) for (other in camera.physicalCameraIds.sorted()) {
            runCatching { getCameraCharacteristics(other).lens(id, other, false) }.getOrNull()?.let(physical::add)
        }
    }
    val concurrent = if (Build.VERSION.SDK_INT >= 30) runCatching { concurrentCameraIds }.getOrNull() else null
    return CameraPlan(singles.sortedBy { it.front }, physical, concurrent.orEmpty(), undeclared = !still)
}

/** Lo zoom 1× è l'obiettivo che la fotocamera dichiara come suo; gli altri si confrontano per quanto campo prendono. */
private fun CameraManager.magnifications(camera: C): List<Float> {
    fun C.reach() = runCatching { get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)!!.first() / get(C.SENSOR_INFO_PHYSICAL_SIZE)!!.width }.getOrNull()
    val main = camera.reach() ?: return emptyList()
    return camera.physicalCameraIds.mapNotNull { id -> runCatching { getCameraCharacteristics(id) }.getOrNull()?.reach()?.let { it / main } }
}

@Suppress("DEPRECATION")
private fun C.lens(id: String, physical: String?, still: Boolean): Lens? {
    val map = get(C.SCALER_STREAM_CONFIGURATION_MAP) ?: return null
    val previews = map.getOutputSizes(SurfaceTexture::class.java).orEmpty()
    val jpeg = if (still) jpegSize(map.getOutputSizes(ImageFormat.JPEG).orEmpty().map { FrameSize(it.width, it.height) })
        ?: return null else null
    if (still) {
        val sizes = previews.map { FrameSize(it.width, it.height) }
        val preview = photoPreview(sizes) ?: sizes.minByOrNull { kotlin.math.abs(1280 - it.width) } ?: return null
        return makeLens(id, physical, preview, emptyList(), jpeg).copy(fullSize = fullSize(jpeg))
    }
    val movie = MediaRecorder::class.java
    val sizes = map.getOutputSizes(movie).orEmpty().map { it.width to it.height }.toSet()
    val rates = get(C.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.upper }.toSet()
    val options = supportedQualities(sizes, rates, { height ->
        val profile = if (height == 2160) CamcorderProfile.QUALITY_2160P else CamcorderProfile.QUALITY_1080P
        // Alcuni dispositivi pubblicano solo i profili fino a 720p pur offrendo 1080p a MediaRecorder.
        id.toIntOrNull()?.let { CamcorderProfile.hasProfile(it, profile) || height == 1080 } ?: true
    }, { w, h -> map.getOutputMinFrameDuration(movie, Size(w, h)) }, ::canEncode)
    if (options.isEmpty()) return null
    val preview = previews.filter { it.width <= 1280 && it.width * 9 == it.height * 16 }
        .maxByOrNull { it.width } ?: previews.minByOrNull { kotlin.math.abs(1280 - it.width) } ?: return null
    return makeLens(id, physical, FrameSize(preview.width, preview.height), options).copy(
        slow = if (physical == null) slow(map) else emptyList(),
        snaps = map.getOutputSizes(ImageFormat.JPEG).orEmpty().map { FrameSize(it.width, it.height) }.filter { it.width * 9 == it.height * 16 })
}

private fun C.makeLens(id: String, physical: String?, preview: FrameSize, options: List<Quality>, jpeg: FrameSize? = null): Lens {
    val zoom = if (Build.VERSION.SDK_INT >= 30) get(C.CONTROL_ZOOM_RATIO_RANGE) else null
    val step = get(C.CONTROL_AE_COMPENSATION_STEP)?.toFloat() ?: 0f
    return Lens(id, physical, get(C.LENS_FACING) == C.LENS_FACING_FRONT, get(C.SENSOR_ORIENTATION) ?: 0,
        preview.width, preview.height, options,
        if (zoom != null) zoom.lower..zoom.upper else 1f..(get(C.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f),
        get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f, jpeg, get(C.FLASH_INFO_AVAILABLE) == true,
        get(C.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(C.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true,
        exposure = get(C.CONTROL_AE_COMPENSATION_RANGE)?.let { exposureRange(it.lower..it.upper, step) } ?: 0..0, exposureStep = step,
        steady = steadies(), lockable = get(C.CONTROL_AE_LOCK_AVAILABLE) == true || hasAf(), manual = manualLimits())
}

private fun C.has(capability: Int) = get(C.REQUEST_AVAILABLE_CAPABILITIES)?.contains(capability) == true

/** Le foto grandi stanno in un elenco a parte: quelle che la fotocamera fa più piano, o quelle del sensore letto punto per punto. */
private fun C.fullSize(normal: FrameSize?): FullSize? {
    fun sizes(map: StreamConfigurationMap?) = listOfNotNull(map?.getOutputSizes(ImageFormat.JPEG), map?.getHighResolutionOutputSizes(ImageFormat.JPEG))
        .flatMap { it.toList() }.map { FrameSize(it.width, it.height) }
    if (Build.VERSION.SDK_INT >= 31 && has(C.REQUEST_AVAILABLE_CAPABILITIES_ULTRA_HIGH_RESOLUTION_SENSOR)) {
        fullSize(sizes(get(C.SCALER_STREAM_CONFIGURATION_MAP_MAXIMUM_RESOLUTION)), normal)?.let { return FullSize(it, true) }
    }
    return fullSize(sizes(get(C.SCALER_STREAM_CONFIGURATION_MAP)), normal)?.let { FullSize(it, false) }
}

private fun C.slow(map: StreamConfigurationMap): List<Quality> {
    if (!has(C.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)) return emptyList()
    val offered = map.highSpeedVideoSizes.orEmpty().flatMap { size ->
        map.getHighSpeedVideoFpsRangesFor(size).filter { it.lower == it.upper }.map { Quality(size.width, size.height, it.upper) }
    }
    return slowQualities(offered) { canEncode(it.width, it.height, it.fps) }
}

private fun C.manualLimits(): ManualLimits? {
    val sensor = has(C.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
    val whites = get(C.CONTROL_AWB_AVAILABLE_MODES) ?: intArrayOf()
    val focus = sensor && get(C.CONTROL_AF_AVAILABLE_MODES)?.contains(C.CONTROL_AF_MODE_OFF) == true
    return ManualLimits(
        get(C.SENSOR_INFO_SENSITIVITY_RANGE)?.takeIf { sensor }?.let { it.lower..(it.upper.toLong() * (get(C.CONTROL_POST_RAW_SENSITIVITY_BOOST_RANGE)?.upper ?: 100) / 100).toInt() },
        get(C.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.takeIf { sensor }?.let { it.lower..it.upper },
        White.entries.filter { it.awb in whites }, if (focus) get(C.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f else 0f,
        get(C.SENSOR_INFO_SENSITIVITY_RANGE)?.let { it.lower..it.upper },
    ).takeIf { it.any }
}

internal val White.awb get() = when (this) {
    White.AUTO -> C.CONTROL_AWB_MODE_AUTO
    White.LAMP -> C.CONTROL_AWB_MODE_INCANDESCENT
    White.NEON -> C.CONTROL_AWB_MODE_FLUORESCENT
    White.SUN -> C.CONTROL_AWB_MODE_DAYLIGHT
    White.CLOUDS -> C.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT
    White.SHADE -> C.CONTROL_AWB_MODE_SHADE
}

private fun C.steadies(): List<Steady> {
    val modes = get(C.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES) ?: intArrayOf()
    val optical = get(C.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)?.contains(C.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
    return buildList {
        add(Steady.OFF)
        if (optical || C.CONTROL_VIDEO_STABILIZATION_MODE_ON in modes) add(Steady.ON)
        if (Build.VERSION.SDK_INT >= 33 && C.CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION in modes) add(Steady.STRONG)
    }
}
