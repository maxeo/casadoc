package net.maxeo.casadoc.view.model

import java.util.Arrays
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Dai triangoli raccolti alla geometria da disegnare: vertice per vertice guarda le facce che ci arrivano, e da lì ricava le
 * normali (sfumate sulle curve, nette sugli spigoli), gli spigoli vivi e se la forma è chiusa.
 */
internal class MeshFinisher(private val from: MeshBuilder) {
    private val count = from.count
    private var triangles = from.triangles
    private lateinit var owners: ShortArray

    // i vertici in uscita: da quale vengono, e la loro normale
    private var sources = IntArray(from.vertices + from.vertices / 4 + 16)
    private var normals = IntArray(sources.size)
    private var made = 0

    private var edges = IntArray(1024)
    private var edgeOwners = ShortArray(512)
    private var edgeCount = 0
    private var lone = 0

    // le facce attorno al vertice che si sta guardando
    private var faces = DoubleArray(3 * 64)
    private var units = DoubleArray(3 * 64)
    private var links = LongArray(2 * 64)
    private val seeds = IntArray(MAX_FANS)
    private val sums = DoubleArray(3 * MAX_FANS)
    private val packed = IntArray(MAX_FANS)
    private var fans = IntArray(64)

    fun finish(measures: (open: Int, flipped: Boolean) -> Measures): Mesh {
        sortByGroup()
        if (from.inward) for (t in 0 until count) {
            val b = triangles[3 * t + 1]
            triangles[3 * t + 1] = triangles[3 * t + 2]
            triangles[3 * t + 2] = b
        }
        val points = points()
        val first = IntArray(from.vertices + 1)
        for (i in 0 until count * 3) first[point(points, i) + 1]++
        for (i in 0 until from.vertices) first[i + 1] += first[i]
        val corners = IntArray(count * 3)
        val at = first.copyOf()
        for (i in corners.indices) corners[at[point(points, i)]++] = i

        val indices = IntArray(count * 3)
        val drawn = IntArray(from.vertices) // il primo vertice in uscita di ogni punto
        var open = 0
        var flipped = false
        for (v in 0 until from.vertices) {
            val size = first[v + 1] - first[v]
            if (size == 0) continue
            drawn[v] = made
            around(corners, first[v], size)
            flipped = links(points, corners, first[v], size, v) || flipped
            open += lone
            split(corners, first[v], size, indices)
        }
        for (i in 0 until edgeCount * 2) edges[i] = drawn[edges[i]]
        return assemble(indices, measures(open / 2, flipped)) // ogni lato si è visto dai suoi due capi
    }

    private fun point(points: IntArray?, corner: Int) = triangles[corner].let { if (points == null) it else points[it] }

    private fun sortByGroup() {
        owners = from.owners
        if ((1 until count).all { owners[it - 1] <= owners[it] }) return
        val at = IntArray(from.groups.size + 1)
        for (t in 0 until count) at[owners[t] + 1]++
        for (g in from.groups.indices) at[g + 1] += at[g]
        val sorted = IntArray(count * 3)
        val sortedOwners = ShortArray(count)
        for (t in 0 until count) {
            val to = at[owners[t].toInt()]++
            System.arraycopy(triangles, 3 * t, sorted, 3 * to, 3)
            sortedOwners[to] = owners[t]
        }
        triangles = sorted
        owners = sortedOwners
    }

    /** Se i vertici hanno colori o immagini, quelli nello stesso punto valgono per uno: qui il primo di ognuno. Altrimenti null. */
    private fun points(): IntArray? {
        if (from.colors == null && from.uv == null) return null
        val p = from.positions
        var size = 16
        while (size < from.vertices * 2) size *= 2
        val table = IntArray(size).also { it.fill(-1) }
        var start = 0
        var next = 1
        return IntArray(from.vertices) { i ->
            while (next < from.starts.size && from.starts[next] <= i) start = from.starts[next++]
            var h = ((start * 31 + p[3 * i].toRawBits()) * -0x61c88647 + p[3 * i + 1].toRawBits()) * -0x61c88647 + p[3 * i + 2].toRawBits()
            h *= -0x7a143589
            var slot = (h xor (h ushr 15)) and (size - 1)
            while (table[slot].let { k -> k >= 0 && !(k >= start && p[3 * k] == p[3 * i] && p[3 * k + 1] == p[3 * i + 1] && p[3 * k + 2] == p[3 * i + 2]) }) slot = (slot + 1) and (size - 1)
            if (table[slot] < 0) table[slot] = i
            table[slot]
        }
    }

