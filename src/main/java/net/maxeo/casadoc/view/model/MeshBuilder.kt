package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Raccoglie i triangoli di un modello in tabelle di numeri, unendo i vertici uguali. Oltre [limit] triangoli raggruppa i vertici
 * vicini in cubetti sempre più grandi, mentre legge: così anche un file enorme occupa poco. Le misure restano quelle vere.
 */
class MeshBuilder(private val limit: Int = LIMIT) {
    class Group(val name: String, val color: Int, val texture: Int)

    internal var positions = FloatArray(3 * 1024)
    internal var vertices = 0
    internal var triangles = IntArray(3 * 1024)
    internal var count = 0
    internal var colors: IntArray? = null
    internal var uv: FloatArray? = null
    internal var owners = ShortArray(1024)
    internal val groups = ArrayList<Group>()

    /** Dove cominciano i vertici di ogni oggetto separato. */
    internal val starts = arrayListOf(0)

    /** Il lato dei cubetti; 0 finché i vertici sono quelli veri. */
    var cell = 0.0
        private set
    private var weights = IntArray(0)
    private var table = IntArray(4096).also { it.fill(-1) }

    private var group = 0
    private val names = HashMap<String, Int>()

    /** Il colore dei prossimi triangoli; 0 = quello del gruppo. */
    var color = 0

    var total = 0L
        private set
    var broken = 0L
        private set
    private var area = 0.0
    private var volume = 0.0
    private val origin = DoubleArray(3)
    private val min = DoubleArray(3) { Double.POSITIVE_INFINITY }
    private val max = DoubleArray(3) { Double.NEGATIVE_INFINITY }

    /** I prossimi triangoli vanno nel gruppo [name], anche se era già cominciato. */
    fun group(name: String, color: Int = 0, texture: Int = -1) {
        group = names.getOrPut("$name\u0000$color\u0000$texture") {
            if (groups.size == MAX_GROUPS) return@getOrPut MAX_GROUPS - 1
            groups += Group(name, color, texture)
            groups.size - 1
        }
    }

    /** Da qui comincia un altro oggetto: i suoi vertici non si uniscono a quelli di prima. */
    fun separate() {
        if (starts.last() != vertices) starts += vertices
    }

    private val ids = IntArray(3)

    /** Un triangolo: nove coordinate, e facoltativi i colori dei tre vertici e le loro sei coordinate dell'immagine. */
    fun triangle(v: DoubleArray, colorsOf: IntArray? = null, uvOf: FloatArray? = null) {
        for (x in v) if (!(abs(x) < MAX_SIZE)) {
            if (++broken + total > MAX_TOTAL) throw UnreadableException(tr(R.string.model_too_many_triangles))
            return
        }
        if (++total + broken > MAX_TOTAL) throw UnreadableException(tr(R.string.model_too_many_triangles))
        if (groups.isEmpty()) group("")
        measure(v)
        for (k in 0..2) ids[k] = vertex(even(v[3 * k]), even(v[3 * k + 1]), even(v[3 * k + 2]),
            colorsOf?.get(k) ?: color, uvOf?.get(2 * k) ?: 0f, uvOf?.get(2 * k + 1) ?: 0f, uvOf != null)
        // un triangolo senza superficie non si vede e non serve neanche a sapere se la forma è chiusa
        if (ids[0] == ids[1] || ids[1] == ids[2] || ids[2] == ids[0]) return
        if (count * 3 + 3 > triangles.size) triangles = triangles.copyOf(grown(triangles.size, limit * 3 + 3))
        if (count >= owners.size) owners = owners.copyOf(grown(owners.size, limit + 1))
        ids.copyInto(triangles, count * 3)
        owners[count++] = group.toShort()
        if (count > limit) simplify()
    }

    /** Lo stesso punto calcolato in due modi può venire 0 e 0,00000000001: sotto il milionesimo di millimetro è uguale. */
    private fun even(x: Double): Float = if (abs(x) < 16) (Math.rint(x * GRID) / GRID).toFloat() + 0f else x.toFloat()

    private fun measure(v: DoubleArray) {
        for (i in 0..8) {
            if (v[i] < min[i % 3]) min[i % 3] = v[i]
            if (v[i] > max[i % 3]) max[i % 3] = v[i]
        }
        if (total == 1L) for (i in 0..2) origin[i] = v[i]
        val ux = v[3] - v[0]; val uy = v[4] - v[1]; val uz = v[5] - v[2]
        val wx = v[6] - v[0]; val wy = v[7] - v[1]; val wz = v[8] - v[2]
        val nx = uy * wz - uz * wy; val ny = uz * wx - ux * wz; val nz = ux * wy - uy * wx
        area += sqrt(nx * nx + ny * ny + nz * nz) / 2
        volume += ((v[0] - origin[0]) * nx + (v[1] - origin[1]) * ny + (v[2] - origin[2]) * nz) / 6
    }

    private fun vertex(x: Float, y: Float, z: Float, c: Int, u: Float, w: Float, textured: Boolean): Int {
        if (c != 0 && colors == null) colors = IntArray(positions.size / 3)
        if (textured && uv == null) uv = FloatArray(positions.size / 3 * 2)
        val cs = colors
        val ts = uv
        var slot = hash(x, y, z, starts.last()) and (table.size - 1)
        while (true) {
            val i = table[slot]
            if (i < 0) break
            if (i >= starts.last() && same(i, x, y, z) && (cs == null || cs[i] == c) && (ts == null || cell > 0 || ts[2 * i] == u && ts[2 * i + 1] == w)) {
                if (cell > 0) blend(i, x, y, z)
                return i
            }
            slot = (slot + 1) and (table.size - 1)
        }
        if (vertices * 3 + 3 > positions.size) growVertices()
        val i = vertices++
        positions[3 * i] = x
        positions[3 * i + 1] = y
        positions[3 * i + 2] = z
        colors?.set(i, c)
        uv?.let {
            it[2 * i] = u
            it[2 * i + 1] = w
        }
        if (cell > 0) weights[i] = 1
        table[slot] = i
        if (vertices * 2 > table.size) rehash(table.size * 2)
        return i
    }

