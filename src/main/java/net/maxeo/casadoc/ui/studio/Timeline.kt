package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairSpan
import net.maxeo.casadoc.video.PairView
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Che cosa disegnare nella striscia, e dove si è. */
class StripState(
    val project: VideoProject,
    val position: Long,
    /** dp per secondo. */
    val zoom: Float,
    val selected: Int,
    val mark: LongRange?,
    val markStart: Long?,
    val missing: Set<File>,
    /** Nello spazio delle due camere: solo le due strisce, col tratto che si modifica acceso. */
    val pair: PairStrip? = null,
) {
    /** Lo spazio in più, in dp, per la seconda ripresa di chi ha filmato con due camere: sta sotto la prima. */
    val extra = if (project.clips.any { it.second != null }) SECOND + 4 else 0

    /** Quanto sono alte le due strisce, e tutto insieme. */
    val first = pair?.row ?: FIRST
    val second = pair?.row ?: SECOND
    val height = if (pair != null) TOP + first + 4 + second + BAND + 10 else 126 + extra
}

/** [lit] è il tratto acceso, null se qui non c'è niente da cambiare; [row] quanto è alta ogni striscia, in dp. */
class PairStrip(val lit: LongRange?, val row: Int)

/** Dove cominciano le strisce, quanto è alta quella della prima ripresa e la barra del tratto acceso, in dp. */
private const val TOP = 22
private const val FIRST = 44
private const val BAND = 20

/** Quanto è alta, in dp, la striscia della seconda ripresa. */
private const val SECOND = 34

/** Quello che la striscia sa fare col dito. */
class StripActions(
    val scrub: (to: Long, moving: Boolean) -> Unit,
    val select: (Int) -> Unit,
    /** Un bordo del pezzo scelto si sposta a un istante del suo file; [done] quando il dito si alza. */
    val trim: (index: Int, end: Boolean, fileTime: Long, done: Boolean) -> Unit,
    val zoom: (Float) -> Unit,
    val snap: () -> Boolean,
    /** Toccata la striscia della seconda ripresa, a quell'istante. */
    val second: (Long) -> Unit,
)

