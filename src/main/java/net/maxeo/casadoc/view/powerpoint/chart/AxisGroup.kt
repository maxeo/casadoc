package net.maxeo.casadoc.view.powerpoint.chart

import kotlin.math.abs

/** Le serie che usano gli stessi assi, con gli estremi dei loro dati. */
internal class AxisGroup(val plots: List<ChartPlot>, axes: List<ChartAxis>, val secondary: Boolean) {
    /** Solo dispersione o bolle: anche in orizzontale ci sono numeri. */
    val xy = plots.all { it.kind.xy }
    val radar = plots.any { it.kind == ChartKind.RADAR }

    /** L'asse in orizzontale di [xy]. */
    val xAxis: ChartAxis? = if (xy) axes.firstOrNull { it.position == "b" || it.position == "t" } ?: axes.firstOrNull() else null
    val category: ChartAxis? = if (xy) null else axes.firstOrNull { !it.numeric }
    val value: ChartAxis? = if (xy) axes.firstOrNull { it !== xAxis } else axes.firstOrNull { it.numeric }

    private val bars = plots.any { it.kind == ChartKind.BAR }
    val horizontal = plots.any { it.kind == ChartKind.BAR && it.horizontal }

    /** Le categorie occupano una fascia invece di stare sulle tacche. */
    val between = value?.between != false || bars
    val percent = !xy && plots.any { it.grouping == Grouping.PERCENT }
    private val includeZero = bars || plots.any { it.kind == ChartKind.AREA || it.kind == ChartKind.RADAR }

    val count: Int
    val categories: List<String>
    val format = plots.flatMap { it.series }.firstNotNullOfOrNull { it.format }

    private val x = Range()
    private val y = Range()
    private val stacks = HashMap<ChartPlot, List<Array<Span?>>>()

    lateinit var scale: ChartScale
        private set
    var xScale: ChartScale? = null
        private set

    /** Gli estremi scritti nel file lasciano fuori dei dati. */
    var overflows = false
        private set

    init {
        val series = plots.filter { !it.kind.xy }.flatMap { it.series }
        count = maxOf(1, series.maxOfOrNull { maxOf(it.values.size, it.categories.size) } ?: 1)
        val names = series.firstOrNull { it.categories.isNotEmpty() }?.categories.orEmpty()
        categories = List(count) { names.getOrNull(it) ?: "${it + 1}" }
        plots.forEach { if (it.kind.xy) measurePoints(it) else measureStack(it) }
        if (x.empty) x.add(0.0, 1.0)
        if (y.empty) y.add(0.0, 1.0)
    }

    private fun measurePoints(plot: ChartPlot) {
        for (s in plot.series) {
            val points = s.values.indices.mapNotNull { i -> s.values[i]?.let { v -> s.xAt(i)?.let { it to v } } }
            for ((px, py) in points) {
                x.add(px)
                y.add(py)
            }
            if (points.isNotEmpty()) for (t in s.trends) x.add(points.minOf { it.first } - t.backward, points.maxOf { it.first } + t.forward)
        }
        // le bolle sul bordo devono starci
        if (plot.kind == ChartKind.BUBBLE) for (r in listOf(x, y)) if (!r.empty) (r.max - r.min).let { r.add(r.min - it * 0.1, r.max + it * 0.1) }
    }

    private fun measureStack(plot: ChartPlot) {
        for (row in stack(plot)) for (span in row) {
            if (span == null) continue
            y.add(span.to)
            // di una linea conta solo il punto, non la distanza da zero
            if (plot.kind != ChartKind.LINE) y.add(span.from)
        }
    }

    /** Da dove a dove va ogni punto: da zero al valore, o da dove finisce la serie sotto se sono in pila. Null se il valore manca. */
    fun stack(plot: ChartPlot): List<Array<Span?>> = stacks.getOrPut(plot) {
        if (plot.grouping == Grouping.STANDARD) return@getOrPut plot.series.map { s -> Array(count) { i -> s.values.getOrNull(i)?.let { Span(0.0, it) } } }
        val totals = DoubleArray(count) { i -> if (plot.grouping == Grouping.PERCENT) plot.series.sumOf { abs(it.values.getOrNull(i) ?: 0.0) } else 1.0 }
        val above = DoubleArray(count)
        // solo le barre mettono i negativi in una pila a parte, sotto lo zero
        val below = if (plot.kind == ChartKind.BAR) DoubleArray(count) else above
        plot.series.map { s ->
            Array(count) { i ->
                val value = s.values.getOrNull(i) ?: return@Array null
                val amount = if (totals[i] == 0.0) 0.0 else value / totals[i]
                val pile = if (amount >= 0) above else below
                Span(pile[i], pile[i] + amount).also { pile[i] = it.to }
            }
        }
    }

    fun rescale(width: Double, height: Double, fontSize: Double) {
        val length = if (horizontal) width else height
        scale = if (percent) ChartScale.percent(y.min < 0, value, length) else ChartScale.of(y.min, y.max, value, length, fontSize, includeZero)
        if (xy) xScale = ChartScale.of(x.min, x.max, xAxis, width, fontSize, false)
        overflows = !scale.holds(y.min, y.max) || xScale?.holds(x.min, x.max) == false
    }

    private class Range {
        var min = Double.MAX_VALUE
            private set
        var max = -Double.MAX_VALUE
            private set
        val empty get() = min > max

        fun add(vararg values: Double) = values.forEach {
            min = minOf(min, it)
            max = maxOf(max, it)
        }
    }

    companion object {
        fun of(chart: Chart): List<AxisGroup> = chart.plots.filter { !it.kind.round }
            .groupBy { p -> (p.kind == ChartKind.RADAR) to p.axisIds.toSet() }
            .entries.mapIndexed { i, (key, plots) -> AxisGroup(plots, plots[0].axisIds.mapNotNull { id -> chart.axes.firstOrNull { it.id == id } }, secondary = i > 0 && !key.first) }
    }
}

internal class Span(val from: Double, val to: Double)

/** La x di un punto; senza x scritte valgono 1, 2, 3… */
internal fun ChartSeries.xAt(i: Int): Double? = if (xValues.isEmpty()) i + 1.0 else xValues.getOrNull(i)
