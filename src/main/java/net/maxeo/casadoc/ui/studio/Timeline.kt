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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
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
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.OverlayEdits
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
    /** Il pezzo scelto della striscia B, dal suo id. */
    val over: String? = null,
    /** Sugli schermi bassi le strisce sono più sottili. */
    low: Boolean = false,
) {
    /** Quanto sono alte le due strisce, l'audio e tutto insieme, in dp. */
    val row = pair?.row ?: if (low) 34 else 48
    val sound = if (low) 24 else 32

    /** Dove cominciano la striscia B, l'audio e le righe sottili. */
    val under = TOP + row + 4
    val soundTop = under + row + 4
    val lanes = soundTop + sound + 4
    val height = if (pair != null) TOP + row + 4 + row + BAND + 10 else lanes + 26
}

/** [lit] è il tratto acceso, null se qui non c'è niente da cambiare; [row] quanto è alta ogni striscia, in dp. */
class PairStrip(val lit: LongRange?, val row: Int)

/** Dove cominciano le strisce e quanto è alta la barra del tratto acceso, in dp. */
internal const val TOP = 22
private const val BAND = 20

/** Un pezzo sollevato col dito: quello [index] di A o quello [id] di B, con l'angolo in [at]; [first] se il dito è sulla striscia A. */
private class Carried(val index: Int, val id: String?, val at: Offset, val first: Boolean, val landing: OverlayEdits.Landing?)

/** Portando un pezzo vicino al bordo la striscia scorre: quanto è larga la zona, e di quanto va a ogni passo, in dp. */
private const val EDGE = 40
private const val EDGE_STEP = 5
private const val EDGE_TICK = 16L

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
    /** Toccato un pezzo della striscia B, o trascinato un suo bordo. */
    val selectOver: (String) -> Unit = {},
    val trimOver: (id: String, end: Boolean, fileTime: Long, done: Boolean) -> Unit = { _, _, _, _ -> },
    /** Un pezzo di A ([index]) o di B ([id]) lasciato sulla striscia A o B, a quell'istante. */
    val drop: (index: Int, id: String?, first: Boolean, at: Long) -> Unit = { _, _, _, _ -> },
    /** Quello che si può fare senza trascinare, per TalkBack. */
    val spoken: List<Pair<String, () -> Unit>> = emptyList(),
)