/** La striscia del montaggio: il cursore sta in mezzo, e sotto scorre il video. Per TalkBack si muove a passi con le azioni. */
@Composable
fun Timeline(state: StripState, frames: FrameCache, label: String, actions: StripActions, modifier: Modifier = Modifier) {
    val now by rememberUpdatedState(state)
    val act by rememberUpdatedState(actions)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val tick = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)
    val revision = frames.revision.intValue
    // dove si vede ognuna delle due riprese: rifarlo a ogni passo del cursore, con migliaia di movimenti, costerebbe
    val views = remember(state.project.clips) { state.project.clips.map { c -> c.second?.let { PairEdits.views(it, PairSpan(c.start, c.end)) }.orEmpty() } }
    val badge = TextStyle(fontSize = (12 / LocalDensity.current.fontScale).sp, fontWeight = FontWeight.Bold)
    val times = TextStyle(color = colors.onPrimary, fontSize = (12 / LocalDensity.current.fontScale).sp, fontWeight = FontWeight.Medium)
    val shots = listOf(shotColor(0) to onShotColor(0), shotColor(1) to onShotColor(1))
    Canvas(
        modifier.fillMaxWidth().height(state.height.dp).clipToBounds().systemGestureExclusion()
            .semantics {
                contentDescription = label
                stateDescription = clock(state.position)
                progressBarRangeInfo = ProgressBarRangeInfo(state.position.toFloat(), 0f..state.project.length.toFloat().coerceAtLeast(1f))
                setProgress { act.scrub(it.toLong(), false); true }
                customActions = listOf(
                    CustomAccessibilityAction("+1 s") { act.scrub(now.position + 1_000_000, false); true },
                    CustomAccessibilityAction("-1 s") { act.scrub(now.position - 1_000_000, false); true },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val s = now
                    val pps = s.zoom.dp.toPx()
                    fun timeAt(x: Float) = s.position + ((x - size.width / 2f) / pps * 1_000_000).toLong()
                    val starts = s.project.starts
                    // un bordo del pezzo scelto?
                    val edge = s.selected.takeIf { s.pair == null && it in s.project.clips.indices }?.let { i ->
                        val left = size.width / 2f + (starts[i] - s.position) / 1_000_000f * pps
                        val right = left + s.project.clips[i].length / 1_000_000f * pps
                        val reach = 22.dp.toPx()
                        val y = down.position.y
                        if (y !in 14.dp.toPx()..(74 + s.extra).dp.toPx()) null
                        else if (abs(down.position.x - right) <= reach) i to true
                        else if (abs(down.position.x - left) <= reach) i to false else null
                    }
                    val clip = edge?.let { s.project.clips[it.first] }
                    val origin = clip?.let { if (edge.second) it.end else it.start } ?: 0
                    var moved = false
                    var zooming = false
                    var lastSpan = 0f
                    var zoom = s.zoom
                    var anchor = s.position
                    var anchorX = down.position.x
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            val (a, b) = pressed[0].position to pressed[1].position
                            val span = abs(a.x - b.x).coerceAtLeast(1f)
                            if (zooming && lastSpan > 0) {
                                zoom = (zoom * span / lastSpan).coerceIn(4f, 240f)
                                act.zoom(zoom)
                            }
                            zooming = true
                            moved = true
                            lastSpan = span
                            event.changes.forEach { it.consume() }
                            continue
                        }
                        val c = pressed.first()
                        if (zooming) {
                            // dopo lo zoom si riparte da dove si è
                            zooming = false
                            anchor = now.position
                            anchorX = c.position.x
                        }
                        val dx = c.position.x - anchorX
                        if (!moved && abs(c.position.x - down.position.x) < viewConfiguration.touchSlop) continue
                        moved = true
                        c.consume()
                        val px = now.zoom.dp.toPx()
                        if (edge != null && clip != null) {
                            act.trim(edge.first, edge.second, origin + (dx / px * 1_000_000).toLong(), false)
                        } else {
                            var t = (anchor - (dx / px * 1_000_000).toLong()).coerceIn(0, now.project.length)
                            if (act.snap()) Edits.snap(now.project, t, (6.dp.toPx() / px * 1_000_000).toLong())?.let { t = it }
                            act.scrub(t, true)
                        }
                    }
                    if (edge != null && clip != null && moved) {
                        act.trim(edge.first, edge.second, -1, true)
                    } else if (moved) act.scrub(now.position, false)
                    else {
                        val t = timeAt(down.position.x)
                        val y = down.position.y
                        val i = Edits.clipAt(s.project, t)
                        if (s.pair != null) act.scrub(t.coerceIn(0, s.project.length), false)
                        else if (t !in 0..s.project.length) return@awaitEachGesture
                        else if (s.project.clips.getOrNull(i)?.second != null && y in (TOP + FIRST + 2).dp.toPx()..(TOP + FIRST + 4 + SECOND).dp.toPx()) act.second(t)
                        else if (y in 18.dp.toPx()..(98 + s.extra).dp.toPx()) act.select(i)
                    }
                }
            },
    ) {
        revision.let { }
        draw(state, frames, views, colors.surfaceContainerHigh, colors.primary, colors.secondary, colors.tertiary, colors.onSurface, colors.error, colors.errorContainer) { x, text ->
            val m = measurer.measure(text, tick)
            drawText(m, topLeft = Offset(x - m.size.width / 2f, 2.dp.toPx()))
        }
        state.pair?.let { pair ->
            letters(state, shots) { index, middle ->
                val m = measurer.measure(shotLetter(index), badge.copy(color = shots[index].second))
                drawText(m, topLeft = Offset(middle.x - m.size.width / 2f, middle.y - m.size.height / 2f))
            }
            pair.lit?.let { lit -> light(state, lit, colors.primary) { left, right, middle ->
                val m = measurer.measure("${clock(lit.first)} – ${clock(lit.last)}", times)
                if (right - left > m.size.width + 8.dp.toPx()) drawText(m, topLeft = Offset((left + right - m.size.width) / 2, middle - m.size.height / 2f))
            } }
        }
    }
}

/** Dove passa [at] nella striscia: il cursore sta in mezzo. */
private fun DrawScope.place(s: StripState, at: Long) = size.width / 2f + (at - s.position) / 1_000_000f * s.zoom.dp.toPx()

/** La lettera di ogni ripresa in cima alla sua striscia, che resta in vista anche scorrendo. */
private fun DrawScope.letters(s: StripState, shots: List<Pair<Color, Color>>, letter: (Int, Offset) -> Unit) {
    val starts = s.project.starts
    val side = 18.dp.toPx()
    s.project.clips.forEachIndexed { i, c ->
        if (c.second == null) return@forEachIndexed
        val left = maxOf(place(s, starts[i]), 0f) + 4.dp.toPx()
        if (left + side > minOf(place(s, starts[i] + c.length), size.width)) return@forEachIndexed
        for ((index, top) in listOf(TOP, TOP + s.first + 4).withIndex()) {
            val at = Offset(left, (top + 4).dp.toPx())
            drawRoundRect(shots[index].first, at, Size(side, side), CornerRadius(5.dp.toPx()))
            letter(index, at + Offset(side / 2, side / 2))
        }
    }
}

