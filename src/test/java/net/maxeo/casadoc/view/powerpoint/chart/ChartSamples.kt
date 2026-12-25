package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.Xml
import net.maxeo.casadoc.view.ooxml.XmlNode

/** Grafici inventati, scritti come li scrive Office. */
internal object ChartSamples {
    val months = listOf("Gen", "Feb", "Mar", "Apr")

    val colors = object : ChartColors {
        private val accents = listOf("#4472c4", "#ed7d31", "#a5a5a5", "#ffc000", "#5b9bd5", "#70ad47")
        override fun resolve(fill: XmlNode?): String? = fill?.let { f -> f["val"]?.takeIf { f.name == "srgbClr" }?.let { "#$it" } ?: f.children.firstNotNullOfOrNull { resolve(it) } }
        override fun series(index: Int) = accents[index % accents.size]
        override val text = "#595959"
        override val font = "Calibri"
    }

    fun svg(xml: String, width: Double = 480.0, height: Double = 300.0): String? = Charts.svg(Xml.parse(xml), width, height, colors)

    fun fill(color: String) = """<a:solidFill><a:srgbClr val="$color"/></a:solidFill>"""

    private fun strings(values: List<String>) = """<c:strCache><c:ptCount val="${values.size}"/>${values.mapIndexed { i, v -> """<c:pt idx="$i"><c:v>$v</c:v></c:pt>""" }.joinToString("")}</c:strCache>"""

    private fun numbers(values: List<Double?>, format: String) =
        """<c:numRef><c:numCache><c:formatCode>$format</c:formatCode><c:ptCount val="${values.size}"/>${values.mapIndexed { i, v -> if (v == null) "" else """<c:pt idx="$i"><c:v>$v</c:v></c:pt>""" }.joinToString("")}</c:numCache></c:numRef>"""

    /** Una serie con categorie; [extra] va prima dei dati (colori, simboli, etichette…). */
    fun series(index: Int, name: String, vararg values: Double?, extra: String = "", categories: List<String> = months.take(values.size), format: String = "General") =
        """<c:ser><c:idx val="$index"/><c:order val="$index"/><c:tx><c:strRef>${strings(listOf(name))}</c:strRef></c:tx>$extra<c:cat><c:strRef>${strings(categories)}</c:strRef></c:cat><c:val>${numbers(values.toList(), format)}</c:val></c:ser>"""

    fun points(index: Int, name: String, vararg points: Pair<Double, Double>, sizes: List<Double>? = null, extra: String = "") =
        """<c:ser><c:idx val="$index"/><c:order val="$index"/><c:tx><c:strRef>${strings(listOf(name))}</c:strRef></c:tx>$extra<c:xVal>${numbers(points.map { it.first }, "General")}</c:xVal><c:yVal>${numbers(points.map { it.second }, "General")}</c:yVal>${sizes?.let { "<c:bubbleSize>${numbers(it, "General")}</c:bubbleSize>" } ?: ""}</c:ser>"""

    fun plot(type: String, options: String, vararg series: String, after: String = "", axes: String = """<c:axId val="1"/><c:axId val="2"/>""") = "<c:$type>$options${series.joinToString("")}$after$axes</c:$type>"

    fun axis(type: String, id: Int, position: String, extra: String = "", title: String? = null, scaling: String = "") =
        """<c:$type><c:axId val="$id"/><c:scaling>$scaling</c:scaling><c:axPos val="$position"/>${title?.let(::title) ?: ""}$extra</c:$type>"""

    const val GRID = "<c:majorGridlines/>"
    val standardAxes = axis("catAx", 1, "b") + axis("valAx", 2, "l", GRID)
    val pointAxes = axis("valAx", 1, "b", GRID) + axis("valAx", 2, "l", GRID)

    private fun title(text: String) = "<c:title><c:tx><c:rich><a:p><a:r><a:t>$text</a:t></a:r></a:p></c:rich></c:tx></c:title>"

    fun chart(plots: String, axes: String = standardAxes, title: String? = null, legend: String? = "b") =
        """<c:chartSpace xmlns:c="http://schemas.openxmlformats.org/drawingml/2006/chart" xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main"><c:chart>${title?.let(::title) ?: ""}<c:plotArea>$plots$axes</c:plotArea>${legend?.let { """<c:legend><c:legendPos val="$it"/></c:legend>""" } ?: ""}</c:chart><c:spPr>${fill("FFFFFF")}</c:spPr></c:chartSpace>"""

