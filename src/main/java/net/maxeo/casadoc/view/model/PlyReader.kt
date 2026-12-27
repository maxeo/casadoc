package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.DataInputStream
import java.io.EOFException
import java.io.File
import java.io.InputStream

/** PLY, di testo e binari nei due ordini dei byte, coi colori dei vertici o delle facce. */
object PlyReader {
    private class Property(val name: String, val type: String, val countType: String?)

    private class Element(val name: String, val count: Long, val properties: ArrayList<Property> = ArrayList())

    fun read(file: File, limit: Int = MeshBuilder.LIMIT): Model = read(file.content(), limit)

    fun read(file: Content, limit: Int = MeshBuilder.LIMIT): Model {
        file.stream().buffered(1 shl 16).use { input ->
            if (line(input) != "ply") throw UnreadableException(tr(R.string.model_damaged, "PLY"))
            var format = ""
            val elements = ArrayList<Element>()
            while (true) {
                val words = line(input).split(' ').filter { it.isNotEmpty() }
                when (words.firstOrNull()) {
                    "format" -> format = words.getOrElse(1) { "" }
                    "element" -> elements += Element(words.getOrElse(1) { "" }, words.getOrNull(2)?.toLongOrNull()?.takeIf { it >= 0 } ?: damaged())
                    "property" -> {
                        val list = words.getOrNull(1) == "list"
                        if (words.size < if (list) 5 else 3) damaged()
                        (elements.lastOrNull() ?: damaged()).properties += if (list) Property(words[4], words[3], words[2]) else Property(words[2], words[1], null)
                    }
                    "end_header" -> break
                }
                if (elements.size > 100 || elements.any { it.properties.size > 1000 }) damaged()
            }
            if (elements.any { it.properties.isEmpty() && it.count > 0 }) damaged()
            val values = when (format) {
                "ascii" -> TextValues(LineScanner(input))
                "binary_little_endian" -> BinaryValues(DataInputStream(input), true)
                "binary_big_endian" -> BinaryValues(DataInputStream(input), false)
                else -> damaged()
            }
            val builder = MeshBuilder(limit)
            val points = Points()
            var cut = false
            try {
                for (e in elements) when (e.name) {
                    "vertex" -> vertices(e, values, points)
                    "face" -> faces(e, values, points, builder)
                    // quello che viene dopo le facce non serve; quello prima va attraversato
                    else -> if (builder.total == 0L) for (i in 0 until e.count) row(e, values) { _, _ -> }
                }
            } catch (_: EOFException) {
                cut = true
            }
            if (builder.total == 0L && points.count > 0) throw UnreadableException(if (cut) tr(R.string.model_shape_missing) else tr(R.string.model_only_points))
            return Model(builder.build(), warnings = listOfNotNull(tr(R.string.model_cut).takeIf { cut }) + builder.warnings())
        }
    }

    private fun vertices(e: Element, values: Values, points: Points) {
        val at = roles(e, "x", "y", "z", *COLORS)
        val real = e.properties.any { it.name.endsWith("red") && it.type in REAL }
        val v = DoubleArray(6)
        for (i in 0 until e.count) {
            v.fill(0.0)
            row(e, values) { p, x -> if (at[p] in 0..5) v[at[p]] = x }
            points.add(v[0], v[1], v[2], if (3 in at) color(v[3], v[4], v[5], real) else 0)
        }
    }

    private fun faces(e: Element, values: Values, points: Points, builder: MeshBuilder) {
        val at = roles(e, "vertex_indices", "vertex_index", "", *COLORS)
        val real = e.properties.any { it.name.endsWith("red") && it.type in REAL }
        val rgb = DoubleArray(3)
        val face = IntArray(MAX_SIDES)
        for (i in 0 until e.count) {
            var n = 0
            row(e, values) { p, x ->
                if (at[p] in 0..1) {
                    if (n < MAX_SIDES) face[n++] = if (x >= 0 && x < Int.MAX_VALUE) x.toInt() else -1
                } else if (at[p] in 3..5) rgb[at[p] - 3] = x
            }
            builder.color = if (3 in at) color(rgb[0], rgb[1], rgb[2], real) else 0
            builder.polygon(face, n, points)
        }
    }

    private fun color(r: Double, g: Double, b: Double, real: Boolean) = if (real) Rgba.of(r, g, b) else Rgba.of(r.toInt(), g.toInt(), b.toInt())

    /** Che cosa rappresenta ogni proprietà: il posto del suo nome fra [names], o -1. I colori si chiamano anche «diffuse_red». */
    private fun roles(e: Element, vararg names: String) = IntArray(e.properties.size) { names.indexOf(e.properties[it].name.removePrefix("diffuse_")) }

    private inline fun row(e: Element, values: Values, take: (Int, Double) -> Unit) {
        values.row()
        for (p in e.properties.indices) {
            val property = e.properties[p]
            if (property.countType == null) take(p, values.next(property.type))
            else {
                val n = values.next(property.countType)
                if (!(n >= 0 && n < MAX_LIST)) damaged()
                for (k in 0 until n.toInt()) take(p, values.next(property.type))
            }
        }
    }

    private interface Values {
        /** Comincia una riga; [EOFException] se il file è finito. */
        fun row()

        fun next(type: String): Double
    }

    private class TextValues(private val s: LineScanner) : Values {
        override fun row() {
            do if (!s.next()) throw EOFException() while (s.peek() == 0)
        }

        override fun next(type: String) = s.number().let { if (it.isNaN()) 0.0 else it }
    }

    private class BinaryValues(private val s: DataInputStream, private val little: Boolean) : Values {
        override fun row() {}

        override fun next(type: String): Double = when (type) {
            "char", "int8" -> s.readByte().toDouble()
            "uchar", "uint8" -> s.readUnsignedByte().toDouble()
            "short", "int16" -> short().toDouble()
            "ushort", "uint16" -> (short().toInt() and 0xffff).toDouble()
            "int", "int32" -> int().toDouble()
            "uint", "uint32" -> (int().toLong() and 0xffffffffL).toDouble()
            "float", "float32" -> Float.fromBits(int()).toDouble()
            "double", "float64" -> Double.fromBits(s.readLong().let { if (little) java.lang.Long.reverseBytes(it) else it })
            else -> damaged()
        }

        private fun short() = s.readShort().let { if (little) java.lang.Short.reverseBytes(it) else it }

        private fun int() = s.readInt().let { if (little) Integer.reverseBytes(it) else it }
    }

    // l'intestazione si legge un byte alla volta: subito dopo cominciano i numeri
    private fun line(input: InputStream): String {
        val out = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0) damaged()
            if (c == '\n'.code) return out.toString().trim()
            if (out.length > 4096) damaged()
            out.append(c.toChar())
        }
    }

    private fun damaged(): Nothing = throw UnreadableException(tr(R.string.model_damaged, "PLY"))

    private val COLORS = arrayOf("red", "green", "blue")
    private val REAL = setOf("float", "float32", "double", "float64")
    private const val MAX_SIDES = 10_000
    private const val MAX_LIST = 1_000_000.0
}
