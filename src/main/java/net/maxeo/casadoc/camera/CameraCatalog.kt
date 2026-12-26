package net.maxeo.casadoc.camera

import android.graphics.ImageFormat
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCharacteristics as C
import android.hardware.camera2.CameraManager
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
        val lens = runCatching { camera.lens(id, null, still) }.getOrNull() ?: continue
        singles.add(lens)
        if (!still && !lens.front) for (other in camera.physicalCameraIds.sorted()) {
            runCatching { getCameraCharacteristics(other).lens(id, other, false) }.getOrNull()?.let(physical::add)
        }
    }
    val concurrent = if (Build.VERSION.SDK_INT >= 30) runCatching { concurrentCameraIds }.getOrNull() else null
    return CameraPlan(singles.sortedBy { it.front }, physical, concurrent.orEmpty())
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
        return makeLens(id, physical, preview, emptyList(), jpeg)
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
    return makeLens(id, physical, FrameSize(preview.width, preview.height), options)
}

private fun C.makeLens(id: String, physical: String?, preview: FrameSize, options: List<Quality>, jpeg: FrameSize? = null): Lens {
    val zoom = if (Build.VERSION.SDK_INT >= 30) get(C.CONTROL_ZOOM_RATIO_RANGE) else null
    return Lens(id, physical, get(C.LENS_FACING) == C.LENS_FACING_FRONT, get(C.SENSOR_ORIENTATION) ?: 0,
        preview.width, preview.height, options,
        if (zoom != null) zoom.lower..zoom.upper else 1f..(get(C.SCALER_AVAILABLE_MAX_DIGITAL_ZOOM) ?: 1f),
        get(C.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f, jpeg, get(C.FLASH_INFO_AVAILABLE) == true,
        get(C.STATISTICS_INFO_AVAILABLE_FACE_DETECT_MODES)?.contains(C.STATISTICS_FACE_DETECT_MODE_SIMPLE) == true)
}