/** La striscia del montaggio: il cursore sta in mezzo, e sotto scorre il video. Per TalkBack si muove a passi con le azioni. */
@Composable
fun Timeline(state: StripState, frames: FrameCache, label: String, actions: StripActions, modifier: Modifier = Modifier, hint: String = "") {
    val now by rememberUpdatedState(state)
    val act by rememberUpdatedState(actions)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val tick = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)
    val revision = frames.revision.intValue
    // dove si vede ognuna delle due riprese: rifarlo a ogni passo del cursore, con migliaia di movimenti, costerebbe
    val views = remember(state.project.clips) { state.project.clips.map { c -> c.second?.let { PairEdits.views(it, PairSpan(c.start, c.end)) }.orEmpty() } }
    val overViews = remember(state.project.overlays) { state.project.overlays.map { PairEdits.views(it, PairSpan(it.start, it.end)) } }
    var carried by remember { mutableStateOf<Carried?>(null) }
    val haptics = LocalHapticFeedback.current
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
                ) + actions.spoken.map { (name, run) -> CustomAccessibilityAction(name) { run(); true } }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val s = now
                    val pps = s.zoom.dp.toPx()
                    fun timeAt(x: Float) = s.position + ((x - size.width / 2f) / pps * 1_000_000).toLong()
                    val starts = s.project.starts
                    val onFirst = down.position.y < (s.under - 2).dp.toPx()
                    val onSecond = !onFirst && down.position.y < (s.soundTop - 2).dp.toPx()
                    // un bordo del pezzo scelto? la fine, o l'inizio
                    fun edgeOf(from: Long, length: Long): Boolean? {
                        val left = size.width / 2f + (from - s.position) / 1_000_000f * pps
                        val right = left + length / 1_000_000f * pps
                        val reach = 22.dp.toPx()
                        return if (abs(down.position.x - right) <= reach) true else if (abs(down.position.x - left) <= reach) false else null
                    }
                    val clip = s.project.clips.getOrNull(s.selected).takeIf { s.pair == null }
                    val over = OverlayEdits.find(s.project, s.over).takeIf { s.pair == null }
                    val edge = if (over != null) edgeOf(over.at, over.length).takeIf { onSecond }
                        else if (clip != null) edgeOf(starts[s.selected], clip.length).takeIf { down.position.y >= 14.dp.toPx() && (onFirst || onSecond && clip.second != null) } else null
                    val origin = if (over != null) (if (edge == true) over.end else over.start) else if (edge == true) clip?.end ?: 0 else clip?.start ?: 0
                    fun trim(time: Long, done: Boolean) = if (over != null) act.trimOver(over.id, edge == true, time, done) else act.trim(s.selected, edge == true, time, done)
                    // il pezzo sotto il dito, da sollevare tenendo premuto
                    val touched = timeAt(down.position.x)
                    val held = if (edge != null || s.pair != null || touched !in 0..s.project.length || !onFirst && !onSecond) null else Edits.clipAt(s.project, touched).let { i ->
                        if (onFirst || s.project.clips.getOrNull(i)?.second != null) i to null else OverlayEdits.at(s.project, touched)?.let { -1 to it.id }
                    }
                    var moved = false
                    var zooming = false
                    var lastSpan = 0f
                    var zoom = s.zoom
                    var anchor = s.position
                    var anchorX = down.position.x
                    while (true) {
                        val wait = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis - android.os.SystemClock.uptimeMillis()
                        val event = if (held == null || moved) awaitPointerEvent(PointerEventPass.Main)
                            else withTimeoutOrNull(wait.coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Main) }
                        if (event == null) {
                            val (index, id) = checkNotNull(held)
                            val from = if (id == null) starts[index] else checkNotNull(OverlayEdits.find(s.project, id)).at
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val dropped = try {
                                carry(down.id, down.position, touched - from, index, id, { now }, act.snap, { act.scrub(it, true) }) { next ->
                                    if (carried != null && carried?.first != next.first) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    carried = next
                                }?.let { at -> carried?.let { it.first to at } }
                            } finally {
                                carried = null
                                act.scrub(now.position, false)
                            }
                            // dopo lo scorrimento, che riporterebbe il cursore dov'era
                            dropped?.let { (first, at) -> act.drop(index, id, first, at) }
                            return@awaitEachGesture
                        }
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
                        if (edge != null) trim(origin + (dx / px * 1_000_000).toLong(), false)
                        else {
                            var t = (anchor - (dx / px * 1_000_000).toLong()).coerceIn(0, now.project.length)
                            if (act.snap()) Edits.snap(now.project, t, (6.dp.toPx() / px * 1_000_000).toLong())?.let { t = it }
                            act.scrub(t, true)
                        }
                    }
                    if (edge != null && moved) trim(-1, true)
                    else if (moved) act.scrub(now.position, false)
                    else {
                        val t = timeAt(down.position.x)
                        val y = down.position.y
                        val i = Edits.clipAt(s.project, t)
                        if (s.pair != null) act.scrub(t.coerceIn(0, s.project.length), false)
                        else if (t !in 0..s.project.length) return@awaitEachGesture
                        else if (onSecond) {
                            if (s.project.clips.getOrNull(i)?.second != null) act.second(t) else OverlayEdits.at(s.project, t)?.let { act.selectOver(it.id) }
                        } else if (y in 18.dp.toPx()..s.lanes.dp.toPx()) act.select(i)
                    }
                }
            },
    ) {
        revision.let { }
        draw(state, frames, views, overViews, carried, colors.surfaceContainerHigh, colors.primary, colors.secondary, colors.tertiary, colors.onSurface, colors.error, colors.errorContainer) { x, text ->
            val m = measurer.measure(text, tick)
            drawText(m, topLeft = Offset(x - m.size.width / 2f, 2.dp.toPx()))
        }
        if (state.pair == null && carried == null && hint.isNotEmpty() && state.project.overlays.isEmpty() && state.project.clips.none { it.second != null }) {
            // a destra del cursore, così all'inizio si legge tutto
            val left = maxOf(place(state, 0), HEADER.dp.toPx()) + 10.dp.toPx()
            val room = (size.width - left - 8.dp.toPx()).toInt()
            if (room > 60.dp.toPx()) measurer.measure(hint, tick.copy(fontSize = 12.sp), overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints(maxWidth = room)).let {
                drawText(it, topLeft = Offset(left, (state.under + state.row / 2f).dp.toPx() - it.size.height / 2f))
            }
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

/** Quanto è larga, in dp, la colonna con le lettere e gli occhi, sopra le strisce. */
internal const val HEADER = 48

/**
 * Porta il pezzo [index] di A, o [id] di B, dove va il dito: [grab] è quanto dopo il suo inizio lo si è preso. Vicino ai bordi la striscia scorre.
 * Restituisce l'istante dove lo si lascia, null se il gesto si interrompe.
 */
private suspend fun AwaitPointerEventScope.carry(
    pointer: PointerId, from: Offset, grab: Long, index: Int, id: String?, now: () -> StripState, snap: () -> Boolean, scroll: (Long) -> Unit, show: (Carried) -> Unit,
): Long? {
    var finger = from
    var scrolled = 0L
    while (true) {
        val state = now()
        val px = state.zoom.dp.toPx()
        val first = finger.y < (state.under - 2).dp.toPx()
        val under = state.position + ((finger.x - size.width / 2f) / px * 1_000_000).toLong()
        var at = if (first) under else under - grab
        val length = OverlayEdits.find(state.project, id)?.length ?: state.project.clips.getOrNull(index)?.length ?: return null
        if (!first && snap()) {
            // si aggancia col suo inizio o con la sua fine
            val reach = (8.dp.toPx() / px * 1_000_000).toLong()
            at = Edits.snap(state.project, at, reach) ?: Edits.snap(state.project, at + length, reach)?.let { it - length } ?: at
        }
        show(Carried(index, id, Offset(finger.x - grab / 1_000_000f * px, finger.y - state.row.dp.toPx() / 2), first, OverlayEdits.landing(state.project, index, id, first, at)))
        val event = withTimeoutOrNull(EDGE_TICK) { awaitPointerEvent(PointerEventPass.Main) }
        if (event != null) {
            val change = event.changes.firstOrNull { it.id == pointer } ?: return null
            event.changes.forEach { it.consume() }
            if (!change.pressed) return at
            finger = change.position
        }
        val time = android.os.SystemClock.uptimeMillis()
        val side = if (finger.x < EDGE.dp.toPx()) -1 else if (finger.x > size.width - EDGE.dp.toPx()) 1 else 0
        if (side != 0 && time - scrolled >= EDGE_TICK) {
            scrolled = time
            scroll((state.position + (side * EDGE_STEP.dp.toPx() / px * 1_000_000).toLong()).coerceIn(0, state.project.length))
        }
    }
}

/** Dove passa [at] nella striscia: il cursore sta in mezzo. */
private fun DrawScope.place(s: StripState, at: Long) = size.width / 2f + (at - s.position) / 1_000_000f * s.zoom.dp.toPx()

/** La lettera di ogni ripresa in cima alla sua striscia, che resta in vista anche scorrendo. */
private fun DrawScope.letters(s: StripState, shots: List<Pair<Color, Color>>, letter: (Int, Offset) -> Unit) {
    val side = 18.dp.toPx()
    for ((index, top) in listOf(TOP, s.under).withIndex()) {
        val at = Offset(4.dp.toPx(), (top + 4).dp.toPx())
        drawRoundRect(shots[index].first, at, Size(side, side), CornerRadius(5.dp.toPx()))
        letter(index, at + Offset(side / 2, side / 2))
    }
}

/** Il tratto che si modifica, acceso sulle due strisce, e sotto la barra coi suoi estremi. */
private fun DrawScope.light(s: StripState, lit: LongRange, color: Color, times: (Float, Float, Float) -> Unit) {
    val left = place(s, lit.first)
    val right = maxOf(place(s, lit.last), left + 3.dp.toPx())
    val top = (TOP - 2).dp.toPx()
    val bar = s.soundTop.dp.toPx()
    val band = BAND.dp.toPx()
    drawRect(color.copy(alpha = .16f), Offset(left, top), Size(right - left, bar - top))
    for (x in listOf(left, right)) drawLine(color, Offset(x, top), Offset(x, bar + band), 2.dp.toPx())
    drawRoundRect(color, Offset(left, bar), Size(right - left, band), CornerRadius(5.dp.toPx()))
    // i tempi stanno nella parte che si vede
    times(maxOf(left, 0f), minOf(right, size.width), bar + band / 2)
}

private fun DrawScope.draw(
    s: StripState, frames: FrameCache, views: List<List<PairView>>, overViews: List<List<PairView>>, carried: Carried?, back: Color, primary: Color, secondary: Color, tertiary: Color, on: Color, error: Color, errorBack: Color,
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
    val tall = s.row.dp.toPx()
    val under = s.under.dp.toPx()
    val low = tall
    val radius = CornerRadius(7.dp.toPx())
    // la striscia B c'è anche vuota, lunga quanto A
    drawRoundRect(on.copy(alpha = .07f), Offset(x(0), under), Size(maxOf(0f, x(length) - x(0)), low), radius)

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
    fun gone(left: Float, right: Float, at: Float, h: Float) = clipRect(left, at, right, at + h) {
        drawRect(errorBack, Offset(left, at), Size(right - left, h))
        var k = left - h
        while (k < right) {
            drawLine(error.copy(alpha = .4f), Offset(k, at + h), Offset(k + h, at), 2.dp.toPx())
            k += 10.dp.toPx()
        }
    }

    /** Il contorno di un pezzo e, se è scelto, i bordi da trascinare. */
    fun outline(left: Float, right: Float, at: Float, selected: Boolean) {
        drawRoundRect(if (selected) primary else Color.Black.copy(alpha = .35f), Offset(left, at), Size(right - left, tall), radius,
            style = Stroke((if (selected) 3f else 1.5f).dp.toPx()))
        if (selected) for (e in listOf(left, right)) {
            drawRoundRect(primary, Offset(e - 5.dp.toPx(), at + 8.dp.toPx()), Size(10.dp.toPx(), tall - 16.dp.toPx()), CornerRadius(4.dp.toPx()))
            drawLine(Color.Black, Offset(e, at + 14.dp.toPx()), Offset(e, at + tall - 14.dp.toPx()), 1.5f.dp.toPx())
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
        if (missing) gone(left, right, top, tall) else {
            row(c.file, c.start, c.length, c.still, left, right, top, tall)
            if (second != null) {
                dim(PairLayout.SECOND, top, tall)
                if (second.file in s.missing) gone(left, right, under, low)
                else row(second.file, c.start + second.offset, c.length, false, left, right, under, low)
                dim(PairLayout.FIRST, under, low)
                drawRoundRect(if (i == s.selected) primary else Color.Black.copy(alpha = .35f), Offset(left, under), Size(right - left, low), radius, style = Stroke(1.5f.dp.toPx()))
            }
        }
        outline(left, right, top, i == s.selected)
        if (s.pair != null) return@forEachIndexed
        // l'audio del pezzo: alto quanto il suo volume, piatto se è muto
        val a = s.soundTop.dp.toPx()
        val ah = s.sound.dp.toPx()
        drawRoundRect(secondary.copy(alpha = .22f), Offset(left, a), Size(right - left, ah), CornerRadius(6.dp.toPx()))
        if (!c.sound.muted && !p.mutedFirst) {
            val level = (Math.pow(10.0, c.sound.gain / 30.0).toFloat() * 0.55f).coerceIn(0.1f, 1f)
            drawRoundRect(secondary.copy(alpha = .8f), Offset(left, a + ah * (1 - level) / 2), Size(right - left, ah * level), CornerRadius(3.dp.toPx()))
        } else drawLine(secondary, Offset(left, a + ah / 2), Offset(right, a + ah / 2), 1.5f.dp.toPx())
        if (i > 0 && c.transition != null) {
            val cx = x(starts[i]) - 1.dp.toPx()
            val cy = top + tall / 2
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
    p.overlays.forEachIndexed { i, o ->
        val left = x(o.at)
        val right = x(o.until) - 2.dp.toPx()
        if (right < 0 || left > size.width) return@forEachIndexed
        if (o.file in s.missing) gone(left, right, under, low) else row(o.file, o.start, o.length, o.still, left, right, under, low)
        fun shade(from: Float, to: Float) = if (to > from) drawRect(Color.Black.copy(alpha = .6f), Offset(from, under), Size(to - from, low)) else Unit
        for (v in overViews.getOrNull(i).orEmpty()) if (v.layout == PairLayout.FIRST) shade(x(o.at + v.span.start - o.start), minOf(x(o.at + v.span.end - o.start), right))
        // quello che avanza oltre la fine di A non si vede
        shade(maxOf(left, x(length)), right)
        outline(left, right, under, o.id == s.over)
    }
    for ((hidden, at) in listOf(p.hiddenFirst to top, p.hiddenSecond to under)) if (hidden) drawRect(back.copy(alpha = .7f), Offset(0f, at), Size(size.width, tall))
    carried?.let { c ->
        val at = if (c.first) top else under
        drawRoundRect(primary.copy(alpha = .18f), Offset(x(0), at), Size(maxOf(0f, x(length) - x(0)), tall), radius)
        drawRoundRect(primary, Offset(x(0), at), Size(maxOf(0f, x(length) - x(0)), tall), radius, style = Stroke(1.5f.dp.toPx()))
        // il pezzo sotto il dito, e il posto dove cadrà
        val over = OverlayEdits.find(p, c.id)
        val clip = p.clips.getOrNull(c.index)
        val width = ((over?.length ?: clip?.length ?: 0) / 1_000_000f * pps).coerceAtLeast(2f)
        if (over != null) row(over.file, over.start, over.length, over.still, c.at.x, c.at.x + width, c.at.y, tall)
        else if (clip != null) row(clip.file, clip.start, clip.length, clip.still, c.at.x, c.at.x + width, c.at.y, tall)
        drawRect(back.copy(alpha = .3f), Offset(c.at.x, c.at.y), Size(width, tall))
        c.landing?.let { l ->
            if (l.first) drawRoundRect(primary, Offset(x(l.from) - 3.dp.toPx(), at - 3.dp.toPx()), Size(6.dp.toPx(), tall + 6.dp.toPx()), CornerRadius(3.dp.toPx()))
            else {
                drawRoundRect(primary.copy(alpha = .35f), Offset(x(l.from), at), Size(x(l.to) - x(l.from), tall), radius)
                drawRoundRect(primary, Offset(x(l.from), at), Size(x(l.to) - x(l.from), tall), radius, style = Stroke(3.dp.toPx()))
            }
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
    val top = s.lanes.dp.toPx()
    fun x(t: Long) = place(s, t)
    val line = 7.dp.toPx()
    for (r in Edits.effectRuns(p)) drawRoundRect(primary, Offset(x(r.start), top + 1.dp.toPx()), Size((r.end - r.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    // quelli di B stanno sul bordo dei suoi pezzi: qui si confonderebbero con quelli di A
    for (r in OverlayEdits.effectRuns(p)) drawRoundRect(primary, Offset(x(r.start), (s.under + s.row).dp.toPx() - line), Size((r.end - r.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    for (t in p.titles) drawRoundRect(secondary, Offset(x(t.start), top + 9.dp.toPx()), Size((t.end - t.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    for (m in p.sounds) drawRoundRect(tertiary, Offset(x(m.at), top + 17.dp.toPx()), Size((m.end - m.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    val mark = s.mark ?: s.markStart?.let { minOf(it, s.position)..maxOf(it, s.position) }
    if (mark != null) {
        val l = x(mark.first)
        val w = (mark.last - mark.first) / 1_000_000f * pps
        drawRoundRect(primary.copy(alpha = .25f), Offset(l, 18.dp.toPx()), Size(w, top - 18.dp.toPx()), CornerRadius(8.dp.toPx()))
        drawRoundRect(primary, Offset(l, 18.dp.toPx()), Size(w, top - 18.dp.toPx()), CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
    }
}

/** «1:05,3». */
fun clock(us: Long): String {
    val t = us.coerceAtLeast(0) / 100_000
    return "${t / 600}:${(t / 10 % 60).toString().padStart(2, '0')},${t % 10}"
}
