package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.view.powerpoint.chart.ChartSvg.Companion.n
import kotlin.math.abs
import kotlin.math.sqrt

internal fun ChartPainter.drawAreas(plot: ChartPlot, group: AxisGroup) {
    val stack = group.stack(plot)
    plot.series.forEachIndexed { k, s ->
        // un valore che manca vale zero: l'area non si interrompe
        val top = List(group.count) { Point(categoryCenter(group, it), valuePixel(group, stack[k][it]?.to ?: 0.0)) }
        val bottom = List(group.count) { Point(top[it].x, valuePixel(group, stack[k][it]?.from ?: 0.0)) }
        val fill = s.fill ?: autoColor(s.index)
        if (fill != NONE) svg.path(polyline(top + bottom.asReversed()) + " Z", fill)
        s.line?.color?.let { svg.path(polyline(top), NONE, it, s.line.width, s.line.dash) }
        for (i in 0 until group.count) {
            val value = s.values.getOrNull(i) ?: continue
            pointLabel(plot, s, i, LabelValues(group.categories[i], value), Point(top[i].x, (top[i].y + bottom[i].y) / 2), "ctr")
        }
        drawCategoryTrends(s, group)
    }
}

internal fun ChartPainter.drawLines(plot: ChartPlot, group: AxisGroup) {
    val stack = group.stack(plot)
    plot.series.forEachIndexed { k, s ->
        val points = List(group.count) { i -> stack[k][i]?.let { Point(categoryCenter(group, i), valuePixel(group, it.to)) } }
        drawSeriesLine(s, points, 3.0, s.smooth)
        points.forEachIndexed { i, p ->
            if (p == null) return@forEachIndexed
            drawMarker(s, i, p, plot.markers)
            pointLabel(plot, s, i, LabelValues(group.categories[i], s.values[i]!!), p, "r")
        }
        if (plot.grouping == Grouping.STANDARD) drawCategoryTrends(s, group)
    }
}

internal fun ChartPainter.drawScatter(plot: ChartPlot, group: AxisGroup) {
    for (s in plot.series) {
        val points = s.values.mapIndexed { i, y -> s.xAt(i)?.let { x -> y?.let { Point(xPixel(group, x), valuePixel(group, it)) } } }
        if (plot.style != "marker" && plot.style != "none") drawSeriesLine(s, points, 2.5, s.smooth || plot.style.startsWith("smooth"))
        points.forEachIndexed { i, p ->
            if (p == null) return@forEachIndexed
            drawMarker(s, i, p, plot.style in listOf("", "lineMarker", "marker", "smoothMarker"))
            pointLabel(plot, s, i, LabelValues(number(s.xAt(i)!!, null), s.values[i]!!), p, "r")
        }
        drawPointTrends(s, group)
    }
}

/** Le bolle: la più grande è larga un quarto del tracciato, le altre in proporzione. */
internal fun ChartPainter.drawBubbles(plot: ChartPlot, group: AxisGroup) {
    val largest = plot.series.maxOf { s -> s.sizes.maxOfOrNull { it ?: 0.0 } ?: 0.0 }
    val unit = minOf(area.width, area.height) / 8 * plot.bubbleScale / 100
    for (s in plot.series) {
        for (i in s.values.indices) {
            val x = s.xAt(i) ?: continue
            val y = s.values[i] ?: continue
            // senza misure sono tutte uguali; quelle negative o a zero non si vedono
            val size = if (largest > 0) s.sizes.getOrNull(i) ?: 0.0 else 1.0
            if (size <= 0) continue
            val part = if (largest > 0) size / largest else 0.25
            val at = Point(xPixel(group, x), valuePixel(group, y))
            val outline = pointLine(s, i)
            svg.circle(at.x, at.y, unit * if (plot.bubbleByWidth) part else sqrt(part), pointFill(plot, s, i), outline?.color, outline?.width ?: 1.0, if (s.fill == null) 0.75 else 1.0)
            pointLabel(plot, s, i, LabelValues(number(x, null), y, size = s.sizes.getOrNull(i)), at, "r")
        }
        drawPointTrends(s, group)
    }
}

internal fun ChartPainter.drawSeriesLine(s: ChartSeries, points: List<Point?>, automaticWidth: Double, smooth: Boolean) {
    if (s.noLine) return
    var from = 0
    // un punto che manca interrompe la linea
    for (i in 0..points.size) {
        if (i < points.size && points[i] != null) continue
        if (i - from > 1) svg.path(polyline(points.subList(from, i).filterNotNull(), smooth), NONE, lineColor(s), s.line?.width ?: automaticWidth, s.line?.dash ?: Dash.SOLID)
        from = i + 1
    }
}

/** Una spezzata, o una curva che passa per tutti i punti. */
internal fun polyline(points: List<Point>, smooth: Boolean = false): String = buildString {
    append("M${n(points[0].x)},${n(points[0].y)}")
    for (i in 1 until points.size) {
        val b = points[i]
        if (!smooth || points.size < 3) {
            append(" L${n(b.x)},${n(b.y)}")
            continue
        }
        val a = points[i - 1]
        val before = points[maxOf(0, i - 2)]
        val after = points[minOf(points.size - 1, i + 1)]
        append(" C${n(a.x + (b.x - before.x) / 6)},${n(a.y + (b.y - before.y) / 6)} ${n(b.x - (after.x - a.x) / 6)},${n(b.y - (after.y - a.y) / 6)} ${n(b.x)},${n(b.y)}")
    }
}

