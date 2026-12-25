package net.maxeo.casadoc.view.powerpoint.chart

import kotlin.math.abs

internal fun ChartPainter.drawBars(plot: ChartPlot, group: AxisGroup) {
    val stack = group.stack(plot)
    val stacked = plot.grouping != Grouping.STANDARD
    val slots = if (stacked) 1 else plot.series.size
    val shift = if (stacked) 0.0 else 1 - plot.overlap / 100
    val span = 1 + (slots - 1) * shift
    val band = band(group)
    val bar = band / (span + plot.gapWidth / 100)
    plot.series.forEachIndexed { k, s ->
        for (i in 0 until group.count) {
            val point = stack[k][i] ?: continue
            val offset = i * band + (band - bar * span) / 2 + (if (stacked) 0 else k) * bar * shift
            val a = categoryPixel(group, offset)
            val b = categoryPixel(group, offset + bar)
            val from = valueInside(group, point.from)
            val to = valueInside(group, point.to)
            val box = if (group.horizontal) Box(minOf(from, to), minOf(a, b), abs(to - from), abs(b - a)) else Box(minOf(a, b), minOf(from, to), abs(b - a), abs(to - from))
            val fill = pointFill(plot, s, i)
            val outline = pointLine(s, i)
            if ((fill != NONE || outline != null) && box.width > 0 && box.height > 0) svg.rect(box.x, box.y, box.width, box.height, fill, outline?.color, outline?.width ?: 1.0)
            // con la scala invertita le barre crescono dall'altra parte
            val forward = if (from == to) point.to >= point.from else if (group.horizontal) to > from else to < from
            label(plot, s, i, LabelValues(group.categories[i], s.values[i]!!)) { barLabel(it ?: if (stacked) "ctr" else "outEnd", box, group.horizontal, forward) }
        }
        drawCategoryTrends(s, group)
    }
}

/** [forward]: la barra va verso destra o verso l'alto. */
private fun barLabel(position: String, box: Box, horizontal: Boolean, forward: Boolean): LabelPlace {
    val (ahead, back) = if (horizontal) "r" to "l" else "t" to "b"
    val end = if (horizontal == forward) (if (horizontal) box.right else box.bottom) else if (horizontal) box.x else box.y
    val base = if (horizontal) box.x + box.right - end else box.y + box.bottom - end
    fun at(along: Double, side: String) = if (horizontal) LabelPlace(along, box.centerY, side) else LabelPlace(box.centerX, along, side)
    return when (position) {
        "ctr" -> LabelPlace(box.centerX, box.centerY, "ctr")
        "inEnd" -> at(end, if (forward) back else ahead)
        "inBase" -> at(base, if (forward) ahead else back)
        else -> at(end, if (forward) ahead else back)
    }
}
