package net.maxeo.casadoc.camera

import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Le elaborazioni che il telefono fa da sé su una foto (le estensioni di Camera2, da Android 12). */
internal enum class PhotoMode { NORMAL, NIGHT, HDR, PORTRAIT }

/** Come il telefono offre un'elaborazione: le misure, e se intanto si può ingrandire. */
internal data class ModeSizes(val preview: FrameSize, val jpeg: FrameSize, val zoom: Boolean)

/**
 * La fotocamera come serve per una scelta: con un'elaborazione, la risoluzione piena o il rallentatore il telefono non sa più fare tutto, e
 * quello che manca non si mostra.
 */
internal fun Lens.shaped(mode: PhotoMode = PhotoMode.NORMAL, full: Boolean = false, speed: Speed = Speed.Normal): Lens {
    val sizes = modes[mode]
    return when {
        sizes != null -> copy(mode = mode, previewWidth = sizes.preview.width, previewHeight = sizes.preview.height, jpeg = sizes.jpeg,
            zoomRange = if (sizes.zoom) zoomRange else 1f..1f, flash = false, lockable = false, exposure = 0..0, manual = null)
        full && fullSize != null -> copy(jpeg = fullSize.size, atFull = true)
        speed is Speed.Slow -> copy(steady = emptyList(), manual = null)
        else -> this
    }
}

/** La foto più grande del sensore; [remosaic] se va chiesta a parte, cambiando il modo in cui legge i punti. */
internal data class FullSize(val size: FrameSize, val remosaic: Boolean)

/** Come scorre il tempo nel video: di suo normale, rallentato (con [fps] fotogrammi al secondo veri) o accelerato (uno ogni [everyMs]). */
internal sealed interface Speed {
    data object Normal : Speed
    data class Slow(val fps: Int) : Speed
    data class Fast(val everyMs: Int) : Speed

    /** Quanti fotogrammi si prendono in un secondo vero; null se è il tempo normale. */
    val rate: Double? get() = when (this) {
        Normal -> null
        is Slow -> fps.toDouble()
        is Fast -> 1000.0 / everyMs
    }
}

/** I fotogrammi al secondo dei video rallentati e accelerati: quelli di un video qualunque. */
internal const val PLAYED_FPS = 30

internal val FAST_STEPS = listOf(500, 1000, 2000, 5000)

/** [slow] sono le misure ad alta velocità della fotocamera, ognuna coi suoi fotogrammi. */
internal fun speeds(slow: List<Quality>): List<Speed> =
    listOf(Speed.Normal) + slow.map { it.fps }.distinct().sorted().map { Speed.Slow(it) } + FAST_STEPS.map { Speed.Fast(it) }

/** La misura più grande fino al Full HD per ogni velocità che si sa anche registrare. */
internal fun slowQualities(offered: List<Quality>, encoder: (Quality) -> Boolean): List<Quality> = listOf(120, 240).mapNotNull { fps ->
    offered.filter { it.fps == fps && it.width * 9 == it.height * 16 && it.height in 720..1080 && encoder(it) }.maxByOrNull { it.height }
}

/** Quanto durerà il video, dopo [seconds] secondi di ripresa. */
internal fun Speed.played(seconds: Int): Double = rate?.let { seconds * it / PLAYED_FPS } ?: seconds.toDouble()

/** Di quante volte rallenta o accelera. */
internal val Speed.times: Int get() = when (this) {
    Speed.Normal -> 1
    is Speed.Slow -> fps / PLAYED_FPS
    is Speed.Fast -> PLAYED_FPS * everyMs / 1000
}

internal enum class White { AUTO, LAMP, NEON, SUN, CLOUDS, SHADE }

/** Quello che si decide a mano; null e [White.AUTO] lasciano fare al telefono. [time] è in nanosecondi, [focus] in diottrie (0 è lontano). */
internal data class Manual(val iso: Int? = null, val time: Long? = null, val white: White = White.AUTO, val focus: Float? = null) {
    val any get() = this != Manual()
    val exposed get() = iso != null || time != null
}

