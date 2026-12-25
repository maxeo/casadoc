package net.maxeo.casadoc.view.odf

import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.odf.OdpStyles.Companion.property
import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode
import net.maxeo.casadoc.view.powerpoint.SlideColors
import net.maxeo.casadoc.view.powerpoint.chart.ChartColors
import net.maxeo.casadoc.view.powerpoint.chart.Charts

/** I grafici OpenDocument, riscritti come quelli di Office perché li disegni lo stesso codice. */
internal object OdpCharts {
    /** [documents] sono gli XML dell'oggetto, stili e contenuto; null se non è un grafico o è di un tipo che non si disegna. */
    fun svg(documents: List<XmlNode>, width: Double, height: Double): String? {
        val chart = documents.firstNotNullOfOrNull { d -> d.descendants().firstOrNull { it.name == "chart" && it["class"] != null } } ?: return null
        val names = OdpNames()
        for (d in documents) for (group in d.children) if (group.name in STYLES) group.children.forEach(names::add)
        val xml = Writer(chart, OdpStyles(names)).write() ?: return null
        return Charts.svg(Xml.parse(xml), width, height, Colors)
    }

    /** Qui i colori sono tutti scritti per esteso. */
    private object Colors : ChartColors {
        private val direct = SlideColors(null, null)
        private val series = listOf("#004586", "#ff420e", "#ffd320", "#579d1c", "#7e0021", "#83caff", "#314004", "#aecf00")

        override fun resolve(fill: XmlNode?): String? = fill?.let { direct.resolve(it) ?: direct.first(it) }

        override fun series(index: Int) = series[index.mod(series.size)]

        override val text = "#000000"
        override val font = null
    }

    private class Writer(private val chart: XmlNode, private val styles: OdpStyles) {
        private val out = StringBuilder()
        private val cells = cells(chart.child("table"))
        private val area = chart.child("plot-area")
        private val chartLook = look(area) + look(chart)

        private fun look(n: XmlNode?) = styles.chain("chart", n?.get("style-name"))

        fun write(): String? {
            val all = area?.children("series").orEmpty().take(MAX_SERIES)
            if (all.isEmpty() || cells.isEmpty()) return null
            out.append("<c:chartSpace xmlns:c=\"c\" xmlns:a=\"a\"><c:chart>")
            title(chart.child("title"))
            out.append("<c:plotArea>")
            // un tipo diverso, o l'asse di destra, è un gruppo a parte
            val groups = all.withIndex().groupBy { (_, s) -> (s["class"] ?: chart["class"]).orEmpty().substringAfter(':') to (s["attached-axis"] == "secondary-y") }
            var drawn = false
            for ((kind, series) in groups) if (group(kind.first, kind.second, series)) drawn = true
            if (!drawn) return null
            axes(groups.keys)
            out.append("</c:plotArea>")
            chart.child("legend")?.let { l ->
                val side = when (l["legend-position"]) {
                    "start" -> "l"
                    "top" -> "t"
                    "bottom" -> "b"
                    else -> "r"
                }
                out.append("<c:legend><c:legendPos val=\"$side\"/>").append(textStyle(look(l))).append("</c:legend>")
            }
            return out.append("</c:chart>").append(textStyle(look(chart))).append("</c:chartSpace>").toString()
        }

        private fun title(n: XmlNode?) {
            val text = n?.descendants()?.filter { it.name == "p" }?.joinToString("\n", transform = OdpText::plain)?.takeIf { it.isNotBlank() } ?: return
            out.append("<c:title><c:tx><c:rich><a:p><a:pPr>").append(run("defRPr", look(n))).append("</a:pPr><a:r><a:t>").append(Html.text(text)).append("</a:t></a:r></a:p></c:rich></c:tx></c:title>")
        }

        private fun flag(name: String) = chartLook.property(CHART, name) == "true"

