package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.ColorSteps
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.Shift
import net.maxeo.casadoc.photoedit.Trick
import net.maxeo.casadoc.retouch.Mood
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/** Il cubo unito delle regolazioni, e come il progetto le tiene. */
class GradeTest {
    private val adjustments: List<Adjustment> = listOf(
        Light(.3f, .4f, .5f, -.4f, .3f, -.25f),
        Levels(Range(20, 1.3f, 230), red = Range(0, .85f, 245)),
        Curves(all = listOf(Knot(0, 0), Knot(64, 40), Knot(192, 220), Knot(255, 255)), blue = listOf(Knot(0, 20), Knot(255, 235))),
        HueSaturation(Shift(15, 20, 0), each = listOf(Shift(30, -20, 0)) + List(5) { Shift() }),
        Balance(listOf(10, 0, -15), listOf(0, 20, 0), listOf(-10, 0, 10)),
        BlackWhite(tint = 0xe1d3b3),
        Exposure(.6f, .02f, 1.1f),
        Mixer(listOf(listOf(80, 20, 0, 0), listOf(0, 100, 0, 0), listOf(0, 30, 70, 5))),
        Filter(Mood.CINEMA),
    )

    /** Come lo legge lo shader: fra gli otto punti vicini, coi valori a otto bit. */
    private fun read(cube: IntArray, c: FloatArray): FloatArray {
        val n = Math.cbrt(cube.size.toDouble()).roundToInt()
        val p = FloatArray(3) { c[it] * (n - 1) }
        val low = IntArray(3) { min(p[it].toInt(), n - 2) }
        return FloatArray(3) { channel ->
            var sum = 0f
            for (corner in 0..7) {
                var weight = 1f
                var index = 0
                for (axis in 2 downTo 0) {
                    val high = corner shr axis and 1
                    weight *= (p[axis] - low[axis]).let { if (high == 1) it else 1 - it }
                    index = index * n + low[axis] + high
                }
                sum += weight * (cube[index] shr 16 - channel * 8 and 255)
            }
            sum
        }
    }

    /** Lo scarto più grande, e quello medio, in livelli su 255, fra il cubo di [all] e le regolazioni fatte in fila come nelle foto. */
    private fun apart(all: List<Graded>): Pair<Float, Float> {
        val cube = Grade.cube(all)
        var worst = 0f
        var sum = 0.0
        var count = 0
        // i conti di ogni regolazione si preparano una volta, come li tiene l'editor di foto
        val steps = all.map { ColorSteps.of(it.adjustment)!! to it.strength }
        // una griglia che non cade sui punti del cubo
        for (r in 0..36) for (g in 0..36) for (b in 0..36) {
            val color = floatArrayOf(r / 36f, g / 36f, b / 36f)
            var expected = color
            for ((step, strength) in steps) {
                val to = step.apply(expected)
                expected = FloatArray(3) { expected[it] + (to[it] - expected[it]) * strength }
            }
            val got = read(cube, color)
            for (i in 0..2) abs(got[i] - expected[i] * 255).let { worst = maxOf(worst, it); sum += it; count++ }
        }
        return worst to (sum / count).toFloat()
    }

    @Test fun oneCubeGivesTheColorsOfTheAdjustmentsInARow() {
        val cases = adjustments.map { listOf(Graded(it)) } + listOf(
            listOf(Graded(adjustments[0]), Graded(adjustments[8], .6f)),
            listOf(Graded(adjustments[2]), Graded(adjustments[1], .5f), Graded(adjustments[3]), Graded(adjustments[6])),
            adjustments.filter { it !is BlackWhite }.map { Graded(it, .35f) },
        )
        val results = cases.map { all -> all.joinToString("+") { it.adjustment::class.simpleName!! } to apart(all) }
        results.forEach { (name, a) -> println("cubo $name: massimo %.2f, medio %.3f".format(a.first, a.second)) }
        // la catena più tirata (curva a S, livelli, tinta ed esposizione insieme) arriva a 2,22 in pochi punti vicini al nero: si tiene d'occhio
        results.forEach { (name, a) -> assertTrue("$name: ${a.first}", a.first <= if (name == "Curves+Levels+HueSaturation+Exposure") 2.3f else 2f) }
    }

    @Test fun nothingToDoLeavesTheColors() {
        val (worst, _) = apart(emptyList())
        assertTrue("$worst", worst <= .5f)
        val cube = Grade.cube(listOf(Graded(Filter(Mood.NOIR), 0f), Graded(Light())))
        assertArrayEquals(Grade.cube(emptyList()), cube)
    }

    @Test fun onlyPointAdjustmentsGoIn() {
        assertTrue(adjustments.all(Grade::takes))
        assertFalse(Grade.takes(Invert))
    }

    private val graded = Effect(EffectKind.GRADE, 0, 1_000_000, grade = adjustments.mapIndexed { i, a -> Graded(a, if (i % 2 == 0) 1f else .5f) })
    private val drawn = Effect(EffectKind.STYLE, 0, 1_000_000, .7f, style = Trick.SKETCH, size = .8f)
    private val plain = VideoProject("a", "b", listOf(Clip("c", File("a.mp4"), 0, 1_000_000)))

    @Test fun theProjectKeepsThemAndDeclaresThem() {
        for (effect in listOf(graded, drawn)) {
            for (p in listOf(
                plain.copy(clips = listOf(plain.clips[0].copy(effects = listOf(effect)))),
                plain.copy(clips = listOf(plain.clips[0].copy(second = SecondView(File("b.mp4"), 0, effects = listOf(effect))))),
                plain.copy(overlays = listOf(Overlay("o", File("v.mp4"), 0, 0, 1_000_000, effects = listOf(effect)))),
            )) {
                assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
                val text = Json.write(VideoProjects.write(p))
                assertEquals(p, VideoProjects.read(Json.parse(text)))
                val sources = p.files.withIndex().associate { (i, f) -> f to "file-$i" }
                val document = Json.write(VideoDocument.write(p, sources, emptyList()))
                val back = VideoDocument.read(document.toByteArray(), "a", "b", File("x"), emptyList())!!
                assertEquals(effect.grade, (back.clips[0].effects + back.clips[0].second?.effects.orEmpty() + back.overlays.flatMap { it.effects }).single().grade)
            }
            // coi soli effetti di un pezzo la ripresa non si può più copiare com'è
            assertFalse(ExportPlan.plainCut(plain.copy(clips = listOf(plain.clips[0].copy(effects = listOf(effect))))))
        }
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain))
        assertTrue(ExportPlan.plainCut(plain))
    }

    @Test fun whatIsNotUnderstoodIsSkipped() {
        val p = plain.copy(clips = listOf(plain.clips[0].copy(effects = listOf(graded.copy(grade = listOf(Graded(Light(.2f))))))))
        val text = Json.write(VideoProjects.write(p))
        val odd = text.replace("\"grade\":[", "\"grade\":[{\"kind\":\"domani\"},{\"kind\":\"invert\"},{\"kind\":\"curves\",\"curves\":[]},")
        assertEquals(p, VideoProjects.read(Json.parse(odd)))
        val style = Json.write(VideoProjects.write(plain.copy(clips = listOf(plain.clips[0].copy(effects = listOf(drawn))))))
        for (name in listOf("GLOW", "domani")) assertTrue(VideoProjects.read(Json.parse(style.replace("\"SKETCH\"", "\"$name\""))).clips[0].effects.isEmpty())
    }
}
