package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.ooxml.XmlNode

/** Da un `chartSpace` al modello. I tipi che non si sanno disegnare si saltano; se non resta niente il grafico è null. */
internal class ChartReader(colors: ChartColors) {
    private val styles = ChartStyles(colors)
    private lateinit var data: ChartData
    private var seriesCount = 0
    private var tooManySeries = false

    fun read(chartSpace: XmlNode): Chart? {
        val chart = chartSpace.child("chart") ?: return null
        val area = chart.child("plotArea") ?: return null
        val date1904 = chartSpace.flag("date1904") ?: false
        data = ChartData(date1904)
        val axes = area.children.filter { it.name in AXES }.map(::axis)
        val plots = area.children.mapNotNull { plot(it, axes) }
        if (plots.isEmpty()) return null

        val properties = chartSpace.child("spPr")
        val layout = area.path("layout", "manualLayout")
        return Chart(
            plots = plots,
            axes = axes,
            title = title(chart.child("title"), plots.flatMap { it.series }.singleOrNull()?.name),
            legend = legend(chart.child("legend")),
            background = styles.fill(properties)?.takeIf { it != NONE },
            border = styles.line(properties?.child("ln"), false),
            text = styles.text(chartSpace.child("txPr")),
            plotBackground = styles.fill(area.child("spPr"))?.takeIf { it != NONE },
            plotLayout = layout?.let { Box(it.fraction("x") ?: return@let null, it.fraction("y") ?: return@let null, it.fraction("w") ?: return@let null, it.fraction("h") ?: return@let null) },
            innerLayout = layout.value("layoutTarget") == "inner",
            date1904 = date1904,
            truncated = data.truncated || tooManySeries,
        )
    }

    private fun plot(node: XmlNode, axes: List<ChartAxis>): ChartPlot? {
        val kind = KINDS[node.name.replace("3D", "")] ?: return null
        val ids = node.children("axId").mapNotNull { it["val"] }
        val nodes = node.children("ser").sortedBy { it.number("order") ?: 0.0 }.take(MAX_SERIES - seriesCount)
        if (nodes.size < node.children("ser").size) tooManySeries = true
        if (nodes.isEmpty()) return null
        val categoryFormat = axes.firstOrNull { it.id in ids && !it.numeric }?.format
        val series = nodes.map { series(it, kind, categoryFormat) }
        return ChartPlot(
            kind = kind,
            series = series,
            axisIds = ids,
            labels = labels(node.child("dLbls")),
            grouping = when (node.value("grouping")) {
                "stacked" -> Grouping.STACKED
                "percentStacked" -> Grouping.PERCENT
                else -> Grouping.STANDARD
            },
            horizontal = node.value("barDir") == "bar",
            gapWidth = (node.number("gapWidth") ?: 150.0).coerceIn(0.0, 500.0),
            overlap = (node.number("overlap") ?: 0.0).coerceIn(-100.0, 100.0),
            // con più serie Office colora per serie anche se il file dice il contrario
            varyColors = (node.flag("varyColors") ?: kind.round) && (kind.round || series.size == 1),
            firstAngle = (node.number("firstSliceAng") ?: 0.0) % 360,
            hole = (node.number("holeSize") ?: 50.0).coerceIn(10.0, 90.0),
            markers = node.flag("marker") ?: true,
            style = node.value("scatterStyle") ?: node.value("radarStyle") ?: "",
            bubbleScale = (node.number("bubbleScale") ?: 100.0).coerceIn(0.0, 300.0),
            bubbleByWidth = node.value("sizeRepresents") == "w",
        )
    }

