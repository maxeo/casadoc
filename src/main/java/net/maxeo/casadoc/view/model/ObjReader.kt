package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File

/** OBJ: vertici (anche col colore), facce con quanti lati si vuole, oggetti e materiali. I colori veri starebbero nel file .mtl accanto, che qui non c'è. */
object ObjReader {
    private const val MAX_SIDES = 10_000

    fun read(file: File, limit: Int = MeshBuilder.LIMIT): Model = read(file.content(), limit)

    fun read(file: Content, limit: Int = MeshBuilder.LIMIT): Model {
        val builder = MeshBuilder(limit)
        val points = Points()
        val materials = LinkedHashMap<String, Int>()
        val face = IntArray(MAX_SIDES)
        var name = ""
        var material = ""
        LineScanner(file.stream()).use { s ->
            while (s.next()) {
                val c = s.peek()
                when {
                    c == 'v'.code && s.skip("v") -> points.add(s)
                    c == 'f'.code && s.skip("f") -> {
                        var n = 0
                        while (n < MAX_SIDES && s.peek() != 0) {
                            val i = s.number(false)
                            // «vertice/immagine/normale»: qui serve solo il vertice
                            while (s.at < s.length && s.line[s.at] > 32) s.at++
                            face[n++] = if (i.isNaN()) -1 else if (i < 0) points.count + i.toInt() else i.toInt() - 1
                        }
                        builder.polygon(face, n, points)
                    }
                    c == 'o'.code && s.skip("o") || c == 'g'.code && s.skip("g") -> {
                        name = s.rest().take(80)
                        builder.group(name, materials[material] ?: 0)
                    }
                    c == 'u'.code && s.skip("usemtl") -> {
                        material = s.rest()
                        val color = materials.getOrPut(material) { Palette.named(material) ?: Palette.at(materials.size) }
                        builder.group(name, color)
                    }
                }
            }
        }
        if (points.count == 0) throw UnreadableException(tr(R.string.model_damaged, "OBJ"))
        return Model(builder.build(), warnings = builder.warnings() + listOfNotNull(tr(R.string.model_obj_colors).takeIf { materials.isNotEmpty() }))
    }
}

/** I vertici di un formato che li elenca una volta e poi li chiama per numero. */
internal class Points {
    var xyz = FloatArray(3 * 1024)
    var colors: IntArray? = null
    var count = 0

    // il triangolo che si sta componendo, per non crearne uno nuovo ogni volta
    val corners = DoubleArray(9)
    val cornerColors = IntArray(3)

    fun add(x: Double, y: Double, z: Double, color: Int = 0) {
        if (count * 3 + 3 > xyz.size) {
            if (count > MAX) throw UnreadableException(tr(R.string.model_too_many_points))
            xyz = xyz.copyOf(xyz.size / 2 * 3)
            colors = colors?.copyOf(xyz.size / 3)
        }
        if (color != 0 && colors == null) colors = IntArray(xyz.size / 3)
        xyz[3 * count] = x.toFloat()
        xyz[3 * count + 1] = y.toFloat()
        xyz[3 * count + 2] = z.toFloat()
        colors?.set(count, color)
        count++
    }

    // «v x y z», a volte seguito da rosso, verde e blu fra 0 e 1
    fun add(s: LineScanner) {
        val x = s.number(); val y = s.number(); val z = s.number()
        val r = s.number(); val g = s.number(); val b = s.number()
        add(x, y, z, if (b.isNaN()) 0 else Rgba.of(r, g, b))
    }

    private companion object {
        const val MAX = 30_000_000
    }
}

/** La faccia [face] di [sides] lati come triangoli a ventaglio dal primo vertice; i numeri senza vertice si contano come rovinati. */
internal fun MeshBuilder.polygon(face: IntArray, sides: Int, points: Points) {
    val v = points.corners
    val c = points.cornerColors
    for (k in 1 until sides - 1) {
        for (j in 0..2) {
            val i = face[if (j == 0) 0 else k + j - 1]
            if (i < 0 || i >= points.count) v[3 * j] = Double.NaN
            else {
                for (a in 0..2) v[3 * j + a] = points.xyz[3 * i + a].toDouble()
                c[j] = points.colors?.get(i) ?: 0
            }
        }
        triangle(v, if (points.colors != null) c else null)
    }
}

/** I colori per distinguere i pezzi quando il file non ne dà. */
object Palette {
    private val COLORS = intArrayOf(0x8ab4f8, 0xf6ae5f, 0x81c995, 0xf28b82, 0xc58af9, 0x78d9ec, 0xfdd663, 0xff8bcb, 0xb7c98a, 0xa1a8b3)
    private val NAMES = mapOf("red" to 0xd64541, "rosso" to 0xd64541, "green" to 0x4caf6a, "verde" to 0x4caf6a, "blue" to 0x4a7fd6, "blu" to 0x4a7fd6, "white" to 0xf2f2f2, "bianco" to 0xf2f2f2,
        "black" to 0x3a3a3e, "nero" to 0x3a3a3e, "yellow" to 0xf2cf4a, "giallo" to 0xf2cf4a, "orange" to 0xee8a3c, "arancione" to 0xee8a3c, "gray" to 0x9a9da3, "grey" to 0x9a9da3, "grigio" to 0x9a9da3, "brown" to 0x8a5a3c, "marrone" to 0x8a5a3c)

    fun at(i: Int): Int = rgb(COLORS[i % COLORS.size])

    /** Il colore di un materiale che si chiama come un colore. */
    fun named(name: String): Int? = name.lowercase().split(Regex("[^a-z]+")).firstNotNullOfOrNull(NAMES::get)?.let(::rgb)

    private fun rgb(c: Int) = Rgba.of(c shr 16, c shr 8 and 255, c and 255)
}