        private fun group(kind: String, second: Boolean, series: List<IndexedValue<XmlNode>>): Boolean {
            val name = KINDS[kind] ?: return false
            out.append("<c:$name>")
            if (kind == "bar") out.append("<c:barDir val=\"${if (flag("vertical")) "bar" else "col"}\"/>")
            out.append("<c:grouping val=\"${if (flag("percentage")) "percentStacked" else if (flag("stacked")) "stacked" else if (kind == "bar") "clustered" else "standard"}\"/>")
            if (kind == "radar" || kind == "filled-radar") out.append("<c:radarStyle val=\"${if (kind == "radar") "marker" else "filled"}\"/>")
            if (kind == "scatter") out.append("<c:scatterStyle val=\"lineMarker\"/>")
            if (kind == "circle" || kind == "ring") out.append("<c:varyColors val=\"1\"/>")
            series.forEach { (i, s) -> series(i, s, kind) }
            val values = look(area?.children("axis")?.firstOrNull { it["dimension"] == "y" })
            if (kind == "bar") out.append("<c:gapWidth val=\"${values.property(CHART, "gap-width")?.toDoubleOrNull() ?: 100.0}\"/><c:overlap val=\"${if (flag("stacked") || flag("percentage")) 100.0 else values.property(CHART, "overlap")?.toDoubleOrNull() ?: 0.0}\"/>")
            if (kind == "ring") out.append("<c:holeSize val=\"50\"/>")
            out.append(if (second) "<c:axId val=\"3\"/><c:axId val=\"4\"/>" else "<c:axId val=\"1\"/><c:axId val=\"2\"/>")
            out.append("</c:$name>")
            return true
        }

        private fun series(index: Int, s: XmlNode, kind: String) {
            val look = look(s)
            out.append("<c:ser><c:idx val=\"$index\"/><c:order val=\"$index\"/>")
            range(s["label-cell-address"]).firstOrNull()?.let { out.append("<c:tx><c:v>").append(Html.text(it.text)).append("</c:v></c:tx>") }
            val scatter = kind == "scatter" || kind == "bubble"
            out.append(paint(look, kind == "line" || kind == "scatter" || kind == "radar", scatter && look.ifEmpty { chartLook }.property(CHART, "lines") == "false"))
            if (kind == "line" || kind == "scatter" || kind == "radar") {
                val symbols = (look + chartLook).property(CHART, "symbol-type")
                out.append("<c:marker><c:symbol val=\"${if (symbols == null || symbols == "none") "none" else "auto"}\"/></c:marker>")
            }
            var point = 0
            for (p in s.children("data-point")) {
                val count = (p.long("repeated") ?: 1).coerceIn(1, MAX_CELLS.toLong()).toInt()
                val own = look(p)
                if (own.isNotEmpty()) for (i in point until minOf(point + count, MAX_POINTS)) out.append("<c:dPt><c:idx val=\"$i\"/>").append(paint(own, false, false)).append("</c:dPt>")
                point = minOf(point + count, MAX_POINTS)
            }
            labels(look + chartLook)
            val values = range(s["values-cell-range-address"])
            if (scatter) {
                // le x stanno nel dominio della serie, o in quello della prima; nelle bolle prima viene la y
                val domains = s.children("domain").ifEmpty { area!!.children("series").first().children("domain") }.map { range(it["cell-range-address"]) }
                numbers("xVal", domains.lastOrNull().orEmpty())
                numbers("yVal", if (kind == "bubble") domains.firstOrNull().orEmpty() else values)
                if (kind == "bubble") numbers("bubbleSize", values)
            } else {
                val categories = area?.children("axis").orEmpty().firstNotNullOfOrNull { it.child("categories") }?.let { range(it["cell-range-address"]) }.orEmpty()
                if (categories.isNotEmpty()) {
                    out.append("<c:cat><c:strLit><c:ptCount val=\"${categories.size}\"/>")
                    categories.forEachIndexed { i, c -> out.append("<c:pt idx=\"$i\"><c:v>").append(Html.text(c.text)).append("</c:v></c:pt>") }
                    out.append("</c:strLit></c:cat>")
                }
                numbers("val", values)
            }
            out.append("</c:ser>")
        }

