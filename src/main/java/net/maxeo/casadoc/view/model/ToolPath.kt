package net.maxeo.casadoc.view.model

import androidx.annotation.StringRes
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** Che cosa sta stampando l'ugello in un tratto. L'ordine è quello scritto nei punti di [ToolPath]. */
enum class Feature(@StringRes private val title: Int, val color: Int) {
    TRAVEL(R.string.model_path_travel, 0x7d8590),
    OUTER(R.string.model_path_outer, 0xf6ae5f),
    INNER(R.string.model_path_inner, 0xfdd663),
    OVERHANG(R.string.model_path_overhang, 0x6f8df7),
    INFILL(R.string.model_path_infill, 0xd9695f),
    SOLID(R.string.model_path_solid, 0xb07cf0),
    TOP(R.string.model_path_top, 0xff8bcb),
    BOTTOM(R.string.model_path_bottom, 0x78d9ec),
    BRIDGE(R.string.model_path_bridge, 0x4f9fe8),
    SUPPORT(R.string.model_path_support, 0x5cc48d),
    SKIRT(R.string.model_path_skirt, 0x4fa3a5),
    IRONING(R.string.model_path_ironing, 0xf3b0a2),
    TOWER(R.string.model_path_tower, 0xa6c26a),
    OTHER(R.string.model_path_other, 0xc3c7cd);

    val label: String get() = tr(title)

    companion object {
        /** Il tratto col nome dato dai programmi: «External perimeter», «Outer wall», «WALL-OUTER»… */
        fun of(name: String): Feature = name.lowercase().let { s ->
            when {
                "overhang" in s -> OVERHANG
                "bridge" in s -> BRIDGE
                "support" in s -> SUPPORT
                "external" in s || "outer" in s -> OUTER
                "perimeter" in s || "wall" in s || "gap" in s -> INNER
                "ironing" in s -> IRONING
                "top" in s -> TOP
                "bottom" in s -> BOTTOM
                "solid" in s || s == "skin" -> SOLID
                "infill" in s || s == "fill" -> INFILL
                "skirt" in s || "brim" in s -> SKIRT
                "tower" in s || "wipe" in s || "flush" in s -> TOWER
                else -> OTHER
            }
        }
    }
}

/**
 * Il percorso dell'ugello: quattro numeri per punto (x, y, z e il tratto che ci arriva: tipo nei primi 8 bit, larghezza in
 * centesimi di millimetro nei 16 dopo). [layers] dice a che punto comincia ogni strato, [heights] a che altezza sta.
 */
class ToolPath(private val points: IntArray, val count: Int, val layers: IntArray, val heights: FloatArray, val used: Set<Feature>, val measures: Measures) : Geometry() {
    /** Quanto è alto di solito uno strato. */
    fun thickness(): Double = heights.toList().zipWithNext { a, b -> (b - a).toDouble() }.filter { it > 0.01 }.sorted().let { if (it.isEmpty()) 0.2 else it[it.size / 2] }

    override fun table(name: String, part: Int) = if (name == "points" && part.toLong() * PART < count * 4L) slice(count * 4, part) { putInt(points[it]) } else null
}

/** Raccoglie i movimenti; se sono troppi toglie i punti più fitti. */
class ToolPathBuilder(private val limit: Int = LIMIT) {
    private var points = IntArray(4 * 4096)
    private var count = 0
    private var layers = IntArray(256)
    private var heights = FloatArray(256)
    private var layerCount = 0
    private var tolerance = 0.0
    private val used = java.util.EnumSet.noneOf(Feature::class.java)
    private val lo = DoubleArray(3) { Double.POSITIVE_INFINITY }
    private val hi = DoubleArray(3) { Double.NEGATIVE_INFINITY }
    private var pending = false
    private var marked = false
    private var fromX = 0.0
    private var fromY = 0.0

    /** Vero se si sono dovuti togliere dei punti. */
    val thinned get() = tolerance > 0
    val empty get() = used.isEmpty()

    /** Il programma dice che comincia uno strato: da qui in poi gli strati sono quelli che dice lui. */
    fun layer() {
        if (!marked) layerCount = min(layerCount, 1)
        marked = true
        pending = true
    }