/** Il tratto che si modifica, acceso sulle due strisce, e sotto la barra coi suoi estremi. */
private fun DrawScope.light(s: StripState, lit: LongRange, color: Color, times: (Float, Float, Float) -> Unit) {
    val left = place(s, lit.first)
    val right = maxOf(place(s, lit.last), left + 3.dp.toPx())
    val top = (TOP - 2).dp.toPx()
    val bar = (TOP + s.first + 4 + s.second + 4).dp.toPx()
    val band = BAND.dp.toPx()
    drawRect(color.copy(alpha = .16f), Offset(left, top), Size(right - left, bar - top))
    for (x in listOf(left, right)) drawLine(color, Offset(x, top), Offset(x, bar + band), 2.dp.toPx())
    drawRoundRect(color, Offset(left, bar), Size(right - left, band), CornerRadius(5.dp.toPx()))
    // i tempi stanno nella parte che si vede
    times(maxOf(left, 0f), minOf(right, size.width), bar + band / 2)
}

private fun DrawScope.draw(
    s: StripState, frames: FrameCache, views: List<List<PairView>>, back: Color, primary: Color, secondary: Color, tertiary: Color, on: Color, error: Color, errorBack: Color,
    label: (Float, String) -> Unit,
) {
    drawRect(back)
    val pps = s.zoom.dp.toPx()
    val mid = size.width / 2f
    fun x(t: Long) = mid + (t - s.position) / 1_000_000f * pps
    val p = s.project
    val starts = p.starts
    val length = p.length
    // le tacche
    val step = if (s.zoom < 20) 5 else if (s.zoom > 60) 1 else 2
    val first = ((s.position / 1_000_000 - (mid / pps).toLong() - 1) / step * step).coerceAtLeast(0)
    var sec = first
    while (sec * 1_000_000 <= length && x(sec * 1_000_000) < size.width + 40) {
        label(x(sec * 1_000_000), "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}")
        sec += step
    }
    val top = TOP.dp.toPx()
    val tall = s.first.dp.toPx()
    val under = top + tall + 4.dp.toPx()
    val low = s.second.dp.toPx()
    val radius = CornerRadius(7.dp.toPx())
    val extra = s.extra.dp.toPx()

    /** I fotogrammi di [file] in una riga, dal suo istante [from]: ogni cella mostra quello sotto la sua metà, arrotondato perché si possa ritrovare. */
    fun row(file: File, from: Long, length: Long, still: Boolean, left: Float, right: Float, top: Float, tall: Float) = clipRect(left, top, right, top + tall) {
        val cell = tall * 16 / 9
        drawRect(Color.Black, Offset(left, top), Size(right - left, tall))
        var k = maxOf(left, -cell)
        k = left + ((k - left) / cell).toInt() * cell
        while (k < minOf(right, size.width)) {
            val t = (from + ((k + cell / 2 - left) / pps * 1_000_000).toLong().coerceIn(0, length)).coerceAtLeast(0)
            frames.get(file, if (still) 0 else t / 500_000 * 500_000)?.let { f ->
                val zoom = max(cell / f.width, tall / f.height)
                drawImage(f, dstOffset = IntOffset((k + (cell - f.width * zoom) / 2).roundToInt(), (top + (tall - f.height * zoom) / 2).roundToInt()),
                    dstSize = IntSize((f.width * zoom).roundToInt(), (f.height * zoom).roundToInt()))
            }
            k += cell
        }
    }
    p.clips.forEachIndexed { i, c ->
        val left = x(starts[i])
        val right = x(starts[i] + c.length) - 2.dp.toPx()
        if (right < 0 || left > size.width) return@forEachIndexed
        val missing = c.file in s.missing
        val second = c.second
        // dove si vede solo una ripresa l'altra c'è ancora, ma nel video no: è più scura
        fun dim(alone: PairLayout, at: Float, h: Float) {
            for (v in views[i]) if (v.layout == alone) {
                val from = x(starts[i] + v.span.start - c.start)
                val to = minOf(x(starts[i] + v.span.end - c.start), right)
                if (to > from) drawRect(Color.Black.copy(alpha = .6f), Offset(from, at), Size(to - from, h))
            }
        }
        fun gone(at: Float, h: Float) = clipRect(left, at, right, at + h) {
            drawRect(errorBack, Offset(left, at), Size(right - left, h))
            var k = left - h
            while (k < right) {
                drawLine(error.copy(alpha = .4f), Offset(k, at + h), Offset(k + h, at), 2.dp.toPx())
                k += 10.dp.toPx()
            }
        }
        if (missing) gone(top, tall) else {
            row(c.file, c.start, c.length, c.still, left, right, top, tall)
            if (second != null) {
                dim(PairLayout.SECOND, top, tall)
                if (second.file in s.missing) gone(under, low)
                else row(second.file, c.start + second.offset, c.length, false, left, right, under, low)
                dim(PairLayout.FIRST, under, low)
                drawRoundRect(if (i == s.selected) primary else Color.Black.copy(alpha = .35f), Offset(left, under), Size(right - left, low), radius, style = Stroke(1.5f.dp.toPx()))
            }
        }
        val selected = i == s.selected
        drawRoundRect(if (selected) primary else Color.Black.copy(alpha = .35f), Offset(left, top), Size(right - left, tall), radius,
            style = Stroke((if (selected) 3f else 1.5f).dp.toPx()))
        if (selected) {
            // i bordi da trascinare
            for (e in listOf(left, right)) {
                drawRoundRect(primary, Offset(e - 5.dp.toPx(), top + 8.dp.toPx()), Size(10.dp.toPx(), tall - 16.dp.toPx()), CornerRadius(4.dp.toPx()))
                drawLine(Color.Black, Offset(e, top + 16.dp.toPx()), Offset(e, top + tall - 16.dp.toPx()), 1.5f.dp.toPx())
            }
        }
        if (s.pair != null) return@forEachIndexed
        // l'audio del pezzo: alto quanto il suo volume, piatto se è muto
        val a = 70.dp.toPx() + extra
        val ah = 24.dp.toPx()
        drawRoundRect(secondary.copy(alpha = .22f), Offset(left, a), Size(right - left, ah), CornerRadius(6.dp.toPx()))
        if (!c.sound.muted) {
            val level = (Math.pow(10.0, c.sound.gain / 30.0).toFloat() * 0.55f).coerceIn(0.1f, 1f)
            drawRoundRect(secondary.copy(alpha = .8f), Offset(left, a + ah * (1 - level) / 2), Size(right - left, ah * level), CornerRadius(3.dp.toPx()))
        } else drawLine(secondary, Offset(left, a + ah / 2), Offset(right, a + ah / 2), 1.5f.dp.toPx())
        if (i > 0 && c.transition != null) {
            val cx = x(starts[i]) - 1.dp.toPx()
            val cy = 44.dp.toPx()
            val r = 8.dp.toPx()
            val d = Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r, cy)
                lineTo(cx, cy + r)
                lineTo(cx - r, cy)
                close()
            }
            drawPath(d, tertiary)
        }
    }
    if (s.pair == null) lanes(s, primary, secondary, tertiary)
    // il cursore
    drawLine(on, Offset(mid, 0f), Offset(mid, size.height), 2.dp.toPx())
    val head = Path().apply {
        moveTo(mid - 6.dp.toPx(), 0f)
        lineTo(mid + 6.dp.toPx(), 0f)
        lineTo(mid, 7.dp.toPx())
        close()
    }
    drawPath(head, on)
}

