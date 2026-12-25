package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.view.PageResource
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Un pezzo che si può colorare e nascondere: [first] e [count] sono in indici, [firstEdge] e [edges] in capi di spigolo. */
class MeshGroup(val name: String, val color: Int, val texture: Int, val first: Int, val count: Int, val firstEdge: Int, val edges: Int)

/** Quello che si dice di una forma; le misure sono in millimetri. [closed] è null se non si è potuto stabilire, [open] quanti lati hanno una faccia sola. */
class Measures(val min: DoubleArray, val max: DoubleArray, val volume: Double, val area: Double, val triangles: Long, val closed: Boolean?, val flipped: Boolean, val open: Int = 0) {
    /** Pochi lati aperti in una forma grande sono difetti minuscoli: il volume torna lo stesso. */
    val nearlyClosed get() = closed == false && open < triangles / 500
}

/** Una geometria pronta da disegnare, che la pagina chiede a pezzi con `res/mesh/<tabella>/<pezzo>`. */
sealed class Geometry {
    abstract fun table(name: String, part: Int): ByteArray?

    fun resource(name: String): PageResource? {
        val path = name.split('/')
        val part = path.getOrNull(2)?.toIntOrNull() ?: return null
        if (path.size != 3 || path[0] != "mesh" || part < 0) return null
        return table(path[1], part)?.let { PageResource("application/octet-stream", it) }
    }

    protected fun slice(size: Int, part: Int, put: ByteBuffer.(Int) -> Unit): ByteArray? {
        val from = part.toLong() * PART
        if (from >= size) return null
        val to = minOf(size.toLong(), from + PART).toInt()
        val out = ByteBuffer.allocate((to - from.toInt()) * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in from.toInt() until to) out.put(i)
        return out.array()
    }

    protected fun slice(a: IntArray, part: Int) = slice(a.size, part) { putInt(a[it]) }

    protected fun slice(a: FloatArray, part: Int) = slice(a.size, part) { putFloat(a[it]) }

    companion object {
        /** Quanti numeri da 4 byte in un pezzo; lo usa anche model.js. Divisibile per 2, 3 e 4. */
        const val PART = 1_200_000
    }
}

/**
 * Triangoli: posizioni a tre float, normali impacchettate (10 bit per asse), colori RGBA e coordinate dell'immagine se ci sono,
 * indici ordinati per gruppo e spigoli vivi a coppie di indici.
 */
class Mesh(
    val positions: FloatArray,
    val normals: IntArray,
    val colors: IntArray?,
    val uv: FloatArray?,
    val indices: IntArray,
    val edges: IntArray,
    val groups: List<MeshGroup>,
    val measures: Measures,
) : Geometry() {
    override fun table(name: String, part: Int) = when (name) {
        "positions" -> slice(positions, part)
        "normals" -> slice(normals, part)
        "colors" -> colors?.let { slice(it, part) }
        "uv" -> uv?.let { slice(it, part) }
        "indices" -> slice(indices, part)
        "edges" -> slice(edges, part)
        else -> null
    }
}

/** Colori come interi 0xAABBGGRR, cioè byte RGBA nell'ordine del disegno; 0 vuol dire «nessuno». */
object Rgba {
    fun of(r: Int, g: Int, b: Int): Int = (255 shl 24) or (b.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or r.coerceIn(0, 255)

    fun of(r: Double, g: Double, b: Double): Int = of(Math.round(r * 255).toInt(), Math.round(g * 255).toInt(), Math.round(b * 255).toInt())

    /** «#RRGGBB» o «#RRGGBBAA»; 0 se non è un colore. */
    fun parse(hex: String): Int {
        val s = hex.trim().removePrefix("#")
        if (s.length != 6 && s.length != 8) return 0
        val n = s.take(6).toIntOrNull(16) ?: return 0
        return of(n shr 16, n shr 8 and 255, n and 255)
    }

    fun css(color: Int): String = "#%06x".format((color and 255 shl 16) or (color and 0xff00) or (color shr 16 and 255))
}
