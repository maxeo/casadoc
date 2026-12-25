package net.maxeo.casadoc.view.powerpoint.chart

/** Radar: una categoria per raggio, i valori dal centro verso fuori. */
internal fun ChartPainter.drawRadar(plot: ChartPlot, group: AxisGroup) {
    val labels = format(group.category?.style)
    val named = group.category?.labelled != false
    val names = group.categories.map { labels.fit(it, area.width / 4) }
    val margin = if (named) minOf(names.maxOf(labels::width), area.width / 4) + 6 else 0.0
    val radius = maxOf(5.0, minOf(area.width / 2 - margin, area.height / 2 - if (named) labels.lineHeight * 1.5 + 4 else 0.0))
    fun at(i: Int, value: Double) = around(radius * group.scale.clamped(value), i * 360.0 / group.count)
    fun ring(value: Double) = polyline(List(group.count) { at(it, value) }) + " Z"

    val axis = group.value?.takeIf { !it.deleted }
    // più gruppi sullo stesso radar hanno la stessa ragnatela
    if (plot === group.plots[0]) {
        val web = group.value?.grid ?: ChartLine(1.0, "#d9d9d9")
        if (group.value?.grid != null) for (tick in group.scale.ticks) svg.path(ring(tick), NONE, web.color, web.width, web.dash)
        val spoke = axis?.line ?: web
        for (i in 0 until group.count) around(radius, i * 360.0 / group.count).let { svg.line(area.centerX, area.centerY, it.x, it.y, spoke) }
        if (named) for (i in 0 until group.count) {
            val p = around(radius + 6, i * 360.0 / group.count)
            val side = p.x - area.centerX
            // in cima si lascia posto al numero dell'asse
            val drop = if (p.y > area.centerY + radius * 0.9) labels.size * 0.85 else if (p.y < area.centerY - radius * 0.9) -labels.size * 0.4 else labels.size * 0.35
            svg.text(p.x, p.y + drop, names[i], labels, if (side > 1) "start" else if (side < -1) "end" else "middle")
        }
    }

    for (s in plot.series) {
        val points = List(group.count) { i -> s.values.getOrNull(i)?.let { at(i, it) } }
        val whole = points.filterNotNull()
        if (whole.isEmpty()) continue
        if (plot.style == "filled") {
            val fill = s.fill ?: autoColor(s.index)
            // chi manca sta al centro, e i colori automatici lasciano vedere le serie sotto
            val shape = polyline(points.map { it ?: Point(area.centerX, area.centerY) }) + " Z"
            svg.path(shape, fill, s.line?.color, s.line?.width ?: 1.0, s.line?.dash ?: Dash.SOLID, if (s.fill == null) 0.6 else 1.0)
        } else if (whole.size == points.size) {
            if (!s.noLine) svg.path(polyline(whole) + " Z", NONE, lineColor(s), s.line?.width ?: 2.5, s.line?.dash ?: Dash.SOLID)
        } else drawSeriesLine(s, points + points[0], 2.5, false)
        points.forEachIndexed { i, p ->
            if (p == null) return@forEachIndexed
            if (plot.style != "filled") drawMarker(s, i, p, plot.style == "marker")
            pointLabel(plot, s, i, LabelValues(group.categories[i], s.values[i]!!), p, "t")
        }
    }

    if (plot === group.plots.last() && axis?.labelled == true) {
        val f = format(axis.style)
        for (tick in group.scale.ticks) svg.text(area.centerX - 4, at(0, tick).y + f.size * 0.35, number(tick, axis.format ?: group.format), f, "end")
    }
}