        private fun numbers(name: String, values: List<Cell>) {
            out.append("<c:$name><c:numLit><c:ptCount val=\"${values.size}\"/>")
            values.forEachIndexed { i, c -> c.number?.let { out.append("<c:pt idx=\"$i\"><c:v>$it</c:v></c:pt>") } }
            out.append("</c:numLit></c:$name>")
        }

        private fun labels(look: List<XmlNode>) {
            val number = look.property(CHART, "data-label-number") ?: "none"
            val text = look.property(CHART, "data-label-text") == "true"
            if (number == "none" && !text) return
            out.append("<c:dLbls><c:showVal val=\"${if (number.startsWith("value")) 1 else 0}\"/><c:showPercent val=\"${if (number.endsWith("percentage")) 1 else 0}\"/><c:showCatName val=\"${if (text) 1 else 0}\"/></c:dLbls>")
        }

        private fun axes(groups: Set<Pair<String, Boolean>>) {
            if (groups.all { it.first == "circle" || it.first == "ring" }) return
            val xy = groups.any { it.first == "scatter" || it.first == "bubble" }
            val lying = flag("vertical")
            val all = area?.children("axis").orEmpty()
            val x = all.firstOrNull { it["dimension"] == "x" }
            val y = all.filter { it["dimension"] == "y" }
            axis(if (xy) "valAx" else "catAx", 1, 2, if (lying) "l" else "b", x, false)
            axis("valAx", 2, 1, if (lying) "b" else "l", y.firstOrNull { it["name"] != "secondary-y" }, false)
            if (groups.none { it.second }) return
            axis(if (xy) "valAx" else "catAx", 3, 4, if (lying) "l" else "b", x, true)
            axis("valAx", 4, 3, if (lying) "t" else "r", y.firstOrNull { it["name"] == "secondary-y" }, false)
        }

        private fun axis(name: String, id: Int, other: Int, side: String, n: XmlNode?, hidden: Boolean) {
            val look = look(n)
            fun own(attribute: String) = look.property(CHART, attribute)
            out.append("<c:$name><c:axId val=\"$id\"/><c:scaling><c:orientation val=\"${if (own("reverse-direction") == "true") "maxMin" else "minMax"}\"/>")
            own("maximum")?.toDoubleOrNull()?.let { out.append("<c:max val=\"$it\"/>") }
            own("minimum")?.toDoubleOrNull()?.let { out.append("<c:min val=\"$it\"/>") }
            out.append("</c:scaling><c:delete val=\"${if (hidden || n == null || own("visible") == "false") 1 else 0}\"/><c:axPos val=\"$side\"/>")
            n?.children("grid")?.firstOrNull { it["class"] != "minor" }?.let { out.append("<c:majorGridlines>").append(paint(look(it), true, false)).append("</c:majorGridlines>") }
            title(n?.child("title"))
            out.append("<c:tickLblPos val=\"${if (own("display-label") == "false") "none" else "nextTo"}\"/>").append(paint(look, true, false)).append(textStyle(look))
            own("interval-major")?.toDoubleOrNull()?.takeIf { it > 0 }?.let { out.append("<c:majorUnit val=\"$it\"/>") }
            out.append("<c:crossAx val=\"$other\"/></c:$name>")
        }

        /** Riempimento e tratto; di una linea ([onlyLine]) conta solo il tratto. */
        private fun paint(look: List<XmlNode>, onlyLine: Boolean, noLine: Boolean): String {
            fun own(attribute: String) = look.property("graphic-properties", attribute)
            val fill = when {
                onlyLine -> ""
                own("fill") == "none" -> "<a:noFill/>"
                own("fill-color") != null -> solid(own("fill-color"))
                else -> ""
            }
            val width = OdfUnits.px(own("stroke-width"))?.let { " w=\"${Math.round(maxOf(1.0, it) * 9525)}\"" }.orEmpty()
            val line = when {
                noLine || own("stroke") == "none" -> "<a:ln><a:noFill/></a:ln>"
                own("stroke-color") != null -> "<a:ln$width>${solid(own("stroke-color"))}</a:ln>"
                else -> ""
            }
            return if (fill.isEmpty() && line.isEmpty()) "" else "<c:spPr>$fill$line</c:spPr>"
        }