    /** Le normali delle facce attorno a un vertice: [faces] lunghe quanto la superficie, [units] lunghe uno. */
    private fun around(corners: IntArray, start: Int, size: Int) {
        if (faces.size < size * 3) {
            faces = DoubleArray(size * 6)
            units = DoubleArray(size * 6)
            links = LongArray(size * 4)
            fans = IntArray(size * 2)
        }
        val p = from.positions
        for (k in 0 until size) {
            val t = corners[start + k] / 3 * 3
            val a = triangles[t] * 3; val b = triangles[t + 1] * 3; val c = triangles[t + 2] * 3
            val ux = (p[b] - p[a]).toDouble(); val uy = (p[b + 1] - p[a + 1]).toDouble(); val uz = (p[b + 2] - p[a + 2]).toDouble()
            val wx = (p[c] - p[a]).toDouble(); val wy = (p[c + 1] - p[a + 1]).toDouble(); val wz = (p[c + 2] - p[a + 2]).toDouble()
            val x = uy * wz - uz * wy; val y = uz * wx - ux * wz; val z = ux * wy - uy * wx
            val l = sqrt(x * x + y * y + z * z)
            faces[3 * k] = x
            faces[3 * k + 1] = y
            faces[3 * k + 2] = z
            units[3 * k] = if (l > 0) x / l else 0.0
            units[3 * k + 1] = if (l > 0) y / l else 0.0
            units[3 * k + 2] = if (l > 0) z / l else 0.0
        }
    }

    /**
     * I lati che partono da [v]: raccoglie quelli vivi, conta in [lone] quelli aperti e dice se ci sono facce girate al contrario.
     * Ogni faccia ha un lato che esce dal vertice e uno che ci entra; in una forma chiusa a ogni uscita corrisponde un'entrata.
     */
    private fun links(points: IntArray?, corners: IntArray, start: Int, size: Int, v: Int): Boolean {
        for (k in 0 until size) {
            val c = corners[start + k]
            val t = c / 3 * 3
            links[2 * k] = (point(points, t + (c - t + 1) % 3).toLong() shl 32) or (k.toLong() shl 1)
            links[2 * k + 1] = (point(points, t + (c - t + 2) % 3).toLong() shl 32) or (k.toLong() shl 1) or 1
        }
        Arrays.sort(links, 0, 2 * size)
        var flipped = false
        lone = 0
        var i = 0
        while (i < 2 * size) {
            val other = (links[i] shr 32).toInt()
            var end = i
            var sum = 0
            while (end < 2 * size && (links[end] shr 32).toInt() == other) sum += if (links[end++] and 1 == 0L) 1 else -1
            if ((end - i) % 2 != 0) lone++ else if (sum != 0) flipped = true
            if (v < other && (end - i != 2 || bent((links[i].toInt() ushr 1), (links[i + 1].toInt() ushr 1), sum != 0))) edge(v, other, owners[corners[start + (links[i].toInt() ushr 1)] / 3])
            i = end
        }
        return flipped
    }

    private fun bent(a: Int, b: Int, reversed: Boolean): Boolean {
        val dot = units[3 * a] * units[3 * b] + units[3 * a + 1] * units[3 * b + 1] + units[3 * a + 2] * units[3 * b + 2]
        return (if (reversed) -dot else dot) < EDGE
    }

    private fun edge(a: Int, b: Int, owner: Short) {
        if (edgeCount == MAX_EDGES) return
        if (edgeCount * 2 + 2 > edges.size) {
            edges = edges.copyOf(edges.size * 2)
            edgeOwners = edgeOwners.copyOf(edgeOwners.size * 2)
        }
        edges[2 * edgeCount] = a
        edges[2 * edgeCount + 1] = b
        edgeOwners[edgeCount++] = owner
    }

