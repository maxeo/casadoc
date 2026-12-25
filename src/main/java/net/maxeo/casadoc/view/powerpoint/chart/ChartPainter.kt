package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.sheet.format.NumberFormat

/**
 * Disegna un grafico: cornice, griglia, serie, assi, etichette, titolo e legenda. Qui ci sono l'ordine, gli spazi e gli aiuti comuni;
 * ogni tipo di grafico ha il suo file.
 */
internal class ChartPainter(val chart: Chart, val width: Double, val height: Double, private val colors: ChartColors) {
    val svg = ChartSvg(width, height)
    val groups = AxisGroup.of(chart)
    val cartesian = groups.filter { !it.radar }
    private val legend = chart.legend?.let { LegendPainter(this, it) }
    private val queued = ArrayList<() -> Unit>()

    /** Dove si disegnano i dati, senza le etichette degli assi. */
    lateinit var area: Box
        private set

    fun draw(): String {
        svg.rect(0.0, 0.0, width, height, chart.background ?: NONE, chart.border?.color, chart.border?.width ?: 1.0)
        area = frame()
        chart.plotBackground?.let { svg.rect(area.x, area.y, area.width, area.height, it) }
        drawGrid()
        // l'ordine dei tipi è quello di Excel: le aree sotto, le linee sopra
        for (plot in chart.plots.sortedBy { it.kind }) {
            val group = groups.firstOrNull { plot in it.plots }
            if (group == null) drawPie(plot)
            else if (group.overflows && !group.radar) svg.clip(area) { drawPlot(plot, group) }
            else drawPlot(plot, group)
        }
        drawAxes()
        queued.forEach { it() }
        drawTitle()
        legend?.draw()
        if (chart.truncated) svg.text(width - PAD, height - 3, tr(R.string.office_chart_too_much_data), TextFormat(9.0, colors.text, false, true, family(null)), "end")
        return svg.end()
    }

    private fun drawPlot(plot: ChartPlot, group: AxisGroup) {
        when (plot.kind) {
            ChartKind.AREA -> drawAreas(plot, group)
            ChartKind.BAR -> drawBars(plot, group)
            ChartKind.LINE -> drawLines(plot, group)
            ChartKind.SCATTER -> drawScatter(plot, group)
            ChartKind.BUBBLE -> drawBubbles(plot, group)
            ChartKind.RADAR -> drawRadar(plot, group)
            ChartKind.PIE, ChartKind.DOUGHNUT -> Unit
        }
    }

    // spazi

    private fun frame(): Box {
        var left = PAD
        var right = PAD
        var top = PAD + titleSpace
        var bottom = PAD
        if (legend != null && !legend.overlay && !legend.empty) when (legend.side) {
            "l" -> left += legend.width + 10
            "t" -> top += legend.height + 4
            "b" -> bottom += legend.height + 4
            else -> right += legend.width + 10
        }
        val given = chart.plotLayout
        val outer = if (given == null) Box(left, top, maxOf(10.0, width - left - right), maxOf(10.0, height - top - bottom))
        else Box(given.x * width, given.y * height, maxOf(10.0, given.width * width), maxOf(10.0, given.height * height))
        if (cartesian.isEmpty() || (given != null && chart.innerLayout)) {
            rescale(outer.width, outer.height)
            return outer
        }
        // lo spazio delle etichette dipende dalla scala, e la scala dallo spazio che resta: una prima stima basta
        rescale(outer.width * 0.9, outer.height * 0.85)
        val m = axisMargins(outer)
        val inner = Box(outer.x + m.x, outer.y + m.y, maxOf(10.0, outer.width - m.width), maxOf(10.0, outer.height - m.height))
        rescale(inner.width, inner.height)
        return inner
    }

    private fun rescale(width: Double, height: Double) = groups.forEach {
        val radius = minOf(width, height) / 2
        it.rescale(if (it.radar) radius else width, if (it.radar) radius else height, format(it.value?.style).size)
    }

    // titolo

    private val titleFormat get() = format(chart.title?.style, 14.0)

    /** Quanto occupa il titolo in cima; niente se è stato spostato o sta sopra il tracciato. */
    val titleSpace: Double get() = chart.title?.takeIf { !it.overlay && it.position == null }?.let { titleFormat.height(titleText(it)) + 4 } ?: 0.0

    private fun titleText(title: ChartTitle) = titleFormat.wrap(title.text, width - 2 * PAD, 3)

    private fun drawTitle() {
        val title = chart.title ?: return
        val f = titleFormat
        val at = title.position
        if (at != null) svg.text(at.first * width, at.second * height + f.size * 0.95, title.text, f, "start")
        else svg.text(width / 2, PAD + f.size * 0.95, titleText(title), f)
    }

    // testo e numeri

