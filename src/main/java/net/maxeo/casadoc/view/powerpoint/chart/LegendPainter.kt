package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr

/** La legenda: in colonna di lato, in righe sopra o sotto. Non prende più di metà grafico: le voci che non ci stanno non si scrivono. */
internal class LegendPainter(private val painter: ChartPainter, private val legend: ChartLegend) {
    private class Entry(val text: String, val color: String, val series: ChartSeries? = null, val plot: ChartPlot? = null, val trend: ChartTrend? = null)

    val side = legend.position
    val overlay = legend.overlay
    private val column = side != "t" && side != "b"
    private val format = painter.format(legend.style)
    private val rowHeight = format.lineHeight * 1.25
    private val swatch = maxOf(6.0, format.size * 0.75)
    private val rows: List<List<Entry>>
    val width: Double
    val height: Double
    val empty get() = rows.isEmpty()

    init {
        val available = if (column) painter.width / 2 else painter.width - 2 * ChartPainter.PAD
        val entries = entries().map { Entry(format.fit(it.text, available - swatch - 10), it.color, it.series, it.plot, it.trend) }
        val limit = ((painter.height * if (column) 1.0 else 0.5) / rowHeight).toInt().coerceAtLeast(1)
        rows = (if (column) entries.map(::listOf) else inRows(entries, available)).take(limit)
        width = rows.maxOfOrNull(::rowWidth) ?: 0.0
        height = rows.size * rowHeight
    }

    private fun entryWidth(e: Entry) = swatch + 10 + format.width(e.text)

    private fun rowWidth(row: List<Entry>) = row.sumOf(::entryWidth) + GAP * (row.size - 1)

    private fun inRows(entries: List<Entry>, available: Double): List<List<Entry>> {
        val result = ArrayList<MutableList<Entry>>()
        var used = 0.0
        for (e in entries) {
            val wide = entryWidth(e)
            if (result.isEmpty() || used + wide > available) {
                result += ArrayList<Entry>()
                used = 0.0
            }
            result.last() += e
            used += wide + GAP
        }
        return result
    }

    private fun entries(): List<Entry> {
        val plots = painter.chart.plots
        val single = plots.singleOrNull()?.takeIf { it.varyColors && (it.kind.round || it.kind == ChartKind.BAR) }
        val all = if (single != null) {
            val s = single.series[0]
            List(maxOf(s.categories.size, s.values.size)) { i -> Entry(s.categories.getOrNull(i) ?: "${i + 1}", painter.pointFill(single, s, i)) }
        } else {
            val named = plots.flatMap { p -> p.series.map { it to p } }.mapIndexed { i, (s, p) -> Entry(s.name ?: tr(R.string.office_series_number, i + 1), painter.seriesColor(s), s, p) }
            // le tendenze vengono dopo tutte le serie
            named + named.flatMap { e -> e.series!!.trends.map { Entry(it.name ?: tr(R.string.office_linear_trend, e.text), it.line?.color ?: e.color, trend = it) } }
        }
        return all.filterIndexed { i, _ -> i !in legend.hidden }
    }

    fun draw() {
        val pad = ChartPainter.PAD
        val top = when (side) {
            "t" -> pad + painter.titleSpace
            "b" -> painter.height - pad - height
            "tr" -> pad
            else -> maxOf(0.0, (painter.height - height) / 2)
        }
        rows.forEachIndexed { r, row ->
            var x = if (side == "l") pad else if (column) painter.width - pad - width else (painter.width - rowWidth(row)) / 2
            for (e in row) {
                drawEntry(e, x, top + (r + 0.5) * rowHeight)
                x += entryWidth(e) + GAP
            }
        }
    }

    private fun drawEntry(e: Entry, x: Double, middle: Double) {
        val svg = painter.svg
        val s = e.series
        val kind = e.plot?.kind
        val lined = kind == ChartKind.LINE || kind == ChartKind.SCATTER || (kind == ChartKind.RADAR && e.plot.style != "filled")
        if (e.trend != null) svg.line(x, middle, x + swatch + 2, middle, ChartLine(2.0, e.color, e.trend.line?.dash ?: Dash.DOTTED))
        else if (s != null && lined) {
            val color = painter.lineColor(s)
            if (!s.noLine) svg.line(x, middle, x + swatch + 2, middle, ChartLine(2.0, color, s.line?.dash ?: Dash.SOLID))
            // coi punti senza linea il simbolo è l'unico segno della serie
            else painter.drawMarker(s.marker, Point(x + swatch / 2, middle), color, true)
        } else if (kind == ChartKind.BUBBLE) svg.circle(x + swatch / 2, middle, swatch / 2, e.color)
        else svg.rect(x, middle - swatch / 2, swatch, swatch, e.color)
        svg.text(x + swatch + 6, middle + format.size * 0.35, e.text, format, "start")
    }

    private companion object {
        const val GAP = 12.0
    }
}