/** [iso] arriva fin dove si amplifica, [sensor] fin dove fa il sensore da solo. */
internal data class ManualLimits(val iso: IntRange?, val time: LongRange?, val whites: List<White>, val nearest: Float, val sensor: IntRange? = iso) {
    val any get() = iso != null || whites.size > 1 || nearest > 0
}

/** Sensibilità e tempo come sono in un fotogramma. [iso] conta anche l'amplificazione che il telefono aggiunge dopo il sensore. */
internal data class Exposure(val iso: Int, val time: Long)

/** Quanto di [iso] fa il sensore, che arriva a [sensor], e di quanto si amplifica dopo, in centesimi (100 è niente). */
internal fun amplified(iso: Int, sensor: IntRange): Pair<Int, Int> = iso.coerceIn(sensor).let { it to (iso.toLong() * 100 / it).toInt().coerceAtLeast(100) }

/**
 * La fotocamera vuole sensibilità e tempo insieme, o nessuno dei due: quello lasciato ad «Auto» compensa l'altro, così la foto resta chiara
 * come nell'ultima misura automatica [last].
 */
internal fun Manual.exposure(last: Exposure, limits: ManualLimits, longest: Long = Long.MAX_VALUE): Exposure? {
    val isos = limits.iso ?: return null
    val times = limits.time ?: return null
    val until = minOf(times.last, longest).coerceAtLeast(times.first)
    val light = last.iso.toDouble() * last.time
    return when {
        iso != null && time != null -> Exposure(iso.coerceIn(isos), time.coerceIn(times.first, until))
        iso != null -> iso.coerceIn(isos).let { Exposure(it, (light / it).roundToLong().coerceIn(times.first, until)) }
        time != null -> time.coerceIn(times.first, until).let { Exposure((light / it).roundToInt().coerceIn(isos), it) }
        else -> null
    }
}

private val ISOS = listOf(50, 100, 200, 400, 800, 1600, 3200, 6400, 12800)
private val PARTS = listOf(8000, 4000, 2000, 1000, 500, 250, 125, 60, 30, 15, 8, 4, 2)

internal fun isoSteps(range: IntRange) = ISOS.filter { it in range }.ifEmpty { listOf(range.first) }

/** I tempi delle macchine fotografiche, dal più breve; [longest] è quello che un video può permettersi. */
internal fun timeSteps(range: LongRange, longest: Long = Long.MAX_VALUE): List<Long> =
    (PARTS.map { 1_000_000_000L / it } + listOf(1L, 2L, 4L).map { it * 1_000_000_000L }).filter { it in range && it <= longest }

/** Le parti di secondo di un tempo («1/125»), o null da un secondo in su. */
internal fun fraction(time: Long): Int? = if (time >= 1_000_000_000L) null else (1_000_000_000.0 / time).roundToInt()

/** Quante foto si possono tenere aperte in una raffica: tante quante ce ne stanno nello spazio libero, mai più di [MOST]. */
internal fun burstRoom(freeBytes: Long, each: Long = 8L shl 20): Int = ((freeBytes - (256L shl 20)) / each).coerceIn(0, MOST.toLong()).toInt()

internal const val MOST = 60

/** La foto a risoluzione piena, se è davvero più grande di quella di sempre. */
internal fun fullSize(sizes: List<FrameSize>, normal: FrameSize?): FrameSize? =
    sizes.filter { normal == null || it.pixels > normal.pixels * 3 / 2 }.maxWithOrNull(compareBy(FrameSize::pixels, FrameSize::isFourThree))

/** Le foto da scattare mentre si registra, dalla più grande: larghe come il video e non di più, che è quello che le fotocamere garantiscono. */
internal fun snapSizes(sizes: List<FrameSize>, quality: Quality): List<FrameSize> =
    sizes.filter { it.width * 9 == it.height * 16 && it.height <= quality.height }.sortedByDescending { it.pixels }.take(3)

/** Di quanto rimpicciolire una foto da ritoccare perché entri nella memoria [free]: 1 è intera. */
internal fun decodeStep(pixels: Long, free: Long): Int {
    var step = 1
    while (step < 8 && pixels / (step * step) * 4 * 2 > free) step++
    return step
}