    /** Divide le facce attorno a un vertice in ventagli lisci: ognuno diventa un vertice in uscita con la sua normale. */
    private fun split(corners: IntArray, start: Int, size: Int, indices: IntArray) {
        var n = 0
        for (k in 0 until size) {
            var best = -1
            var closest = SMOOTH
            for (f in 0 until n) {
                val s = seeds[f]
                val dot = units[3 * k] * units[3 * s] + units[3 * k + 1] * units[3 * s + 1] + units[3 * k + 2] * units[3 * s + 2]
                if (dot > closest) {
                    closest = dot
                    best = f
                }
            }
            if (best < 0) {
                if (n < MAX_FANS) {
                    seeds[n] = k
                    for (j in 0..2) sums[3 * n + j] = 0.0
                    n++
                }
                best = n - 1
            }
            for (j in 0..2) sums[3 * best + j] += faces[3 * k + j]
            fans[k] = best
        }
        for (f in 0 until n) packed[f] = pack(sums[3 * f], sums[3 * f + 1], sums[3 * f + 2])
        val base = made
        for (k in 0 until size) {
            val source = triangles[corners[start + k]]
            val normal = packed[fans[k]]
            var out = base
            // pochi vertici per punto; se fossero tantissimi si smette di cercare i doppi
            val stop = minOf(made, base + 256)
            while (out < stop && (sources[out] != source || normals[out] != normal)) out++
            if (out == stop) {
                out = made
                if (made == sources.size) {
                    sources = sources.copyOf(made + made / 2)
                    normals = normals.copyOf(sources.size)
                }
                sources[made] = source
                normals[made++] = normal
            }
            indices[corners[start + k]] = out
        }
    }

    private fun pack(x: Double, y: Double, z: Double): Int {
        val l = maxOf(sqrt(x * x + y * y + z * z), 1e-300)
        fun ten(v: Double) = Math.round(v / l * 511).toInt() and 0x3ff
        return ten(x) or (ten(y) shl 10) or (ten(z) shl 20)
    }

    private fun assemble(indices: IntArray, measures: Measures): Mesh {
        val p = from.positions
        val positions = FloatArray(made * 3) { p[3 * sources[it / 3] + it % 3] }
        val colors = from.colors?.let { c -> IntArray(made) { c[sources[it]] } }
        val uv = from.uv?.let { u -> FloatArray(made * 2) { u[2 * sources[it / 2] + it % 2] } }
        val sizes = IntArray(from.groups.size)
        for (t in 0 until count) sizes[owners[t].toInt()]++
        val edgeSizes = IntArray(sizes.size)
        for (e in 0 until edgeCount) edgeSizes[edgeOwners[e].toInt()]++
        val edgeAt = IntArray(sizes.size)
        for (g in 1 until sizes.size) edgeAt[g] = edgeAt[g - 1] + edgeSizes[g - 1]
        var first = 0
        val groups = from.groups.mapIndexedNotNull { g, it ->
            val at = first
            first += sizes[g]
            if (sizes[g] == 0) null else MeshGroup(it.name, it.color, it.texture, at * 3, sizes[g] * 3, edgeAt[g] * 2, edgeSizes[g] * 2)
        }
        val sorted = IntArray(edgeCount * 2)
        for (e in 0 until edgeCount) {
            val to = edgeAt[edgeOwners[e].toInt()]++
            sorted[2 * to] = edges[2 * e]
            sorted[2 * to + 1] = edges[2 * e + 1]
        }
        return Mesh(positions, if (normals.size == made) normals else normals.copyOf(made), colors, uv, indices, sorted, groups, measures)
    }

    private companion object {
        const val MAX_FANS = 32
        const val MAX_EDGES = 1_500_000

        /** Il coseno sotto cui due facce vicine non sfumano una nell'altra (35°) e quello sotto cui il lato si disegna (28°). */
        const val SMOOTH = 0.819
        const val EDGE = 0.883
    }
}
