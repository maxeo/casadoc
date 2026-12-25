package net.maxeo.casadoc.view.powerpoint.chart

import net.maxeo.casadoc.view.powerpoint.chart.ChartSvg.Companion.n
import kotlin.math.cos
import kotlin.math.sin

/** Torte e ciambelle: le fette girano in senso orario dall'angolo della prima. */
internal fun ChartPainter.drawPie(plot: ChartPlot) {
    val radius = minOf(area.width, area.height) / 2 * if (chart.plotLayout == null) 0.9 else 1.0
    if (plot.kind == ChartKind.PIE) return drawSlices(plot, plot.series[0], radius, 0.0)
    val hole = radius * plot.hole / 100
    val ring = (radius - hole) / plot.series.size
    // la prima serie è l'anello più interno
    plot.series.forEachIndexed { k, s -> drawSlices(plot, s, hole + (k + 1) * ring, hole + k * ring) }
}

private fun ChartPainter.drawSlices(plot: ChartPlot, s: ChartSeries, outer: Double, inner: Double) {
    val total = s.values.sumOf { positive(it) }
    if (total <= 0) return
    var angle = plot.firstAngle
    s.values.forEachIndexed { i, v ->
        val part = positive(v) / total
        if (part <= 0) return@forEachIndexed
        val sweep = part * 360
        val fill = pointFill(plot, s, i)
        val outline = pointLine(s, i)
        if (fill != NONE || outline != null) svg.path(slice(outer, inner, angle, sweep), fill, outline?.color, outline?.width ?: 1.0)
        val middle = angle + sweep / 2
        label(plot, s, i, LabelValues(s.categories.getOrNull(i) ?: "${i + 1}", v!!, percent = part)) {
            val distance = when (it) {
                "outEnd" -> outer + 12
                "inEnd" -> outer - 14
                "inBase" -> inner + 14
                else -> if (inner > 0) (outer + inner) / 2 else outer * 0.65
            }
            around(distance, middle).let { p -> LabelPlace(p.x, p.y, "ctr") }
        }
        angle += sweep
    }
}

private fun positive(v: Double?) = v?.takeIf { it > 0 } ?: 0.0

/** Un punto a [distance] dal centro del tracciato; zero gradi è in alto. */
internal fun ChartPainter.around(distance: Double, degrees: Double): Point {
    val a = Math.toRadians(degrees)
    return Point(area.centerX + distance * sin(a), area.centerY - distance * cos(a))
}

private fun ChartPainter.slice(outer: Double, inner: Double, start: Double, sweep: Double): String {
    fun arc(radius: Double, to: Double, large: Boolean, clockwise: Boolean) =
        around(radius, to).let { "A${n(radius)},${n(radius)} 0 ${if (large) 1 else 0} ${if (clockwise) 1 else 0} ${n(it.x)},${n(it.y)}" }
    fun at(radius: Double, degrees: Double) = around(radius, degrees).let { "${n(it.x)},${n(it.y)}" }
    // un arco che finisce dove comincia non si vede: il giro intero sono due mezzi giri
    if (sweep >= 359.99) {
        val circle = "M${at(outer, 0.0)} ${arc(outer, 180.0, true, true)} ${arc(outer, 0.0, true, true)} Z"
        return if (inner <= 0) circle else "$circle M${at(inner, 0.0)} ${arc(inner, 180.0, true, false)} ${arc(inner, 0.0, true, false)} Z"
    }
    val end = start + sweep
    val large = sweep > 180
    val edge = "M${at(outer, start)} ${arc(outer, end, large, true)}"
    return if (inner > 0) "$edge L${at(inner, end)} ${arc(inner, start, large, false)} Z" else "$edge L${n(area.centerX)},${n(area.centerY)} Z"
}