/** Sotto i pezzi: effetti, testi e musica, e il tratto segnato. */
private fun DrawScope.lanes(s: StripState, primary: Color, secondary: Color, tertiary: Color) {
    val pps = s.zoom.dp.toPx()
    val p = s.project
    val extra = s.extra.dp.toPx()
    fun x(t: Long) = place(s, t)
    val line = 7.dp.toPx()
    for (r in Edits.effectRuns(p)) drawRoundRect(primary, Offset(x(r.start), 99.dp.toPx() + extra), Size((r.end - r.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    for (t in p.titles) drawRoundRect(secondary, Offset(x(t.start), 107.dp.toPx() + extra), Size((t.end - t.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    for (m in p.sounds) drawRoundRect(tertiary, Offset(x(m.at), 115.dp.toPx() + extra), Size((m.end - m.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    val mark = s.mark ?: s.markStart?.let { minOf(it, s.position)..maxOf(it, s.position) }
    if (mark != null) {
        val l = x(mark.first)
        val w = (mark.last - mark.first) / 1_000_000f * pps
        drawRoundRect(primary.copy(alpha = .25f), Offset(l, 18.dp.toPx()), Size(w, 80.dp.toPx() + extra), CornerRadius(8.dp.toPx()))
        drawRoundRect(primary, Offset(l, 18.dp.toPx()), Size(w, 80.dp.toPx() + extra), CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
    }
}

/** «1:05,3». */
fun clock(us: Long): String {
    val t = us.coerceAtLeast(0) / 100_000
    return "${t / 600}:${(t / 10 % 60).toString().padStart(2, '0')},${t % 10}"
}
