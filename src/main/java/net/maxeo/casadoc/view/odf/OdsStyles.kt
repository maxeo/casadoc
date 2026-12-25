package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.sheet.CellStyle
import net.maxeo.casadoc.view.sheet.format.NumberFormat
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream

/** Che cosa contiene una cella: decide il formato, se lo stile non lo dice. */
internal enum class OdsKind {
    OTHER, PERCENT, CURRENCY, DATE, DATE_TIME, TIME;

    val format: String
        get() = when (this) {
            OTHER -> CellStyle.GENERAL
            PERCENT -> "0.00%"
            CURRENCY -> "#,##0.00"
            DATE -> NumberFormat.shortDate
            DATE_TIME -> NumberFormat.shortMoment
            TIME -> "[h]:mm:ss"
        }
}

/** Gli stili di un foglio OpenDocument, da `styles.xml` e dall'inizio di `content.xml`: vale l'ultimo letto. */
internal class OdsStyles {
    private val cellStyles = HashMap<String, XmlNode>()
    private var usual: XmlNode? = null
    private val numbers = HashMap<String, XmlNode>()
    private val formats = OdsFormats(numbers)
    private val widths = HashMap<String, Double>()
    private val heights = HashMap<String, Double>()
    private val hidden = HashSet<String>()

    /** Gli aspetti già usati: una cella li richiama col numero dato da [cell]. */
    val cells = arrayListOf(CellStyle.DEFAULT)
    private val indexes = HashMap<Pair<String?, OdsKind>, Int>()

    /** Aggiunge gli stili di un file, leggendolo solo fin dove cominciano i fogli. */
    fun read(input: InputStream) {
        try {
            input.use { Xml.read(it, Collector()) }
        } catch (_: Enough) {
        }
    }

    /** In pixel; null se lo stile non lo dice. */
    fun width(name: String?) = widths[name]

    fun height(name: String?) = heights[name]

    fun isHidden(table: String?) = table in hidden

    fun cell(name: String?, kind: OdsKind): Int = indexes.getOrPut(name to kind) {
        val style = resolve(name, kind)
        // i numeri degli stili stanno in due byte
        if (cells.size >= 65_000) 0 else cells.size.also { cells += style }
    }

    private fun resolve(name: String?, kind: OdsKind): CellStyle {
        val chain = ArrayList<XmlNode>()
        var at = cellStyles[name ?: "Default"]
        while (at != null && chain.size < 20 && at !in chain) {
            chain += at
            at = cellStyles[at["parent-style-name"]]
        }
        usual?.let(chain::add)
        // di ogni proprietà vale la prima trovata risalendo
        fun property(group: String, attribute: String) = chain.firstNotNullOfOrNull { it.child(group)?.get(attribute) }
        fun text(attribute: String) = property("text-properties", attribute)
        fun box(attribute: String) = property("table-cell-properties", attribute)
        fun border(side: String): String? {
            for (s in chain) s.child("table-cell-properties")?.let { p -> (p["border-$side"] ?: p["border"])?.let { return border(css = it) } }
            return null
        }

        val format = formats.code(chain.firstNotNullOfOrNull { it["data-style-name"] })
        return CellStyle(
            numberFormat = if (format == CellStyle.GENERAL) kind.format else format,
            bold = text("font-weight").let { it == "bold" || (it?.toIntOrNull() ?: 0) >= 600 },
            italic = text("font-style").let { it == "italic" || it == "oblique" },
            underline = (text("text-underline-style") ?: "none") != "none",
            strike = (text("text-line-through-style") ?: "none") != "none",
            fontSize = text("font-size")?.takeIf { it.endsWith("pt") }?.dropLast(2)?.toDoubleOrNull()?.takeIf { it in 1.0..400.0 && it != USUAL_SIZE },
            fontColor = color(text("color")),
            fillColor = color(box("background-color")),
            // da solo l'allineamento non vale: può venire dal tipo del contenuto
            horizontalAlign = if (box("text-align-source") == "value-type") null else when (property("paragraph-properties", "text-align")) {
                "start", "left" -> "left"
                "center" -> "center"
                "end", "right" -> "right"
                "justify" -> "justify"
                else -> null
            },
            verticalAlign = when (box("vertical-align")) {
                "top" -> "top"
                "middle" -> "middle"
                else -> "bottom"
            },
            wrap = box("wrap-option") == "wrap",
            indent = pixels(property("paragraph-properties", "margin-left"))?.let { Math.round(it / INDENT).toInt().coerceIn(0, 50) } ?: 0,
            borderLeft = border("left"),
            borderRight = border("right"),
            borderTop = border("top"),
            borderBottom = border("bottom"),
        )
    }

