package net.maxeo.casadoc.view.powerpoint.chart

import kotlin.math.ceil

/** Griglia e assi, e dove cade un valore o una categoria nel tracciato. */

internal fun ChartPainter.valuePixel(group: AxisGroup, value: Double): Double = fractionPixel(group, group.scale.fraction(value))

/** Come [valuePixel] ma fermo ai bordi: per le barre, che altrimenti uscirebbero dal tracciato. */
internal fun ChartPainter.valueInside(group: AxisGroup, value: Double): Double = fractionPixel(group, group.scale.clamped(value))

private fun ChartPainter.fractionPixel(group: AxisGroup, f: Double) = if (group.horizontal) area.x + f * area.width else area.bottom - f * area.height

/** La fascia di una categoria. */
internal fun ChartPainter.band(group: AxisGroup): Double = (if (group.horizontal) area.height else area.width) / group.count

/** Una posizione lungo l'asse delle categorie, a [offset] pixel dal suo inizio. */
internal fun ChartPainter.categoryPixel(group: AxisGroup, offset: Double): Double {
    val reversed = group.category?.reversed == true
    return if (group.horizontal) { if (reversed) area.y + offset else area.bottom - offset } else if (reversed) area.right - offset else area.x + offset
}

/** Il centro di una categoria; anche fra due categorie, per le linee di tendenza. */
internal fun ChartPainter.categoryCenter(group: AxisGroup, index: Double): Double {
    val length = band(group) * group.count
    return categoryPixel(group, if (group.between) (index + 0.5) * band(group) else if (group.count > 1) index * length / (group.count - 1) else length / 2)
}

internal fun ChartPainter.categoryCenter(group: AxisGroup, index: Int) = categoryCenter(group, index.toDouble())

/** La x di un punto di dispersione; se sta insieme a delle barre, 1 è la prima categoria. */
internal fun ChartPainter.xPixel(group: AxisGroup, x: Double): Double = group.xScale?.let { area.x + it.fraction(x) * area.width } ?: categoryCenter(group, x - 1)

private fun onRight(group: AxisGroup) = when (group.value?.position) {
    "r" -> true
    "l" -> false
    else -> group.secondary
}

private fun onTop(axis: ChartAxis?, group: AxisGroup) = axis?.position == "t" || (group.secondary && axis?.position != "b")

private fun ChartPainter.tickText(group: AxisGroup, value: Double) = number(value, group.value?.format ?: if (group.percent) "0%" else group.format)

private fun ChartPainter.tickWidth(group: AxisGroup): Double {
    val f = format(group.value?.style)
    return group.scale.ticks.maxOf { f.width(tickText(group, it)) }
}

private fun ChartPainter.titleSpace(axis: ChartAxis?): Double = axis?.takeIf { !it.deleted }?.title?.let { format(it.style, bold = true).height(it.text) * 1.2 } ?: 0.0

/** L'altezza delle etichette delle categorie sotto il tracciato, che vanno a capo dentro la loro fascia. */
private fun ChartPainter.categoryHeight(group: AxisGroup, width: Double): Double {
    if (group.category?.labelled != true) return 0.0
    val f = format(group.category.style)
    val band = width / group.count
    val step = categoryStep(group, f, band)
    return (group.categories.indices step step).maxOf { f.height(f.wrap(group.categories[it], band * step * 0.92, 3)) } + 8
}

/** Ogni quante categorie si scrive il nome, perché le parole non si tocchino. */
private fun categoryStep(group: AxisGroup, f: TextFormat, band: Double): Int {
    val longest = group.categories.maxOf { name -> name.split(' ').maxOf(f::width) }
    return ceil(longest / maxOf(1.0, band * 0.95)).toInt().coerceIn(1, group.count)
}

/** Lo spazio delle etichette degli assi: x e y sono i margini a sinistra e in alto, larghezza e altezza i totali. */
internal fun ChartPainter.axisMargins(outer: Box): Box {
    var left = 0.0
    var right = 0.0
    var top = 0.0
    var bottom = 0.0
    fun horizontal(axis: ChartAxis?, group: AxisGroup) {
        val space = (if (axis?.labelled == true) format(axis.style).lineHeight + 8 else 0.0) + titleSpace(axis)
        if (onTop(axis, group)) top += space else bottom += space
    }
    for (group in cartesian) {
        if (group.xy) horizontal(group.xAxis, group)
        if (group.horizontal) {
            horizontal(group.value, group)
            continue
        }
        val space = (if (group.value?.labelled == true) tickWidth(group) + 8 else 0.0) + titleSpace(group.value)
        if (onRight(group)) right += space else left += space
        if (group.value?.labelled == true) top = maxOf(top, format(group.value.style).size / 2)
    }
    val group = categoryGroup
    if (group != null) {
        if (group.horizontal) {
            if (group.category?.labelled == true) left += minOf(outer.width * 0.35, group.categories.maxOf(format(group.category.style)::width)) + 8
            left += titleSpace(group.category)
        } else bottom += categoryHeight(group, maxOf(10.0, outer.width - left - right)) + titleSpace(group.category)
    }
    // l'ultima etichetta è centrata sul bordo destro: metà deve starci, oltre allo spazio che c'è già attorno
    right = maxOf(right, cartesian.maxOf(::lastLabelWidth) / 2 - ChartPainter.PAD)
    return Box(left, top, left + right, top + bottom)
}