    /** Lo stile completo: i valori indicati, poi quelli del grafico, poi quelli del documento. */
    fun format(style: ChartTextStyle?, points: Double = 9.0, bold: Boolean = false) = TextFormat(
        (style?.size ?: chart.text.size ?: points) * PIXELS_PER_POINT,
        style?.color ?: chart.text.color ?: colors.text,
        style?.bold ?: chart.text.bold ?: bold,
        style?.italic ?: chart.text.italic ?: false,
        family(style?.font),
    )

    private fun family(font: String?): String {
        val names = (font ?: chart.text.font ?: colors.font).orEmpty().split(',').map { name -> name.filter { it.isLetterOrDigit() || it in " -_." }.trim() }
        return names.filter { it.isNotEmpty() && it != "sans-serif" }.joinToString("") { "'$it'," } + "sans-serif"
    }

    fun number(value: Double, code: String?): String = NumberFormat.format(value, code, chart.date1904).text

    // colori

    fun autoColor(index: Int): String = colors.series(index)

    /** Il colore che rappresenta la serie: il riempimento, il tratto, o quello automatico. */
    fun seriesColor(s: ChartSeries): String = s.fill?.takeIf { it != NONE } ?: s.line?.color ?: colors.series(s.index)

    fun lineColor(s: ChartSeries): String = s.line?.color ?: seriesColor(s)

    /** Il riempimento di una barra, fetta o bolla; [NONE] se è vuota. */
    fun pointFill(plot: ChartPlot, s: ChartSeries, i: Int): String = s.points[i]?.fill ?: s.fill ?: colors.series(if (plot.varyColors) i else s.index)

    fun pointLine(s: ChartSeries, i: Int): ChartLine? = s.points[i]?.line?.takeIf { it.color != null } ?: s.line?.takeIf { it.color != null }

    // etichette dei dati

    /** Mette in coda l'etichetta del punto [i], se ne ha una: si scrivono dopo tutte le serie. [place] riceve la posizione voluta e dice dove va. */
    fun label(plot: ChartPlot, s: ChartSeries, i: Int, point: LabelValues, place: (position: String?) -> LabelPlace) {
        val ofSeries = s.labels ?: plot.labels
        val labels = ofSeries?.points?.get(i) ?: ofSeries ?: return
        if (!labels.visible) return
        val text = labelText(labels, s, point)
        if (text.isBlank()) return
        val at = place(labels.position)
        val f = format(labels.style)
        val extra = f.height(text) - f.lineHeight
        val middle = at.y + f.size * 0.35 - extra / 2
        queued += {
            when (at.side) {
                "t" -> svg.text(at.x, at.y - 4 - extra, text, f)
                "b" -> svg.text(at.x, at.y + 4 + f.size * 0.85, text, f)
                "l" -> svg.text(at.x - 5, middle, text, f, "end")
                "r" -> svg.text(at.x + 5, middle, text, f, "start")
                else -> svg.text(at.x, middle, text, f)
            }
        }
    }

    /** Come [label] per un punto di linee, dispersione e radar; quelli tagliati fuori dal tracciato non ne hanno. */
    fun pointLabel(plot: ChartPlot, s: ChartSeries, i: Int, point: LabelValues, at: Point, automatic: String) {
        if (at.x < area.x - 1 || at.x > area.right + 1 || at.y < area.y - 1 || at.y > area.bottom + 1) return
        label(plot, s, i, point) { LabelPlace(at.x, at.y, it ?: automatic) }
    }

    private fun labelText(labels: ChartLabels, s: ChartSeries, point: LabelValues): String {
        val value = number(point.value, labels.format ?: s.format)
        val percent = point.percent?.let { number(it, labels.format?.takeIf { f -> '%' in f } ?: "0%") }
        val size = point.size?.let { number(it, null) }
        if (labels.custom.isNotEmpty()) return labels.custom.joinToString("") {
            when (it.field) {
                "VALUE", "YVALUE" -> value
                "CATEGORYNAME", "XVALUE" -> point.category
                "SERIESNAME" -> s.name.orEmpty()
                "PERCENTAGE" -> percent.orEmpty()
                "BUBBLESIZE" -> size.orEmpty()
                else -> it.text
            }
        }
        return listOfNotNull(s.name.takeIf { labels.series }, point.category.takeIf { labels.category }, value.takeIf { labels.value }, percent.takeIf { labels.percent }, size.takeIf { labels.size })
            .filter { it.isNotEmpty() }.joinToString(labels.separator)
    }

    fun later(job: () -> Unit) {
        queued += job
    }

    companion object {
        const val PAD = 6.0
    }
}

internal class Point(val x: Double, val y: Double)

/** Quello che un'etichetta può dire di un punto. */
internal class LabelValues(val category: String, val value: Double, val percent: Double? = null, val size: Double? = null)

/** [side]: sopra (`t`), sotto, a sinistra, a destra del punto, o `ctr`. */
internal class LabelPlace(val x: Double, val y: Double, val side: String)