    fun travel(x: Double, y: Double, z: Double) {
        if (count > 0 && points[4 * count - 1] and 255 == Feature.TRAVEL.ordinal && !startsLayer(count - 1)) count-- // due spostamenti di fila ne fanno uno
        put(x, y, z, 0)
    }

    fun extrude(x: Double, y: Double, z: Double, feature: Feature, width: Double) {
        if (layerCount == 0 || pending || !marked && abs(z - heights[layerCount - 1]) > 0.04) begin(z)
        used += feature
        // gli avvii e le pulizie dell'ugello fuori dal pezzo non fanno parte dell'ingombro
        if (feature != Feature.SKIRT && feature != Feature.OTHER && feature != Feature.TOWER) grow(x, y, z)
        put(x, y, z, feature.ordinal or (width.coerceIn(0.05, 5.0) * 100).toInt().shl(8))
    }

    private fun grow(x: Double, y: Double, z: Double) {
        lo[0] = min(lo[0], min(x, fromX)); hi[0] = max(hi[0], max(x, fromX))
        lo[1] = min(lo[1], min(y, fromY)); hi[1] = max(hi[1], max(y, fromY))
        lo[2] = min(lo[2], 0.0); hi[2] = max(hi[2], z)
    }

    private fun startsLayer(i: Int) = layerCount > 0 && layers[layerCount - 1] > i

    private fun begin(z: Double) {
        pending = false
        if (layerCount == MAX_LAYERS) return
        if (layerCount == layers.size) {
            layers = layers.copyOf(layerCount * 2)
            heights = heights.copyOf(layerCount * 2)
        }
        layers[layerCount] = count
        heights[layerCount++] = z.toFloat()
    }

    private fun put(x: Double, y: Double, z: Double, kind: Int) {
        if (!(abs(x) < 1e6 && abs(y) < 1e6 && abs(z) < 1e6)) return
        if (tolerance > 0 && kind != 0 && count > 0 && points[4 * count - 1] == kind && !startsLayer(count - 1) && count > 1 && near(count - 2, x, y, z)) count--
        if (4 * count + 4 > points.size) points = points.copyOf(min(points.size * 2, 4 * limit + 4))
        points[4 * count] = x.toFloat().toRawBits()
        points[4 * count + 1] = y.toFloat().toRawBits()
        points[4 * count + 2] = z.toFloat().toRawBits()
        points[4 * count + 3] = kind
        count++
        fromX = x
        fromY = y
        if (count > limit) thin()
    }

    private fun near(i: Int, x: Double, y: Double, z: Double) =
        hypot(x - Float.fromBits(points[4 * i]), y - Float.fromBits(points[4 * i + 1])) < tolerance && abs(z - Float.fromBits(points[4 * i + 2])) < tolerance

    private fun thin() {
        while (count > limit / 2) {
            tolerance = if (tolerance == 0.0) 0.2 else tolerance * 1.6
            var kept = 0
            var layer = 0
            for (i in 0 until count) {
                if (layer < layerCount && layers[layer] == i) layers[layer++] = kept
                val last = i + 1 == count || layer < layerCount && layers[layer] == i + 1
                // si salta un punto vicino a quello tenuto prima, se il tratto continua uguale
                if (!last && kept > 0 && points[4 * i + 3] == points[4 * i + 7] && near(kept - 1, Float.fromBits(points[4 * i]).toDouble(), Float.fromBits(points[4 * i + 1]).toDouble(), Float.fromBits(points[4 * i + 2]).toDouble())) continue
                System.arraycopy(points, 4 * i, points, 4 * kept++, 4)
            }
            while (layer < layerCount) layers[layer++] = kept
            count = kept
            if (tolerance > 50) break
        }
    }

    fun build(): ToolPath {
        // senza pezzo (solo un bordo, o un disegno col laser) vale tutto quello che si vede
        if (lo[0].isInfinite()) for (i in 0 until count) for (a in 0..2) {
            val v = Float.fromBits(points[4 * i + a]).toDouble()
            lo[a] = min(lo[a], v)
            hi[a] = max(hi[a], v)
        }
        return ToolPath(points, count, layers.copyOf(layerCount), heights.copyOf(layerCount), used, Measures(lo, hi, 0.0, 0.0, 0, null, false))
    }

    companion object {
        const val LIMIT = 2_500_000
        private const val MAX_LAYERS = 50_000
    }
}
