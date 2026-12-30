package net.maxeo.casadoc.video

import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.ColorSteps
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Mixer
import java.util.stream.IntStream
import kotlin.math.roundToInt

/**
 * Le regolazioni di [EffectKind.GRADE] unite in un cubo di colori solo, che lo shader legge una volta per punto. I conti sono quelli delle foto
 * ([ColorSteps]): qui si fanno soltanto uno dopo l'altro, su ogni punto del cubo.
 */
object Grade {
    /** Lo stesso lato del cubo delle foto: con un filtro, una tinta o un bianco e nero da solo i punti sono proprio i suoi. */
    private const val PLAIN = ColorSteps.CUBE

    /** Il doppio più fitto, coi punti di [PLAIN] dentro: dove le curve partono ripide o si piegano di colpo, con 52 lo scarto passa i 2 livelli. */
    private const val FINE = 2 * PLAIN - 1

    /** Il lato del cubo di [all]: fitto solo dove serve, perché costa otto volte tanto. */
    fun side(all: List<Graded>): Int {
        val on = all.filter { it.strength > 0 && !it.adjustment.neutral }
        return if (on.size > 1 || on.any { it.adjustment is Light || it.adjustment is Levels }) FINE else PLAIN
    }

    /** Le regolazioni che possono starci: quelle che cambiano un punto per volta. */
    fun takes(a: Adjustment) = a is Light || a is Levels || a is Curves || a is HueSaturation || a is Balance || a is BlackWhite || a is Exposure || a is Mixer || a is Filter

    /** I conti di ogni regolazione, da fare una dopo l'altra con la sua intensità. */
    fun chain(all: List<Graded>): (FloatArray) -> Unit = run(prepared(all))

    private fun prepared(all: List<Graded>) = all.filter { it.strength > 0 && !it.adjustment.neutral && takes(it.adjustment) }.map { steps(it.adjustment) to it.strength }

    /** Una catena per thread: [room] e [before] sono i suoi appoggi. */
    private fun run(steps: List<Pair<ColorSteps, Float>>): (FloatArray) -> Unit {
        val room = FloatArray(3)
        val before = FloatArray(3)
        return { v ->
            for ((step, strength) in steps) {
                v.copyInto(before, 0, 0, 3)
                step.applyTo(v, room)
                if (strength < 1) for (i in 0..2) v[i] = before[i] + (v[i] - before[i]) * strength
            }
        }
    }

    /**
     * Il cubo di [all]: [side] punti per lato, col rosso che cambia più in fretta, un intero per punto come nei pixel di una bitmap Android
     * (0xAARRGGBB). Si tiene l'ultimo che si è fatto: trascinando un cursore e guardando lo stesso fotogramma si chiede di continuo.
     */
    fun cube(all: List<Graded>): IntArray {
        synchronized(cubes) { cubes[all] }?.let { return it }
        val n = side(all)
        val out = IntArray(n * n * n)
        val top = n - 1f
        // i conti di ogni regolazione si fanno prima, una volta sola: non in ogni thread
        val steps = prepared(all)
        IntStream.range(0, n).parallel().forEach { b ->
            val apply = run(steps)
            val v = FloatArray(3)
            for (g in 0 until n) for (r in 0 until n) {
                v[0] = r / top
                v[1] = g / top
                v[2] = b / top
                apply(v)
                out[(b * n + g) * n + r] = (0xFF shl 24) or (byte(v[0]) shl 16) or (byte(v[1]) shl 8) or byte(v[2])
            }
        }
        synchronized(cubes) { cubes[all] = out }
        return out
    }

    private fun byte(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)

    private val cubes = object : LinkedHashMap<List<Graded>, IntArray>(8, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<List<Graded>, IntArray>) = size > 4
    }

    // tinta e filtri hanno un cubo loro, che costa: trascinando un cursore si rifà solo quello toccato
    private val made = object : LinkedHashMap<Adjustment, ColorSteps>(16, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Adjustment, ColorSteps>) = size > 8
    }

    private fun steps(a: Adjustment): ColorSteps = synchronized(made) { made[a] } ?: ColorSteps.of(a)!!.also { synchronized(made) { made[a] = it } }
}