    private fun growVertices() {
        val size = grown(positions.size / 3, Int.MAX_VALUE / 3)
        positions = positions.copyOf(size * 3)
        colors = colors?.copyOf(size)
        uv = uv?.copyOf(size * 2)
        if (cell > 0) weights = weights.copyOf(size)
    }

    private fun grown(size: Int, most: Int) = minOf(size + size / 2 + 3, most).let { it - it % 3 }.coerceAtLeast(size + 3)

    private fun same(i: Int, x: Float, y: Float, z: Float): Boolean {
        val a = positions[3 * i]; val b = positions[3 * i + 1]; val c = positions[3 * i + 2]
        return if (cell == 0.0) a == x && b == y && c == z else floor(a / cell) == floor(x / cell) && floor(b / cell) == floor(y / cell) && floor(c / cell) == floor(z / cell)
    }

    private fun hash(x: Float, y: Float, z: Float, start: Int): Int {
        var h = start
        if (cell == 0.0) {
            h = h * 31 + x.toRawBits()
            h = h * -0x61c88647 + y.toRawBits()
            h = h * -0x61c88647 + z.toRawBits()
        } else {
            h = h * 31 + floor(x / cell).toInt()
            h = h * -0x61c88647 + floor(y / cell).toInt()
            h = h * -0x61c88647 + floor(z / cell).toInt()
        }
        h *= -0x7a143589
        return h xor (h ushr 15)
    }

    private fun blend(i: Int, x: Float, y: Float, z: Float) {
        // la media di punti dello stesso cubetto resta nel cubetto; oltre tanti punti non si sposta più
        if (weights[i] >= 64) return
        val n = ++weights[i]
        val a = positions[3 * i] + (x - positions[3 * i]) / n
        val b = positions[3 * i + 1] + (y - positions[3 * i + 1]) / n
        val c = positions[3 * i + 2] + (z - positions[3 * i + 2]) / n
        if (!same(i, a, b, c)) return
        positions[3 * i] = a
        positions[3 * i + 1] = b
        positions[3 * i + 2] = c
    }

    private fun rehash(size: Int) {
        table = IntArray(size).also { it.fill(-1) }
        var at = 0
        for (i in 0 until vertices) {
            while (at + 1 < starts.size && starts[at + 1] <= i) at++
            var slot = hash(positions[3 * i], positions[3 * i + 1], positions[3 * i + 2], starts[at]) and (size - 1)
            while (table[slot] >= 0) slot = (slot + 1) and (size - 1)
            table[slot] = i
        }
    }

    private fun simplify() {
        val edge = sqrt(area / total)
        while (count > limit / 2) {
            cell = if (cell == 0.0) maxOf(edge * 1.5, 1e-9) else cell * 1.4
            cluster()
        }
    }

    private fun cluster() {
        val old = positions
        val oldColors = colors
        val oldUv = uv
        val size = vertices
        val map = IntArray(size)
        positions = FloatArray(old.size)
        colors = oldColors?.let { IntArray(it.size) }
        uv = oldUv?.let { FloatArray(it.size) }
        weights = IntArray(old.size / 3)
        table.fill(-1)
        starts.clear()
        starts += 0
        vertices = 0
        for (i in 0 until size) map[i] = vertex(old[3 * i], old[3 * i + 1], old[3 * i + 2], oldColors?.get(i) ?: 0, oldUv?.get(2 * i) ?: 0f, oldUv?.get(2 * i + 1) ?: 0f, oldUv != null)
        var kept = 0
        for (t in 0 until count) {
            val a = map[triangles[3 * t]]; val b = map[triangles[3 * t + 1]]; val c = map[triangles[3 * t + 2]]
            if (a == b || b == c || c == a) continue
            triangles[3 * kept] = a
            triangles[3 * kept + 1] = b
            triangles[3 * kept + 2] = c
            owners[kept++] = owners[t]
        }
        count = kept
    }

    /** La geometria finita; il raccoglitore non si usa più. */
    fun build(): Mesh {
        if (count == 0) throw UnreadableException(tr(R.string.model_no_shape))
        table = IntArray(0)
        weights = table
        return MeshFinisher(this).finish { open, flipped ->
            Measures(min, max, abs(volume), area, total, if (cell > 0) null else open == 0, flipped, open)
        }
    }

    /** Vero se le facce guardano verso l'interno: allora si girano tutte. */
    internal val inward get() = volume < 0

    /** Gli avvisi comuni a tutti i formati. */
    fun warnings(): List<String> = listOfNotNull(
        tr(R.string.model_simplified).takeIf { cell > 0 },
        tr(R.string.model_broken_triangles).takeIf { broken > 0 },
    )

    companion object {
        const val LIMIT = 2_000_000
        private const val MAX_TOTAL = 60_000_000L
        private const val MAX_GROUPS = 400
        private const val MAX_SIZE = 1e9
        private const val GRID = 1048576.0
    }
}
