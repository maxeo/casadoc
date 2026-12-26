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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.PairLayout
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
) {
    /** Lo spazio in più, in dp, per la seconda ripresa di chi ha filmato con due camere: sta sotto la prima. */
    val extra = if (project.clips.any { it.second != null }) SECOND + 4 else 0
}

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
    Canvas(
        modifier.fillMaxWidth().height((126 + state.extra).dp).clipToBounds().systemGestureExclusion()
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
                    val edge = s.selected.takeIf { it in s.project.clips.indices }?.let { i ->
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
                        if (y in 18.dp.toPx()..(98 + s.extra).dp.toPx() && t in 0..s.project.length) act.select(Edits.clipAt(s.project, t))
                    }
                }
            },
    ) {
        revision.let { }
        draw(state, frames, colors.surfaceContainerHigh, colors.primary, colors.secondary, colors.tertiary, colors.onSurface, colors.error, colors.errorContainer) { x, text ->
            val m = measurer.measure(text, tick)
            drawText(m, topLeft = Offset(x - m.size.width / 2f, 2.dp.toPx()))
        }
    }
}

private fun DrawScope.draw(
    s: StripState, frames: FrameCache, back: Color, primary: Color, secondary: Color, tertiary: Color, on: Color, error: Color, errorBack: Color,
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
    val top = 22.dp.toPx()
    val tall = 44.dp.toPx()
    val radius = CornerRadius(7.dp.toPx())
    val extra = s.extra.dp.toPx()

    /** I fotogrammi di [file] in una riga, dal suo istante [from]: ogni cella mostra quello sotto la sua metà, arrotondato perché si possa ritrovare. */
    fun row(file: File, from: Long, length: Long, still: Boolean, left: Float, right: Float, top: Float, tall: Float, shown: Boolean) = clipRect(left, top, right, top + tall) {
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
        if (!shown) drawRect(Color.Black.copy(alpha = .6f), Offset(left, top), Size(right - left, tall))
    }
    p.clips.forEachIndexed { i, c ->
        val left = x(starts[i])
        val right = x(starts[i] + c.length) - 2.dp.toPx()
        if (right < 0 || left > size.width) return@forEachIndexed
        val missing = c.file in s.missing
        // con «solo questa» l'altra ripresa c'è ancora, ma nel video non si vede: è più scura
        val second = c.second
        fun gone(at: Float, h: Float) = clipRect(left, at, right, at + h) {
            drawRect(errorBack, Offset(left, at), Size(right - left, h))
            var k = left - h
            while (k < right) {
                drawLine(error.copy(alpha = .4f), Offset(k, at + h), Offset(k + h, at), 2.dp.toPx())
                k += 10.dp.toPx()
            }
        }
        if (missing) gone(top, tall) else {
            row(c.file, c.start, c.length, c.still, left, right, top, tall, second == null || second.beyond(PairLayout.SECOND))
            if (second != null) {
                val under = top + tall + 4.dp.toPx()
                if (second.file in s.missing) gone(under, SECOND.dp.toPx())
                else row(second.file, c.start + second.offset, c.length, false, left, right, under, SECOND.dp.toPx(), second.beyond(PairLayout.FIRST))
                drawRoundRect(if (i == s.selected) primary else Color.Black.copy(alpha = .35f), Offset(left, under), Size(right - left, SECOND.dp.toPx()), radius, style = Stroke(1.5f.dp.toPx()))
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

/** «1:05,3». */
fun clock(us: Long): String {
    val t = us.coerceAtLeast(0) / 100_000
    return "${t / 600}:${(t / 10 % 60).toString().padStart(2, '0')},${t % 10}"
}