    fun labels(vararg shown: String, extra: String = "") = "<c:dLbls>$extra${shown.joinToString("") { """<c:$it val="1"/>""" }}</c:dLbls>"

    fun grouping(kind: String) = """<c:grouping val="$kind"/>"""

    private val trend = """<c:trendline><c:trendlineType val="linear"/><c:forward val="0.5"/><c:dispRSqr val="1"/><c:dispEq val="1"/></c:trendline>"""
    private val noLine = "<c:spPr><a:ln><a:noFill/></a:ln></c:spPr>"

    /** Un grafico per tipo, con le opzioni che contano. */
    val all: Map<String, String> = linkedMapOf(
        "Barre affiancate" to chart(plot("barChart", "", series(0, "Ricavi", 120.0, 150.0, 90.0, 180.0), series(1, "Costi", 80.0, 95.0, 70.0, 110.0), after = labels("showVal")), title = "Barre affiancate"),
        "Barre in pila" to chart(plot("barChart", grouping("stacked"), series(0, "Nord", 30.0, 40.0, 20.0, 50.0), series(1, "Sud", 20.0, 25.0, 35.0, 15.0), series(2, "Est", 10.0, -15.0, 15.0, 25.0)), title = "Barre in pila", legend = "r"),
        "Barre al 100%" to chart(plot("barChart", grouping("percentStacked"), series(0, "A", 30.0, 40.0, 20.0, 50.0), series(1, "B", 20.0, 25.0, 35.0, 15.0), after = labels("showVal")), title = "Barre al 100%"),
        "Barre coricate" to chart(plot("barChart", """<c:barDir val="bar"/>""", series(0, "Voti", 12.0, 48.0, 31.0, -7.0), after = labels("showVal")), axis("catAx", 1, "l", title = "Mese") + axis("valAx", 2, "b", GRID, "Voti"), "Barre coricate", null),
        "Linee e tendenza" to chart(plot("lineChart", "", series(0, "2025", 3.0, 5.0, 4.0, 8.0, extra = trend), series(1, "2026", 4.0, null, 9.0, 7.0)), title = "Linee e tendenza"),
        "Aree in pila" to chart(plot("areaChart", grouping("stacked"), series(0, "A", 3.0, 5.0, 4.0, 8.0), series(1, "B", 4.0, 6.0, 9.0, 7.0)), axis("catAx", 1, "b") + axis("valAx", 2, "l", GRID + """<c:crossBetween val="midCat"/>"""), "Aree in pila"),
        "Asse secondario" to chart(
            plot("barChart", "", series(0, "Vendite", 1200.0, 1500.0, 900.0, 1800.0)) + plot("lineChart", "", series(1, "Margine", 0.12, 0.18, 0.09, 0.21, format = "0%"), axes = """<c:axId val="3"/><c:axId val="4"/>"""),
            axis("catAx", 1, "b") + axis("valAx", 2, "l", GRID, "Euro") + axis("catAx", 3, "b", """<c:delete val="1"/>""") + axis("valAx", 4, "r", title = "Margine"), "Asse secondario",
        ),
        "Torta" to chart(plot("pieChart", """<c:varyColors val="1"/>""", series(0, "Quote", 50.0, 30.0, 15.0, 5.0, extra = labels("showPercent"))), "", "Torta", "r"),
        "Ciambella" to chart(plot("doughnutChart", """<c:varyColors val="1"/>""", series(0, "2025", 50.0, 30.0, 15.0, 5.0), series(1, "2026", 25.0, 25.0, 40.0, 10.0), after = """<c:holeSize val="40"/>"""), "", "Ciambella"),
        "Dispersione" to chart(plot("scatterChart", """<c:scatterStyle val="lineMarker"/>""", points(0, "Linea", 1.0 to 2.0, 2.0 to 5.0, 4.0 to 4.0, 7.0 to 9.0, extra = "<c:smooth/>"), points(1, "Punti", 1.5 to 1.0, 3.0 to 3.2, 5.0 to 4.6, 6.0 to 6.5, extra = noLine + trend)), axis("valAx", 1, "b", GRID, "Ore") + axis("valAx", 2, "l", GRID, "Pezzi"), "Dispersione"),
        "Bolle" to chart(plot("bubbleChart", "", points(0, "Nord", 1.0 to 20.0, 3.0 to 45.0, 5.0 to 30.0, sizes = listOf(5.0, 20.0, 10.0)), points(1, "Sud", 2.0 to 35.0, 4.0 to 15.0, sizes = listOf(8.0, 3.0)), after = labels("showBubbleSize", extra = """<c:dLblPos val="ctr"/>""")), pointAxes, "Bolle"),
        "Radar" to chart(plot("radarChart", """<c:radarStyle val="marker"/>""", series(0, "Rossi", 4.0, 3.0, 5.0, 2.0, 4.0, categories = listOf("Velocità", "Forza", "Tecnica", "Resistenza", "Testa")), series(1, "Verdi", 2.0, 5.0, 3.0, 4.0, 3.0)), title = "Radar"),
        "Radar pieno" to chart(plot("radarChart", """<c:radarStyle val="filled"/>""", series(0, "Rossi", 4.0, 3.0, 5.0, 2.0), series(1, "Verdi", 2.0, 5.0, 3.0, 4.0)), title = "Radar pieno", legend = "r"),
    )
}