    private fun series(node: XmlNode, kind: ChartKind, categoryFormat: String?): ChartSeries {
        val order = seriesCount++
        val values = node.child(if (kind.xy) "yVal" else "val")
        val properties = node.child("spPr")
        val ln = properties?.child("ln")
        val x = if (kind.xy) data.numbers(node.child("xVal")) else emptyList()
        return ChartSeries(
            index = node.number("idx")?.toInt()?.coerceAtLeast(0) ?: order,
            name = data.single(node.child("tx")),
            categories = if (kind.xy) emptyList() else data.texts(node.child("cat"), categoryFormat).map { it.orEmpty() },
            values = data.numbers(values),
            // le x scritte a parole valgono 1, 2, 3…
            xValues = if (x.all { it == null }) emptyList() else x,
            sizes = if (kind == ChartKind.BUBBLE) data.numbers(node.child("bubbleSize")) else emptyList(),
            format = data.format(values),
            fill = styles.fill(properties),
            line = styles.line(ln, true),
            noLine = ln?.child("noFill") != null,
            smooth = node.flag("smooth") ?: false,
            marker = styles.marker(node.child("marker")),
            labels = labels(node.child("dLbls"), node),
            points = node.children("dPt").mapNotNull { p ->
                val index = p.number("idx")?.toInt() ?: return@mapNotNull null
                val own = p.child("spPr")
                index to ChartPoint(styles.fill(own), styles.line(own?.child("ln"), true), styles.marker(p.child("marker")))
            }.toMap(),
            trends = node.children("trendline").filter { it.value("trendlineType") == "linear" }.map(::trend),
        )
    }

    private fun trend(node: XmlNode) = ChartTrend(
        name = node.child("name")?.text?.takeIf { it.isNotBlank() },
        line = styles.line(node.path("spPr", "ln"), true),
        forward = (node.number("forward") ?: 0.0).coerceAtLeast(0.0),
        backward = (node.number("backward") ?: 0.0).coerceAtLeast(0.0),
        intercept = node.number("intercept"),
        equation = node.flag("dispEq") ?: false,
        rSquared = node.flag("dispRSqr") ?: false,
    )

    private fun labels(node: XmlNode?, series: XmlNode? = null): ChartLabels? {
        if (node == null) return null
        // «valore dalle celle»: i testi stanno in un'estensione della serie
        val cells by lazy(LazyThreadSafetyMode.NONE) {
            series?.child("extLst")?.descendants()?.firstOrNull { it.name == "dlblRangeCache" }?.children("pt").orEmpty().associate { it.long("idx") to it.child("v")?.text.orEmpty() }
        }
        val points = HashMap<Int, ChartLabels>()
        for (d in node.children("dLbl")) {
            val index = d.number("idx")?.toInt() ?: continue
            val rich = d.path("tx", "rich")
            val custom = rich?.let(::labelParts).orEmpty().map { if (it.field == "CELLRANGE") LabelPart(null, cells[index.toLong()] ?: "") else it }
            points[index] = labelsOf(d, node, custom, rich, emptyMap())
        }
        return labelsOf(node, null, emptyList(), null, points)
    }

    /** Le etichette di [node]; quello che un punto non dice vale come per la serie ([parent]). */
    private fun labelsOf(node: XmlNode, parent: XmlNode?, custom: List<LabelPart>, rich: XmlNode?, points: Map<Int, ChartLabels>): ChartLabels {
        val deleted = node.flag("delete") == true
        fun shows(name: String) = !deleted && (node.flag(name) ?: parent.flag(name) ?: false)
        val format = node.child("numFmt") ?: parent?.child("numFmt")
        return ChartLabels(
            value = shows("showVal"),
            category = shows("showCatName"),
            series = shows("showSerName"),
            percent = shows("showPercent"),
            size = shows("showBubbleSize"),
            position = node.value("dLblPos") ?: parent.value("dLblPos"),
            separator = (node.child("separator") ?: parent?.child("separator"))?.text ?: ", ",
            format = format.ownFormat(),
            style = rich?.let(styles::rich) ?: styles.text(node.child("txPr") ?: parent?.child("txPr")),
            custom = if (deleted) emptyList() else custom,
            points = points,
        )
    }