/** Il simbolo del punto, o della serie; se nessuno lo dice un cerchio, ma solo se [automatic]. */
internal fun ChartPainter.drawMarker(s: ChartSeries, i: Int, at: Point, automatic: Boolean) = drawMarker(s.points[i]?.marker ?: s.marker, at, lineColor(s), automatic)

internal fun ChartPainter.drawMarker(marker: ChartMarker?, at: Point, color: String, automatic: Boolean) {
    val symbol = marker?.symbol ?: "auto"
    if (symbol == NONE || (symbol == "auto" && !automatic)) return
    val fill = marker?.fill ?: color
    val stroke = marker?.stroke ?: if (fill == NONE) color else fill
    val half = (marker?.size ?: (5 * PIXELS_PER_POINT)) / 2
    val (l, r) = n(at.x - half) to n(at.x + half)
    val (t, b) = n(at.y - half) to n(at.y + half)
    val (x, y) = n(at.x) to n(at.y)
    when (symbol) {
        "square" -> svg.rect(at.x - half, at.y - half, half * 2, half * 2, fill, stroke)
        "diamond" -> svg.path("M$x,$t L$r,$y L$x,$b L$l,$y Z", fill, stroke)
        "triangle" -> svg.path("M$x,$t L$r,$b L$l,$b Z", fill, stroke)
        "x" -> svg.path("M$l,$t L$r,$b M$r,$t L$l,$b", NONE, stroke, 1.5)
        "plus" -> svg.path("M$l,$y L$r,$y M$x,$t L$x,$b", NONE, stroke, 1.5)
        "star" -> svg.path("M$l,$t L$r,$b M$r,$t L$l,$b M$x,$t L$x,$b", NONE, stroke, 1.5)
        "dash" -> svg.path("M$l,$y L$r,$y", NONE, stroke, 2.0)
        "dot" -> svg.path("M$x,$y L$r,$y", NONE, stroke, 2.0)
        else -> svg.circle(at.x, at.y, half, fill, stroke)
    }
}

// linee di tendenza

internal fun ChartPainter.drawCategoryTrends(s: ChartSeries, group: AxisGroup) {
    if (s.trends.isEmpty()) return
    drawTrends(s, s.values.mapIndexedNotNull { i, y -> y?.let { Point(i + 1.0, it) } }) { x, y ->
        val along = categoryCenter(group, x - 1)
        val value = valuePixel(group, y)
        if (group.horizontal) Point(value, along) else Point(along, value)
    }
}

private fun ChartPainter.drawPointTrends(s: ChartSeries, group: AxisGroup) {
    if (s.trends.isEmpty()) return
    drawTrends(s, s.values.mapIndexedNotNull { i, y -> s.xAt(i)?.let { x -> y?.let { Point(x, it) } } }) { x, y -> Point(xPixel(group, x), valuePixel(group, y)) }
}

private fun ChartPainter.drawTrends(s: ChartSeries, data: List<Point>, pixel: (Double, Double) -> Point) {
    for (trend in s.trends) {
        val fit = LinearFit.of(data, trend.intercept) ?: continue
        val from = data.minOf { it.x } - trend.backward
        val to = data.maxOf { it.x } + trend.forward
        val a = pixel(from, fit.at(from))
        val b = pixel(to, fit.at(to))
        val line = trend.line
        svg.clip(area) { svg.path(polyline(listOf(a, b)), NONE, line?.color ?: seriesColor(s), line?.width ?: 2.0, line?.dash ?: Dash.DOTTED) }
        val text = listOfNotNull(fit.equation.takeIf { trend.equation }, "R² = ${short(fit.rSquared)}".takeIf { trend.rSquared }).joinToString("\n")
        val f = format(null)
        if (text.isNotEmpty()) later { svg.text(b.x.coerceIn(area.x, area.right) - 4, b.y.coerceIn(area.y, area.bottom) - 6 - f.height(text) + f.lineHeight, text, f, "end") }
    }
}

/** La retta dei minimi quadrati; con [LinearFit.of] si può imporre dove taglia l'asse. */
internal class LinearFit(val slope: Double, val intercept: Double, val rSquared: Double) {
    fun at(x: Double) = slope * x + intercept

    companion object {
        /** Null se i punti non bastano per una retta. */
        fun of(points: List<Point>, fixed: Double?): LinearFit? {
            if (points.size < 2) return null
            val meanX = if (fixed == null) points.sumOf { it.x } / points.size else 0.0
            val meanY = fixed ?: (points.sumOf { it.y } / points.size)
            val spread = points.sumOf { (it.x - meanX) * (it.x - meanX) }
            if (spread == 0.0 || !spread.isFinite()) return null
            val slope = points.sumOf { (it.x - meanX) * (it.y - meanY) } / spread
            val total = points.sumOf { (it.y - meanY) * (it.y - meanY) }
            val fit = LinearFit(slope, meanY - slope * meanX, 0.0)
            val missed = points.sumOf { (it.y - fit.at(it.x)).let { e -> e * e } }
            return LinearFit(slope, fit.intercept, if (total == 0.0) 1.0 else 1 - missed / total)
        }
    }
}

private val LinearFit.equation get() = "y = ${short(slope)}x ${if (intercept < 0) "−" else "+"} ${short(abs(intercept))}"

// quattro cifre bastano, scritte come nella lingua dell'app
private fun short(n: Double): String = if (!n.isFinite()) "0" else java.math.BigDecimal(n).round(java.math.MathContext(4)).stripTrailingZeros().toPlainString().replace('.', Formats.symbols.decimalSeparator)