        private fun solid(color: String?) = OdfUnits.color(color)?.let { "<a:solidFill><a:srgbClr val=\"${it.drop(1)}\"/></a:solidFill>" }.orEmpty()

        private fun textStyle(look: List<XmlNode>) = run("defRPr", look).let { if (it == "<a:defRPr></a:defRPr>") "" else "<c:txPr><a:p><a:pPr>$it</a:pPr></a:p></c:txPr>" }

        private fun run(name: String, look: List<XmlNode>): String {
            fun own(attribute: String) = look.property("text-properties", attribute)
            val size = OdfUnits.pt(own("font-size"))?.let { " sz=\"${Math.round(it * 100)}\"" }.orEmpty()
            val bold = own("font-weight")?.let { " b=\"${if (it == "bold") 1 else 0}\"" }.orEmpty()
            val font = (own("font-family") ?: own("font-name")?.let(styles::font))?.let { "<a:latin typeface=\"${Html.attribute(OdpNames.clean(it))}\"/>" }.orEmpty()
            return "<a:$name$size$bold>${solid(own("color"))}$font</a:$name>"
        }

        // ------------------------------------------------------------ dati

        private class Cell(val text: String, val number: Double?)

        /** La tabella coi dati, che il grafico porta con sé. */
        private fun cells(table: XmlNode?): List<List<Cell>> {
            var left = MAX_CELLS
            return if (table == null) emptyList() else OdpTables.inside(table, "table-row").takeWhile { left > 0 }.map { row ->
                val line = ArrayList<Cell>()
                val cells = row.children.flatMap { if (it.name == "table-header-columns" || it.name == "table-columns") it.children else listOf(it) }
                for (c in cells) {
                    if (c.name != "table-cell" && c.name != "covered-table-cell") continue
                    val number = (c["value"] ?: c["boolean-value"])?.toDoubleOrNull()?.takeIf { it.isFinite() }
                    val cell = Cell(c.children("p").joinToString(" ", transform = OdpText::plain).ifEmpty { number?.let(Html::number).orEmpty() }, number)
                    for (i in 0 until (c.long("number-columns-repeated") ?: 1).coerceIn(1, 1000)) if (left-- > 0) line += cell
                }
                line
            }
        }

        /** Le celle di un intervallo (`local-table.$B$2:.$B$4`), riga per riga. */
        private fun range(address: String?): List<Cell> {
            val ends = address?.split(':')?.map { CELL.matchEntire(it.substringAfterLast('.')) ?: return emptyList() } ?: return emptyList()
            fun column(m: MatchResult) = m.groupValues[1].fold(0) { n, c -> n * 26 + (c - 'A' + 1) } - 1
            fun row(m: MatchResult) = m.groupValues[2].toInt() - 1
            val columns = column(ends.first())..column(ends.last())
            val out = ArrayList<Cell>()
            for (r in row(ends.first())..minOf(row(ends.last()), cells.size - 1)) for (c in columns) {
                if (out.size >= MAX_POINTS) return out
                out += cells.getOrNull(r)?.getOrNull(c) ?: Cell("", null)
            }
            return out
        }
    }

    private const val CHART = "chart-properties"
    private const val MAX_SERIES = 60
    private const val MAX_POINTS = 5000
    private const val MAX_CELLS = 100_000
    private val STYLES = setOf("styles", "automatic-styles", "font-face-decls")
    private val CELL = Regex("\\$?([A-Z]{1,3})\\$?([0-9]{1,7})")
    private val KINDS = mapOf(
        "bar" to "barChart", "line" to "lineChart", "area" to "areaChart", "circle" to "pieChart", "ring" to "doughnutChart",
        "scatter" to "scatterChart", "bubble" to "bubbleChart", "radar" to "radarChart", "filled-radar" to "radarChart",
    )
}
