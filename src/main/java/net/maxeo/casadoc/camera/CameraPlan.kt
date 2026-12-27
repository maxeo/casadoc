package net.maxeo.casadoc.camera

internal data class Quality(val width: Int, val height: Int, val fps: Int)

internal val hd = Quality(1280, 720, 30)
internal val fullHd = Quality(1920, 1080, 30)
internal enum class Duo { BACK_FRONT, WIDE_TELE }

internal data class Lens(
    val id: String,
    val physical: String?,
    val front: Boolean,
    val orientation: Int,
    val previewWidth: Int,
    val previewHeight: Int,
    val qualities: List<Quality>,
    val zoomRange: ClosedFloatingPointRange<Float>,
    val focal: Float,
    val jpeg: FrameSize? = null,
    val flash: Boolean = false,
    val faces: Boolean = false,
    /** Gli ingrandimenti dei suoi obiettivi rispetto al principale. */
    val magnifications: List<Float> = emptyList(),
    /** Di quanto si può schiarire e scurire, in passi di [exposureStep] diaframmi. */
    val exposure: IntRange = 0..0,
    val exposureStep: Float = 0f,
    val steady: List<Steady> = emptyList(),
    val lockable: Boolean = false,
    /** Le elaborazioni che offre e quella in uso: vedi [shaped]. */
    val modes: Map<PhotoMode, ModeSizes> = emptyMap(),
    val mode: PhotoMode = PhotoMode.NORMAL,
    val fullSize: FullSize? = null,
    val atFull: Boolean = false,
    /** Le qualità del rallentatore. */
    val slow: List<Quality> = emptyList(),
    /** Le misure delle foto in 16:9, per scattarle mentre si registra. */
    val snaps: List<FrameSize> = emptyList(),
    val manual: ManualLimits? = null,
) {
    val zoomButtons get() = zoomSteps(magnifications, zoomRange)
}

/** Con [undeclared] le fotocamere davanti e dietro si offrono anche se il telefono non le dichiara compatibili: molti ci riescono lo stesso. */
internal class CameraPlan(val singles: List<Lens>, physical: List<Lens>, concurrent: Set<Set<String>>, undeclared: Boolean = false) {
    /** Le coppie su cui il telefono non si è espresso: lo dice solo una ripresa riuscita. */
    var guessed = emptySet<Duo>()
        private set
    val pairs = buildMap {
        val backs = singles.filter { !it.front && fullHd in it.qualities }
        val fronts = singles.filter { it.front && fullHd in it.qualities }
        for (back in backs) {
            val front = fronts.firstOrNull { f -> concurrent.any { back.id in it && f.id in it } }
            if (front != null) {
                put(Duo.BACK_FRONT, listOf(back, front))
                break
            }
        }
        if (undeclared && isEmpty() && backs.isNotEmpty() && fronts.isNotEmpty()) {
            put(Duo.BACK_FRONT, listOf(backs.first(), fronts.first()))
            guessed = setOf(Duo.BACK_FRONT)
        }
        for (back in backs) {
            val lenses = physical.filter { it.id == back.id && fullHd in it.qualities }.distinctBy { it.focal }.sortedBy { it.focal }
            if (lenses.size >= 2 && lenses.first().focal < lenses.last().focal) {
                put(Duo.WIDE_TELE, listOf(lenses.first(), lenses.last()))
                break
            }
        }
    }
}

// Il secondo flusso può essere Full HD anche se il primo è 4K.
internal fun qualitiesFor(lenses: List<Lens>) = lenses.first().qualities.filter { quality ->
    lenses.drop(1).all { quality in it.qualities || fullHd.copy(fps = quality.fps) in it.qualities }
}

internal fun tracksFor(lenses: List<Lens>, quality: Quality) = lenses.map {
    if (quality in it.qualities) quality else fullHd.copy(fps = quality.fps)
}

internal fun supportedQualities(
    sizes: Set<Pair<Int, Int>>,
    rates: Set<Int>,
    profile: (Int) -> Boolean,
    minDuration: (Int, Int) -> Long,
    encoder: (Int, Int, Int) -> Boolean,
) = buildList {
    for ((w, h) in listOf(1920 to 1080, 3840 to 2160)) {
        if ((w to h) !in sizes || !profile(h)) continue
        val nanos = minDuration(w, h)
        for (fps in listOf(30, 60)) {
            if (fps !in rates || (fps == 60 && nanos == 0L) || nanos * fps > 1_010_000_000L) continue
            if (encoder(w, h, fps)) add(Quality(w, h, fps))
        }
    }
    // Una camera che offre solo HD può comunque registrare una ripresa.
    if (isEmpty() && (hd.width to hd.height) in sizes && hd.fps in rates &&
        minDuration(hd.width, hd.height) * hd.fps <= 1_010_000_000L && encoder(hd.width, hd.height, hd.fps)) add(hd)
}

internal fun frameStalled(start: Long, last: Long, now: Long): Boolean =
    if (last == 0L) now - start >= 5000 else now - last >= 2500

internal enum class Interruption { HEAT, CALL, SPACE }

// Margine per svuotare gli encoder e chiudere entrambi i contenitori MP4.
internal fun interruption(hot: Boolean, call: Boolean, freeBytes: Long): Interruption? = when {
    hot -> Interruption.HEAT
    call -> Interruption.CALL
    freeBytes < 128L * 1024 * 1024 -> Interruption.SPACE
    else -> null
}

internal enum class Phase { CLOSED, OPENING, PREVIEW, STARTING, RECORDING, SAVING, SHOOTING }

internal class CaptureState {
    var phase = Phase.CLOSED
        private set

    fun move(next: Phase): Boolean {
        val allowed = when (next) {
            Phase.CLOSED -> phase != Phase.RECORDING
            Phase.OPENING -> phase == Phase.CLOSED || phase == Phase.PREVIEW
            Phase.PREVIEW -> phase == Phase.OPENING || phase == Phase.SHOOTING
            Phase.STARTING -> phase == Phase.PREVIEW
            Phase.RECORDING -> phase == Phase.STARTING
            Phase.SAVING -> phase == Phase.RECORDING
            Phase.SHOOTING -> phase == Phase.PREVIEW
        }
        if (allowed) phase = next
        return allowed
    }
}
