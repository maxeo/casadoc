package net.maxeo.casadoc.camera

import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.VideoProject

internal data class FrameSize(val width: Int, val height: Int) {
    val pixels get() = width.toLong() * height
    val isFourThree get() = width.toLong() * 3 == height.toLong() * 4
}

internal fun jpegSize(sizes: List<FrameSize>): FrameSize? =
    sizes.filter { it.pixels <= 16_000_000L }.maxWithOrNull(compareBy(FrameSize::isFourThree, FrameSize::pixels))

internal fun photoPreview(sizes: List<FrameSize>): FrameSize? =
    sizes.filter { it.isFourThree }.let { matching ->
        matching.filter { it.width <= 1280 }.maxByOrNull { it.width } ?: matching.minByOrNull { it.width }
    }

internal enum class Flash { AUTO, ON, OFF }

internal enum class PhotoFormat(val width: Int, val height: Int) {
    CLASSIC(4, 3), WIDE(16, 9), SQUARE(1, 1);

    fun ratio(landscape: Boolean) = if (landscape) width.toFloat() / height else height.toFloat() / width
}

/** Lo schermo e la fotocamera frontale girano in versi opposti. */
internal fun recordingRotation(sensorDegrees: Int, displayDegrees: Int, front: Boolean): Int =
    (sensorDegrees + (if (front) displayDegrees else -displayDegrees) + 360) % 360

internal data class SavedTake(val project: VideoProject, val clips: List<Clip>, val reason: Int?) {
    val file get() = clips.first().file
    val videos get() = 1 + clips.mapNotNull { it.second?.file }.distinct().size
}

internal class ProjectExit(private val initial: String?) {
    private var recorded: String? = null
    var leaving: Boolean = false
        private set

    fun saved(id: String) { recorded = id }
    fun leave() { leaving = true }
    val project get() = recorded ?: initial
    val newest get() = recorded
}
