package net.maxeo.casadoc.camera

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt

/** I comandi del pannello «Altro», nell'ordine in cui si vedono. */
internal enum class CameraTool { MODE, SPEED, MANUAL, FULL, LOCK, TIMER, GRID, LEVEL, SLOW_ZOOM, MIRROR, STEADY }

/** Di suo la stabilizzazione è accesa; [STRONG] stringe l'inquadratura e la mostra già ferma nell'anteprima. */
internal enum class Steady { OFF, ON, STRONG }

internal class ToolScene(val photo: Boolean, val burst: Boolean, val lens: Lens?, val hasFront: Boolean, val hasLevel: Boolean)

/** Quello che questo telefono sa fare con questa fotocamera: il resto non si mostra. */
internal fun cameraTools(scene: ToolScene): List<CameraTool> {
    val lens = scene.lens ?: return emptyList()
    return CameraTool.entries.filter {
        when (it) {
            CameraTool.MODE -> scene.photo && !scene.burst && lens.modes.isNotEmpty()
            CameraTool.SPEED -> !scene.photo
            CameraTool.MANUAL -> !scene.burst && lens.manual != null
            CameraTool.FULL -> scene.photo && !scene.burst && lens.fullSize != null
            CameraTool.LOCK -> lens.lockable
            CameraTool.TIMER -> !scene.photo
            CameraTool.GRID -> true
            CameraTool.LEVEL -> scene.hasLevel
            CameraTool.SLOW_ZOOM -> !scene.photo && lens.zoomRange.endInclusive > lens.zoomRange.start
            CameraTool.MIRROR -> scene.photo && !scene.burst && scene.hasFront
            CameraTool.STEADY -> !scene.photo && lens.steady.size > 1
        }
    }
}

internal data class ToolValues(
    val locked: Boolean = false, val timer: Int = 0, val slowZoom: Int = 0, val mirror: Boolean = false, val steady: Steady = Steady.ON,
    val mode: PhotoMode = PhotoMode.NORMAL, val full: Boolean = false, val speed: Speed = Speed.Normal, val manual: Boolean = false,
)

/** Le scelte del pannello che cambiano il risultato: restano scritte sull'immagine. Griglia e livella si vedono da sé e non lo cambiano. */
internal fun markedTools(scene: ToolScene, values: ToolValues): List<CameraTool> = cameraTools(scene).filter {
    when (it) {
        CameraTool.MODE -> values.mode != PhotoMode.NORMAL
        CameraTool.SPEED -> values.speed != Speed.Normal
        CameraTool.MANUAL -> values.manual
        CameraTool.FULL -> values.full
        CameraTool.LOCK -> values.locked
        CameraTool.TIMER -> values.timer > 0
        CameraTool.SLOW_ZOOM -> values.slowZoom > 0
        CameraTool.MIRROR -> values.mirror && scene.lens?.front == true
        CameraTool.STEADY -> scene.lens!!.steady(values.steady) != Steady.ON
        CameraTool.GRID, CameraTool.LEVEL -> false
    }
}

/** La scelta dopo [now], tornando alla prima. */
internal fun <T> List<T>.after(now: T): T = this[(indexOf(now) + 1) % size]

internal val TIMERS = listOf(0, 3, 10)
internal val SLOW_ZOOMS = listOf(0, 1, 3, 5)

/** Quella voluta, o quella di sempre se questa fotocamera non la offre. */
internal fun Lens.steady(wanted: Steady) = if (wanted in steady) wanted else Steady.ON

/**
 * I valori di zoom da toccare: gli obiettivi veri, coi loro ingrandimenti rispetto al principale in [lenses]. Fra il principale e un tele
 * lontano, o senza tele, c'è anche 2×.
 */
internal fun zoomSteps(lenses: List<Float>, range: ClosedFloatingPointRange<Float>): List<Float> {
    val wide = lenses.filter { it < .9f }.map { it.coerceAtLeast(range.start) }.ifEmpty { listOf(range.start).filter { it < .9f } }
    // poco sotto il suo ingrandimento il telefono userebbe ancora l'obiettivo principale: si arrotonda in su
    val tele = lenses.filter { it > 1.5f }.map { ceil(it - .15f) }.filter { it in range }
    val between = listOf(2f).filter { it in range && tele.none { t -> t <= 3f } }
    return (wide + listOf(1f).filter { it in range } + between + tele).distinctBy { (it * 10).roundToInt() }.sorted()
}

/** Il valore acceso fra quelli di [steps]: l'ultimo raggiunto. */
internal fun zoomStep(steps: List<Float>, zoom: Float): Float? = steps.lastOrNull { it <= zoom + .01f } ?: steps.firstOrNull()

/** Di quanto si può schiarire e scurire, in passi della fotocamera: oltre due diaframmi non serve. */
internal fun exposureRange(steps: IntRange, step: Float): IntRange {
    if (step <= 0) return 0..0
    val most = (2 / step).roundToInt()
    return maxOf(steps.first, -most)..minOf(steps.last, most)
}

/** Quanto è storto il telefono rispetto all'angolo retto più vicino, in gradi; positivo se gira in senso antiorario. */
internal data class Tilt(val degrees: Float, val straight: Boolean)

/** La livella, dalla gravità misurata sui lati del telefono. Col telefono in piano non c'è un orizzonte da mostrare. */
internal class LevelReader {
    private var x = 0f
    private var y = 0f
    private var started = false
    private var straight = false

    fun read(newX: Float, newY: Float): Tilt? {
        x = if (started) x + (newX - x) * SMOOTH else newX
        y = if (started) y + (newY - y) * SMOOTH else newY
        started = true
        if (hypot(x, y) < FLAT) {
            straight = false
            return null
        }
        val roll = Math.toDegrees(atan2(x, y).toDouble()).toFloat()
        val tilt = roll - (roll / 90).roundToInt() * 90
        // sul bordo il segno non deve lampeggiare
        straight = abs(tilt) <= if (straight) 1.5f else 1f
        return Tilt(tilt, straight)
    }

    private companion object {
        const val SMOOTH = .25f
        const val FLAT = 3f
    }
}