    private fun labelParts(rich: XmlNode): List<LabelPart> {
        val parts = ArrayList<LabelPart>()
        rich.children("p").forEachIndexed { i, p ->
            if (i > 0) parts += LabelPart(null, "\n")
            for (c in p.children) when (c.name) {
                "r" -> parts += LabelPart(null, c.child("t")?.text.orEmpty())
                "fld" -> parts += LabelPart(c["type"], c.child("t")?.text.orEmpty())
                "br" -> parts += LabelPart(null, "\n")
            }
        }
        return if (parts.all { it.field == null && it.text.isBlank() }) emptyList() else parts
    }

    private fun axis(node: XmlNode): ChartAxis {
        val scaling = node.child("scaling")
        val numeric = node.name == "valAx"
        val ln = node.path("spPr", "ln")
        val grid = node.child("majorGridlines")
        return ChartAxis(
            id = node.value("axId").orEmpty(),
            numeric = numeric,
            position = node.value("axPos") ?: "b",
            deleted = node.flag("delete") ?: false,
            min = scaling.number("min"),
            max = scaling.number("max"),
            majorUnit = node.number("majorUnit"),
            reversed = scaling.value("orientation") == "maxMin",
            format = node.child("numFmt").ownFormat(),
            between = node.value("crossBetween") != "midCat",
            hideLabels = node.value("tickLblPos") == "none",
            grid = grid?.let { g ->
                val own = g.path("spPr", "ln")
                if (own?.child("noFill") != null) null else styles.line(own, false) ?: ChartLine(1.0, "#d9d9d9")
            },
            line = if (ln == null) ChartLine(1.0, "#bfbfbf").takeIf { !numeric } else styles.line(ln, false),
            style = styles.text(node.child("txPr")),
            title = title(node.child("title"), null),
        )
    }

    /** [automatic] è il titolo di chi non ne ha scritto uno: il nome dell'unica serie. */
    private fun title(node: XmlNode?, automatic: String?): ChartTitle? {
        if (node == null) return null
        val source = node.child("tx")
        val rich = source?.child("rich")
        val text = when {
            rich != null -> labelParts(rich).joinToString("") { it.text }.trim('\n')
            source != null -> data.single(source)
            else -> automatic
        }
        if (text.isNullOrEmpty()) return null
        val layout = node.path("layout", "manualLayout")
        val x = layout?.fraction("x")
        val y = layout?.fraction("y")
        return ChartTitle(text, rich?.let(styles::rich) ?: styles.text(node.child("txPr")), node.flag("overlay") ?: false, if (x != null && y != null) x to y else null)
    }

    private fun legend(node: XmlNode?): ChartLegend? {
        if (node == null) return null
        val hidden = node.children("legendEntry").filter { it.flag("delete") == true }.mapNotNull { it.number("idx")?.toInt() }.toSet()
        return ChartLegend(node.value("legendPos") ?: "r", node.flag("overlay") ?: false, styles.text(node.child("txPr")), hidden)
    }

    /** Il formato scritto qui, null se è quello dei dati. */
    private fun XmlNode?.ownFormat(): String? = this?.takeIf { it.bool("sourceLinked") != true }?.get("formatCode")

    private fun XmlNode.fraction(name: String): Double? = number(name)?.coerceIn(-1.0, 1.0)

    private companion object {
        const val MAX_SERIES = 60
        val AXES = setOf("catAx", "valAx", "dateAx", "serAx")
        val KINDS = mapOf(
            "barChart" to ChartKind.BAR,
            "lineChart" to ChartKind.LINE,
            "areaChart" to ChartKind.AREA,
            "pieChart" to ChartKind.PIE,
            "ofPieChart" to ChartKind.PIE,
            "doughnutChart" to ChartKind.DOUGHNUT,
            "scatterChart" to ChartKind.SCATTER,
            "bubbleChart" to ChartKind.BUBBLE,
            "radarChart" to ChartKind.RADAR,
        )
    }
}