/** Quanto è larga l'ultima etichetta di un asse orizzontale, se cade proprio sul bordo del tracciato. */
private fun ChartPainter.lastLabelWidth(group: AxisGroup): Double {
    val x = group.xScale
    return when {
        x != null && group.xAxis?.labelled == true -> format(group.xAxis.style).width(number(x.ticks.last(), group.xAxis.format))
        group.horizontal && group.value?.labelled == true -> format(group.value.style).width(tickText(group, group.scale.ticks.last()))
        !group.horizontal && !group.between && group.category?.labelled == true -> format(group.category.style).let { it.width(it.wrap(group.categories.last(), width / group.count, 3)) }
        else -> 0.0
    }
}

/** L'asse delle categorie si disegna una volta sola, anche se c'è un asse secondario. */
private val ChartPainter.categoryGroup get() = cartesian.firstOrNull { it.category?.deleted == false }

internal fun ChartPainter.drawGrid() {
    for (group in cartesian) {
        group.value?.grid?.let { grid ->
            for (tick in group.scale.ticks) valuePixel(group, tick).let { if (group.horizontal) svg.line(it, area.y, it, area.bottom, grid) else svg.line(area.x, it, area.right, it, grid) }
        }
        group.xAxis?.grid?.let { grid -> group.xScale?.ticks?.forEach { tick -> xPixel(group, tick).let { svg.line(it, area.y, it, area.bottom, grid) } } }
    }
}

internal fun ChartPainter.drawAxes() {
    for (group in cartesian) {
        val value = group.value?.takeIf { !it.deleted }
        if (group.horizontal) value?.let { axis -> drawHorizontalAxis(axis, group, group.scale.ticks.map { valuePixel(group, it) to tickText(group, it) }) }
        else value?.let { drawVerticalAxis(it, group) }
        group.xAxis?.takeIf { !it.deleted }?.let { axis -> drawHorizontalAxis(axis, group, group.xScale!!.ticks.map { xPixel(group, it) to number(it, axis.format) }) }
        if (group === categoryGroup) drawCategories(group, group.category!!)
    }
}

private fun ChartPainter.drawVerticalAxis(axis: ChartAxis, group: AxisGroup) {
    val f = format(axis.style)
    val right = onRight(group)
    val x = if (right) area.right else area.x
    val out = if (right) 1 else -1
    axis.line?.let { svg.line(x, area.y, x, area.bottom, it) }
    if (!axis.hideLabels) for (tick in group.scale.ticks) svg.text(x + 6 * out, valuePixel(group, tick) + f.size * 0.35, tickText(group, tick), f, if (right) "start" else "end")
    axis.title?.let {
        val t = format(it.style, bold = true)
        // la linea di base è verso il tracciato: ruotato, il testo sta tutto fuori
        val gap = (if (axis.hideLabels) 4.0 else tickWidth(group) + 8) + t.size * 0.3
        svg.text(x + out * (gap + t.height(it.text) - t.lineHeight), area.centerY, it.text, t, rotation = if (right) 90.0 else -90.0)
    }
}

/** Un asse di numeri sotto (o sopra) il tracciato: quello delle barre coricate, o le x della dispersione. */
private fun ChartPainter.drawHorizontalAxis(axis: ChartAxis, group: AxisGroup, ticks: List<Pair<Double, String>>) {
    val f = format(axis.style)
    val top = onTop(axis, group)
    val y = if (top) area.y else area.bottom
    axis.line?.let { svg.line(area.x, y, area.right, y, it) }
    if (!axis.hideLabels) {
        // i numeri lunghi si scrivono uno sì e uno no, perché non si tocchino
        val each = ceil((ticks.maxOf { f.width(it.second) } + 6) * ticks.size / area.width).toInt().coerceAtLeast(1)
        for (i in ticks.indices step each) svg.text(ticks[i].first, if (top) y - 6 else y + 6 + f.size * 0.85, ticks[i].second, f)
    }
    axis.title?.let {
        val t = format(it.style, bold = true)
        val labels = if (axis.hideLabels) 4.0 else f.lineHeight + 8
        svg.text(area.centerX, if (top) y - labels - t.height(it.text) + t.lineHeight else y + labels + t.size * 0.9, it.text, t)
    }
}

private fun ChartPainter.drawCategories(group: AxisGroup, axis: ChartAxis) {
    val zero = valueInside(group, 0.0)
    val f = format(axis.style)
    val band = band(group)
    if (group.horizontal) {
        axis.line?.let { svg.line(zero, area.y, zero, area.bottom, it) }
        if (!axis.hideLabels) for (i in 0 until group.count step ceil(f.lineHeight / maxOf(1.0, band)).toInt().coerceIn(1, group.count)) {
            svg.text(area.x - 6, categoryCenter(group, i) + f.size * 0.35, f.fit(group.categories[i], maxOf(20.0, area.x - 12)), f, "end")
        }
        axis.title?.let {
            val t = format(it.style, bold = true)
            val labels = if (axis.hideLabels) 4.0 else minOf(area.x - t.lineHeight, group.categories.maxOf(f::width) + 8)
            svg.text(area.x - labels - t.size * 0.3 - t.height(it.text) + t.lineHeight, area.centerY, it.text, t, rotation = -90.0)
        }
        return
    }
    axis.line?.let { svg.line(area.x, zero, area.right, zero, it) }
    if (!axis.hideLabels) {
        val step = categoryStep(group, f, band)
        for (i in 0 until group.count step step) svg.text(categoryCenter(group, i), area.bottom + 6 + f.size * 0.85, f.wrap(group.categories[i], band * step * 0.92, 3), f)
    }
    axis.title?.let {
        val t = format(it.style, bold = true)
        svg.text(area.centerX, area.bottom + (if (axis.hideLabels) 4.0 else categoryHeight(group, area.width)) + t.size * 0.9, it.text, t)
    }
}