    private fun add(style: XmlNode) {
        val name = style["name"]
        when (style.name) {
            "style" -> if (name != null) when (style["family"]) {
                "table-cell" -> cellStyles[name] = style
                "table-column" -> pixels(style.child("table-column-properties")?.get("column-width"))?.let { widths[name] = it }
                "table-row" -> pixels(style.child("table-row-properties")?.get("row-height"))?.let { heights[name] = it }
                "table" -> if (style.child("table-properties")?.get("display") == "false") hidden += name
            }
            "default-style" -> if (style["family"] == "table-cell") usual = style
            "number-style", "currency-style", "percentage-style", "date-style", "time-style", "boolean-style", "text-style" -> if (name != null) numbers[name] = style
        }
    }

    /** Tiene in memoria uno stile alla volta. */
    private inner class Collector : DefaultHandler() {
        private var inside = false
        private val open = ArrayList<XmlNode>()
        private val text = StringBuilder()

        override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
            if (localName == "body") throw Enough
            if (localName == "styles" || localName == "automatic-styles") inside = true
            else if (inside && open.size < 10) {
                open += XmlNode(localName, Array(a.length * 2) { if (it % 2 == 0) Xml.attributeName(a, it / 2) else a.getValue(it / 2) })
                text.setLength(0)
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (open.isNotEmpty()) text.append(ch, start, length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            if (localName == "styles" || localName == "automatic-styles") inside = false
            val node = open.lastOrNull()?.takeIf { it.name == localName } ?: return
            open.removeAt(open.size - 1)
            if (node.children.isEmpty()) node.text = text.toString()
            text.setLength(0)
            val parent = open.lastOrNull()
            if (parent == null) add(node) else parent.children += node
        }
    }

    /** Ferma la lettura di un XML quando si è trovato quello che serviva. */
    object Enough : RuntimeException(null, null, false, false) {
        private fun readResolve(): Any = Enough
    }

    companion object {
        private const val USUAL_SIZE = 11.0

        /** Un gradino di rientro: 10 punti. */
        private const val INDENT = 10 * 96.0 / 72
        private val COLOR = Regex("#[0-9a-fA-F]{6}")
        private val LENGTH = Regex("(-?[0-9.]+)(cm|mm|in|pt|pc|px)")

        private fun color(value: String?) = value?.takeIf(COLOR::matches)

        fun pixels(length: String?): Double? {
            val (number, unit) = LENGTH.matchEntire(length ?: return null)?.destructured ?: return null
            return number.toDoubleOrNull()?.times(
                when (unit) {
                    "cm" -> 96 / 2.54
                    "mm" -> 96 / 25.4
                    "in" -> 96.0
                    "pt" -> 96.0 / 72
                    "pc" -> 16.0
                    else -> 1.0
                }
            )?.takeIf { it in 0.0..100_000.0 }
        }

        /** `0.06pt solid #000000` come lo vuole [CellStyle]. */
        private fun border(css: String): String? {
            val parts = css.trim().split(Regex("\\s+"))
            val line = parts.firstOrNull { it in LINES } ?: return null
            val width = parts.firstNotNullOfOrNull(::pixels) ?: 1.0
            val size = Math.round(width).toInt().coerceIn(1, 4)
            return "${if (line.startsWith("double")) maxOf(3, size) else size}px ${LINES[line]} ${parts.firstNotNullOfOrNull(::color) ?: "#000000"}"
        }

        private val LINES = mapOf(
            "solid" to "solid", "double" to "double", "double-thin" to "double", "dotted" to "dotted", "dashed" to "dashed", "fine-dashed" to "dashed", "dash-dot" to "dashed",
            "dash-dot-dot" to "dashed", "groove" to "solid", "ridge" to "solid", "inset" to "solid", "outset" to "solid",
        )
    }
}
