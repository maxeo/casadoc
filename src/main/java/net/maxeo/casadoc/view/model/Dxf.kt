package net.maxeo.casadoc.view.model

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.UnreadableException
import java.io.File
import java.nio.charset.Charset

/** Un elemento del disegno: coppie «codice, valore» nell'ordine del file; [inner] sono i vertici e gli attributi che lo seguono. */
internal class DxfEntity(val type: String) {
    private var codes = IntArray(16)
    private val values = ArrayList<String>(16)
    val inner = ArrayList<DxfEntity>(0)
    val size get() = values.size

    fun add(code: Int, value: String) {
        if (values.size == codes.size) codes = codes.copyOf(codes.size * 2)
        codes[values.size] = code
        values += value
    }

    fun code(i: Int) = codes[i]

    fun value(i: Int) = values[i]

    fun real(i: Int) = values[i].toDoubleOrNull()?.takeIf { it.isFinite() } ?: 0.0

    fun text(code: Int): String? = values.indices.firstOrNull { codes[it] == code }?.let(values::get)

    fun number(code: Int, otherwise: Double = 0.0): Double = text(code)?.toDoubleOrNull()?.takeIf { it.isFinite() } ?: otherwise

    fun int(code: Int, otherwise: Int = 0): Int = text(code)?.toIntOrNull() ?: otherwise

    fun has(code: Int) = text(code) != null

    /** Tutti i punti scritti coi codici [code] e [code] + 10. */
    fun points(code: Int = 10): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        for (i in values.indices) if (codes[i] == code) out += doubleArrayOf(real(i), 0.0)
        else if (codes[i] == code + 10 && out.isNotEmpty()) out.last()[1] = real(i)
        return out
    }
}

internal class DxfBlock(val x: Double, val y: Double) {
    val entities = ArrayList<DxfEntity>()
}

internal class DxfLayer(val color: Int, val hidden: Boolean)

/** DXF, il disegno scambiato fra i programmi CAD: si legge man mano e si disegna in SVG con [DxfDrawing]. */
object DxfReader {
    private const val MAX_ENTITIES = 1_500_000

    fun read(file: File): Drawing = read(file.content())

    fun read(file: Content): Drawing {
        val head = ByteArray(22)
        file.stream().use { it.fill(head) }
        if (String(head, Charsets.ISO_8859_1).startsWith("AutoCAD Binary DXF")) throw UnreadableException(tr(R.string.model_binary_dxf))
        return LineScanner(file.stream()).use { Parser(it).read() }
    }

    private class Parser(private val s: LineScanner) {
        private var code = 0
        private var value = ""
        private var charset: Charset = Charsets.UTF_8
        private val layers = HashMap<String, DxfLayer>()
        private val blocks = HashMap<String, DxfBlock>()
        private var unit = 0
        private var entities = 0
        private val drawing = DxfDrawing(layers, blocks)
        private var ended = false

        private fun pair(): Boolean {
            if (ended || !s.next()) return false
            val n = s.number(false)
            if (n.isNaN()) throw UnreadableException(tr(R.string.model_damaged_dxf))
            code = n.toInt()
            if (!s.next()) return false
            value = s.rest(charset)
            return true
        }

        fun read(): Drawing {
            var any = false
            while (pair()) if (code == 0 && value == "SECTION" && pair() && code == 2) {
                any = true
                when (value) {
                    "HEADER" -> header()
                    "TABLES" -> tables()
                    "BLOCKS" -> blocks()
                    "ENTITIES" -> list { drawing.draw(it) }
                }
            }
            if (!any) throw UnreadableException(tr(R.string.model_damaged_dxf))
            return drawing.finish(unit)
        }

        private fun header() {
            var name = ""
            while (pair() && !(code == 0 && value == "ENDSEC")) when {
                code == 9 -> name = value
                name == "\$INSUNITS" && code == 70 -> unit = value.toIntOrNull() ?: 0
                // dal 2007 il testo è UTF-8, prima quello di Windows
                name == "\$ACADVER" && code == 1 -> if (value < "AC1021") charset = Charset.forName("windows-1252")
            }
        }

        private fun tables() = list { e ->
            if (e.type == "LAYER") {
                val color = e.int(62, 7)
                layers[e.text(2).orEmpty()] = DxfLayer(if (e.has(420)) DxfColors.exact(e.int(420)) else DxfColors.of(Math.abs(color)), color < 0 || e.int(70) and 1 != 0)
            }
        }

        private fun blocks() {
            var block: DxfBlock? = null
            list { e ->
                when (e.type) {
                    "BLOCK" -> block = DxfBlock(e.number(10), e.number(20)).also { blocks[e.text(2).orEmpty()] = it }
                    "ENDBLK" -> block = null
                    else -> block?.entities?.add(e)
                }
            }
        }

        /** Gli elementi fino alla fine della sezione; i vertici e gli attributi vanno dentro l'elemento a cui appartengono. */
        private fun list(take: (DxfEntity) -> Unit) {
            var parent: DxfEntity? = null
            var e: DxfEntity? = null
            fun done() {
                val x = e ?: return
                if (++entities > MAX_ENTITIES) throw UnreadableException(tr(R.string.model_drawing_too_many))
                val p = parent
                when {
                    x.type == "SEQEND" -> {
                        p?.let(take)
                        parent = null
                    }
                    p != null && (x.type == "VERTEX" || x.type == "ATTRIB") -> p.inner += x
                    else -> {
                        p?.let(take)
                        parent = null
                        if (x.type == "POLYLINE" || x.type == "INSERT" && x.int(66) == 1) parent = x else take(x)
                    }
                }
            }
            while (true) {
                if (!pair()) {
                    // un file interrotto: si disegna quello che c'è
                    ended = true
                    drawing.cut = true
                    break
                }
                if (code == 0) {
                    done()
                    e = null
                    if (value == "ENDSEC") break
                    e = DxfEntity(value)
                } else e?.add(code, value)
            }
            if (ended) done()
            parent?.let(take)
        }
    }
}

/** I colori numerati di AutoCAD, schiariti quando sullo sfondo scuro non si vedrebbero. */
internal object DxfColors {
    private val FIRST = intArrayOf(0xe8eaed, 0xff5c5c, 0xffe45c, 0x5cff7a, 0x5cf4ff, 0x6f8dff, 0xff6fff, 0xe8eaed, 0x9a9a9a, 0xc8c8c8)

    fun of(index: Int): Int = when (index) {
        in 0..9 -> FIRST[index]
        in 10..249 -> {
            val hue = (index / 10 - 1) * 15 / 60.0
            val value = doubleArrayOf(1.0, 0.8, 0.68, 0.58, 0.5)[index % 10 / 2]
            val soft = if (index % 2 == 1) 0.5 else 0.12
            fun part(shift: Int) = Math.abs((hue + shift) % 6 - 3).minus(1).coerceIn(0.0, 1.0).let { ((soft + (1 - soft) * it) * value * 255).toInt() }
            (part(0) shl 16) or (part(4) shl 8) or part(2)
        }
        in 250..255 -> ((110 + (index - 250) * 26).coerceAtMost(235)) * 0x10101
        else -> FIRST[7]
    }

    fun exact(rgb: Int): Int {
        val r = rgb shr 16 and 255; val g = rgb shr 8 and 255; val b = rgb and 255
        val most = maxOf(r, g, b)
        if (most >= 110) return rgb and 0xffffff
        if (most < 40) return FIRST[7]
        return (r * 130 / most shl 16) or (g * 130 / most shl 8) or b * 130 / most
    }
}
