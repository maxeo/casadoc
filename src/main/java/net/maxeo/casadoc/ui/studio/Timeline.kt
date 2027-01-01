package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.VectorPainter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.FileSpan
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.PairSpan
import net.maxeo.casadoc.video.PairView
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Che cosa disegnare nella striscia, e dove si è. */
internal class StripState(
    val project: VideoProject,
    val position: Long,
    /** dp per secondo. */
    val zoom: Float,
    val selected: Int,
    val mark: LongRange?,
    val markStart: Long?,
    val missing: Set<File>,
    /** Nello spazio delle due camere: solo la ripresa che si modifica e quella sotto, col tratto acceso. */
    val pair: PairStrip? = null,
    /** Il pezzo scelto di un'altra traccia video, o l'audio, dal suo id. */
    val over: String? = null,
    val sound: String? = null,
    /** Sugli schermi bassi le strisce sono più sottili. */
    private val low: Boolean = false,
    /** Quello che si sta portando col dito: può servire il posto per una traccia nuova. */
    held: Held? = null,
) {
    val rows = if (pair != null) StripRows.pair(pair.lower, pair.upper, pair.row) else StripRows.of(project, low, held)

    /** L'altezza di quello che si vede, in dp. */
    val height = if (pair != null) rows.bottom + BAND + 10 else StripRows.window(low)

    /** La riga del pezzo scelto. */
    val chosen get() = OverlayEdits.find(project, over)?.let { rows.video(it.track) } ?: SoundEdits.find(project, sound)?.let { rows.sound(it.track) }
        ?: rows.video(0).takeIf { selected >= 0 }

    /** La riga [row] è di quello che è scelto: una ripresa a due camere ne ha due. */
    fun lit(row: StripRows.Row) = row == chosen || chosen?.track == 0 && row.kind == StripRows.Kind.VIDEO && row.track == Tracks.SECOND && project.clips.getOrNull(selected)?.second != null
}

/** [lit] è il tratto acceso, null se qui non c'è niente da cambiare; [row] quanto è alta ogni striscia, in dp; [lower] e [upper] le tracce, 0 la A. */
internal class PairStrip(
    val lit: LongRange?, val row: Int, val lower: Int = 0, val upper: Int = Tracks.SECOND,
    /** I punti corretti di una zona nascosta: si segnano sulla barra, al posto dei tempi. */
    val keys: List<Long>? = null,
)

/** Sotto questa larghezza, in dp, un pezzo scelto ha maniglie e nome fuori. */
private const val TIGHT = 52

/** Dove cominciano le strisce e quanto è alta la barra del tratto acceso, in dp. */
internal const val TOP = 22
private const val BAND = 20

/** Un pezzo sollevato col dito, con l'angolo in [at]; [row] è la riga dove cadrebbe, all'istante [time]. Con [away] è fuori dalle strisce: lasciandolo torna dov'era. */
internal class Carried(val held: Held, val at: Offset, val row: StripRows.Row, val landing: OverlayEdits.Landing?, val time: Long, val away: Boolean)

/** Quello che le strisce e la colonna alla loro sinistra hanno in comune. */
@Stable
internal class StripHold(val scroll: ScrollState) {
    var carried by mutableStateOf<Carried?>(null)
}

@Composable
internal fun rememberStripHold(): StripHold = rememberScrollState().let { remember(it) { StripHold(it) } }

/** Portando un pezzo vicino al bordo la striscia scorre: quanto è larga la zona, e di quanto va a ogni passo, in dp. */
private const val EDGE = 40
private const val EDGE_STEP = 5
private const val EDGE_TICK = 16L

/** Quanto si aspettano ancora, prima di sollevare un pezzo, i movimenti rimasti in coda: tre fotogrammi, in millisecondi. */
private const val LATE = 48L

/** Quanto fuori dalle strisce si lascia perdere quello che si porta, in dp. */
private const val AWAY = 48

/** Lo stesso in alto e in basso, quando le tracce non ci stanno tutte. */
private const val END = 26
private const val END_STEP = 4

/** Quello che la striscia sa fare col dito. */
internal class StripActions(
    val scrub: (to: Long, moving: Boolean) -> Unit,
    val select: (Int) -> Unit,
    /** Un bordo del pezzo scelto si sposta a un istante del suo file; [done] quando il dito si alza. */
    val trim: (index: Int, end: Boolean, fileTime: Long, done: Boolean) -> Unit,
    val zoom: (Float) -> Unit,
    val snap: () -> Boolean,
    /** Toccata la striscia della seconda ripresa, a quell'istante. */
    val second: (Long) -> Unit,
    /** Toccato un pezzo di un'altra traccia video, o trascinato un suo bordo; e lo stesso per un audio. */
    val selectOver: (String) -> Unit = {},
    val trimOver: (id: String, end: Boolean, fileTime: Long, done: Boolean) -> Unit = { _, _, _, _ -> },
    val selectSound: (String) -> Unit = {},
    val trimSound: (id: String, end: Boolean, fileTime: Long, done: Boolean) -> Unit = { _, _, _, _ -> },
    /** Un pezzo lasciato su una traccia, 0 la A, a quell'istante. */
    val drop: (held: Held, track: Int, at: Long) -> Unit = { _, _, _ -> },
    /** Quello che si può fare senza trascinare, per TalkBack. */
    val spoken: List<Pair<String, () -> Unit>> = emptyList(),
)

/**
 * Le strisce del montaggio: il cursore sta in mezzo, e sotto scorre il video; se le tracce non ci stanno si scorre anche in verticale, col righello
 * fermo. Per TalkBack si muove a passi con le azioni. [nameOf] è il nome da scrivere sugli audio.
 */
@Composable
internal fun Timeline(state: StripState, frames: FrameCache, label: String, actions: StripActions, modifier: Modifier = Modifier, hint: String = "", hold: StripHold = rememberStripHold(), nameOf: (File) -> String = { it.name }) {
    val now by rememberUpdatedState(state)
    val density = LocalDensity.current
    val act by rememberUpdatedState(actions)
    val colors = MaterialTheme.colorScheme
    val measurer = rememberTextMeasurer()
    val tick = TextStyle(color = colors.onSurfaceVariant, fontSize = 10.sp)
    val revision = frames.revision.intValue
    // dove si vede ognuna delle due riprese: rifarlo a ogni passo del cursore, con migliaia di movimenti, costerebbe
    val views = remember(state.project.clips) { state.project.clips.map { c -> c.second?.let { PairEdits.views(it, PairSpan(c.start, c.end)) }.orEmpty() } }
    val overViews = remember(state.project.overlays) { state.project.overlays.map { PairEdits.views(it, PairSpan(it.start, it.end)) } }
    val scope = rememberCoroutineScope()
    val fling = ScrollableDefaults.flingBehavior()
    val fresh = stringResource(R.string.over_new_track)
    val spoken = stringResource(R.string.voice_name)
    val full = List(Tracks.last(state.project) + 2) { stringResource(R.string.over_no_room, shotLetter(it)) }
    val fullSound = stringResource(R.string.over_no_room_sound, hold.carried?.row?.track ?: 1)
    val mic = rememberVectorPainter(Icons.Mic)
    val reveal by rememberUpdatedState(state.chosen)
    LaunchedEffect(state.chosen, state.rows.bottom) {
        val row = reveal ?: return@LaunchedEffect
        if (hold.carried != null) return@LaunchedEffect
        val d = density.density
        hold.scroll.animateScrollTo((now.rows.reveal(row, hold.scroll.value / d, now.height) * d).roundToInt())
    }
    val haptics = LocalHapticFeedback.current
    val badge = TextStyle(fontSize = (12 / density.fontScale).sp, fontWeight = FontWeight.Bold)
    val times = TextStyle(color = colors.onPrimary, fontSize = (12 / density.fontScale).sp, fontWeight = FontWeight.Medium)
    val shots = List(Tracks.last(state.project) + 2) { shotColor(it) to onShotColor(it) }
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
                    val y = (down.position.y + if (s.pair == null) hold.scroll.value else 0).toDp().value
                    val row = if (down.position.y < TOP.dp.toPx() - 8.dp.toPx() && s.pair == null) null else s.rows.at(y)
                    val track = row?.track?.takeIf { row.kind == StripRows.Kind.VIDEO }
                    val heard = row?.takeIf { it.kind == StripRows.Kind.SOUND }?.track
                    // un bordo del pezzo scelto? la fine, o l'inizio
                    fun edgeOf(from: Long, length: Long): Boolean? {
                        val left = size.width / 2f + (from - s.position) / 1_000_000f * pps
                        val right = left + length / 1_000_000f * pps
                        val reach = 22.dp.toPx()
                        val x = down.position.x
                        // di un pezzo corto le maniglie stanno fuori, e dentro resta il posto per prenderlo
                        if (right - left < TIGHT.dp.toPx()) return if (x > right && x <= right + 2 * reach) true else if (x < left && x >= left - 2 * reach) false else null
                        return if (abs(x - right) <= reach) true else if (abs(x - left) <= reach) false else null
                    }
                    val clip = s.project.clips.getOrNull(s.selected).takeIf { s.pair == null }
                    val over = OverlayEdits.find(s.project, s.over).takeIf { s.pair == null }
                    val sound = SoundEdits.find(s.project, s.sound).takeIf { s.pair == null }
                    val edge = if (over != null) edgeOf(over.at, over.length).takeIf { track == over.track }
                        else if (sound != null) edgeOf(sound.at, sound.length).takeIf { heard == sound.track }
                        else if (clip != null) edgeOf(starts[s.selected], clip.length).takeIf { track == 0 || track == Tracks.SECOND && clip.second != null } else null
                    val origin = when {
                        over != null -> if (edge == true) over.end else over.start
                        sound != null -> if (edge == true) sound.end else sound.start
                        else -> if (edge == true) clip?.end ?: 0 else clip?.start ?: 0
                    }
                    /** Quanto file c'è sotto [dx] punti di striscia, per il pezzo scelto. */
                    fun dragged(dx: Float, px: Float) = (dx / px * 1_000_000).toLong().let { (over ?: sound ?: clip)?.covers(it) ?: it }
                    fun trim(time: Long, done: Boolean) = when {
                        over != null -> act.trimOver(over.id, edge == true, time, done)
                        sound != null -> act.trimSound(sound.id, edge == true, time, done)
                        else -> act.trim(s.selected, edge == true, time, done)
                    }
                    // il pezzo sotto il dito, da sollevare tenendo premuto
                    val touched = timeAt(down.position.x)
                    val held = if (edge != null || s.pair != null || touched !in 0..s.project.length) null
                        else if (heard != null) SoundEdits.at(s.project, heard, touched)?.let { Held(-1, it.id, true) }
                        else if (track == null) null
                        else Edits.clipAt(s.project, touched).let { i ->
                            if (track == 0 || track == Tracks.SECOND && s.project.clips.getOrNull(i)?.second != null) Held(i, null) else OverlayEdits.at(s.project, touched, track)?.let { Held(-1, it.id) }
                        }
                    // quello già scelto si solleva appena lo si trascina; gli altri tenendo premuto, così scorrendo non si sposta mai niente
                    val ready = held != null && (if (held.sound) held.id == s.sound else if (held.id != null) held.id == s.over else held.index == s.selected)
                    var lifted = false
                    // scorrendo su e giù fra le tracce
                    var climbing = false
                    val speed = VelocityTracker()
                    var moved = false
                    var zooming = false
                    var lastSpan = 0f
                    var zoom = s.zoom
                    var anchor = s.position
                    var anchorX = down.position.x
                    while (true) {
                        val due = down.uptimeMillis + viewConfiguration.longPressTimeoutMillis
                        val wait = due - android.os.SystemClock.uptimeMillis()
                        var event = if (lifted) null else if (held == null || moved) awaitPointerEvent(PointerEventPass.Main)
                            else withTimeoutOrNull(wait.coerceAtLeast(1)) { awaitPointerEvent(PointerEventPass.Main) }
                        // se il telefono era occupato il tempo passa prima che arrivino i movimenti già fatti: conta se il dito si era mosso prima, non dopo
                        if (event == null && !lifted) event = withTimeoutOrNull(LATE) { awaitPointerEvent(PointerEventPass.Main) }?.takeIf { e ->
                            fun far(at: Long, to: Offset) = at < due && (to - down.position).getDistance() >= viewConfiguration.touchSlop
                            val c = e.changes.firstOrNull { it.id == down.id }
                            c == null || !c.pressed || e.changes.count { it.pressed } > 1 || far(c.uptimeMillis, c.position) || c.historical.any { far(it.uptimeMillis, it.position) }
                        }
                        if (event == null) {
                            val piece = checkNotNull(held)
                            val from = if (piece.sound) checkNotNull(SoundEdits.find(s.project, piece.id)).at else if (piece.id == null) starts[piece.index] else checkNotNull(OverlayEdits.find(s.project, piece.id)).at
                            if (!lifted) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            val dropped = try {
                                carry(down.id, down.position, touched - from, piece, { now }, hold.scroll, act.snap, { act.scrub(it, true) }) { next ->
                                    if (hold.carried != null && hold.carried?.row?.track != next.row.track) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    hold.carried = next
                                }?.let { at -> hold.carried?.let { it.row.track to at } }
                            } finally {
                                hold.carried = null
                                act.scrub(now.position, false)
                            }
                            // dopo lo scorrimento, che riporterebbe il cursore dov'era
                            dropped?.let { (to, at) -> act.drop(piece, to, at) }
                            return@awaitEachGesture
                        }
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.isEmpty()) {
                            // un colpo di dito così svelto che si vede solo dove si è alzato: non è un tocco, e non sceglie niente
                            val up = event.changes.firstOrNull { it.id == down.id }
                            if (!moved && up != null && (up.position - down.position).getDistance() >= viewConfiguration.touchSlop) return@awaitEachGesture
                            break
                        }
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
                        if (climbing) {
                            speed.addPosition(c.uptimeMillis, c.position)
                            hold.scroll.dispatchRawDelta(-c.positionChange().y)
                            c.consume()
                            continue
                        }
                        if (ready && !moved && (c.position - down.position).getDistance() >= viewConfiguration.touchSlop) {
                            c.consume()
                            lifted = true
                            continue
                        }
                        val rise = abs(c.position.y - down.position.y)
                        if (!moved && hold.scroll.maxValue > 0 && s.pair == null && rise >= viewConfiguration.touchSlop && rise > abs(c.position.x - down.position.x)) {
                            climbing = true
                            moved = true
                            c.consume()
                            continue
                        }
                        val dx = c.position.x - anchorX
                        if (!moved && abs(c.position.x - down.position.x) < viewConfiguration.touchSlop) continue
                        moved = true
                        c.consume()
                        val px = now.zoom.dp.toPx()
                        if (edge != null) trim(origin + dragged(dx, px), false)
                        else {
                            var t = (anchor - (dx / px * 1_000_000).toLong()).coerceIn(0, now.project.length)
                            if (act.snap()) Edits.snap(now.project, t, (6.dp.toPx() / px * 1_000_000).toLong())?.let { t = it }
                            act.scrub(t, true)
                        }
                    }
                    if (climbing) scope.launch { hold.scroll.scroll { with(fling) { performFling(-speed.calculateVelocity().y) } } }
                    else if (edge != null && moved) trim(-1, true)
                    else if (moved) act.scrub(now.position, false)
                    else {
                        val t = timeAt(down.position.x)
                        val i = Edits.clipAt(s.project, t)
                        if (s.pair != null) act.scrub(t.coerceIn(0, s.project.length), false)
                        else if (t !in 0..s.project.length || row == null) return@awaitEachGesture
                        else if (heard != null) SoundEdits.at(s.project, heard, t)?.let { act.selectSound(it.id) }
                        else if (track != null && track > 0) {
                            if (track == Tracks.SECOND && s.project.clips.getOrNull(i)?.second != null) act.second(t) else OverlayEdits.at(s.project, t, track)?.let { act.selectOver(it.id) }
                        } else if (row.kind != StripRows.Kind.LANES) act.select(i)
                    }
                }
            },
    ) {
        revision.let { }
        val scroll = if (state.pair == null) hold.scroll.value.toFloat() else 0f
        val carried = hold.carried
        val inks = Inks(colors.surfaceContainerHigh, colors.primary, colors.secondary, colors.tertiary, colors.onSurface, colors.error, colors.errorContainer, shots.map { it.first })
        fun name(text: String, color: Color, left: Float, top: Float, width: Float, height: Float) {
            if (width < 24.dp.toPx()) return
            val m = measurer.measure(text, times.copy(color = color), overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = width.toInt()))
            drawText(m, topLeft = Offset(left, top + (height - m.size.height) / 2))
        }
        draw(state, frames, views, overViews, carried, scroll, inks, fresh, { if (it.recorded) spoken else nameOf(it.file) }, mic, { file, track, color, left, right, top, tall ->
            // la targhetta di un pezzo corto: sopra di lui, o sotto se è in cima
            val m = measurer.measure(listOfNotNull(track?.let(::shotLetter), file).joinToString(" · "), times.copy(color = Edge), overflow = TextOverflow.Ellipsis, maxLines = 1, constraints = Constraints(maxWidth = (if (track == null) 280 else 160).dp.roundToPx()))
            val room = Size(m.size.width + 12.dp.toPx(), m.size.height + 4.dp.toPx())
            val at = Offset(((left + right - room.width) / 2).coerceIn(HEADER.dp.toPx(), maxOf(HEADER.dp.toPx(), size.width - room.width)), if (top - room.height - 7.dp.toPx() >= TOP.dp.toPx()) top - room.height - 7.dp.toPx() else top + tall + 7.dp.toPx())
            drawRoundRect(color, at, room, CornerRadius(6.dp.toPx()))
            drawText(m, topLeft = at + Offset(6.dp.toPx(), 2.dp.toPx()))
        }, nameOf, ::name, { c -> if (c.held.sound) fullSound else full.getOrElse(c.row.track) { "" } }) { x, text ->
            val m = measurer.measure(text, tick)
            drawText(m, topLeft = Offset(x - m.size.width / 2f, 2.dp.toPx()))
        }
        if (state.pair == null && carried == null && hint.isNotEmpty() && state.project.overlays.isEmpty() && state.project.clips.none { it.second != null }) {
            // a destra del cursore, così all'inizio si legge tutto
            val left = maxOf(place(state, 0), HEADER.dp.toPx()) + 10.dp.toPx()
            val room = (size.width - left - 8.dp.toPx()).toInt()
            val second = state.rows.video(Tracks.SECOND)
            if (second != null && room > 60.dp.toPx()) clipRect(top = TOP.dp.toPx()) {
                measurer.measure(hint, tick.copy(fontSize = 12.sp), overflow = TextOverflow.Ellipsis, maxLines = 2, constraints = Constraints(maxWidth = room)).let {
                    drawText(it, topLeft = Offset(left, (second.top + second.height / 2f).dp.toPx() - scroll - it.size.height / 2f))
                }
            }
        }
        state.pair?.let { pair ->
            if (pair.lower != pair.upper) letters(state, shots) { index, middle ->
                val m = measurer.measure(shotLetter(index), badge.copy(color = shots[index].second))
                drawText(m, topLeft = Offset(middle.x - m.size.width / 2f, middle.y - m.size.height / 2f))
            }
            pair.lit?.let { lit -> light(state, lit, colors.primary) { left, right, middle ->
                val m = measurer.measure("${clock(lit.first)} – ${clock(lit.last)}", times)
                if (pair.keys != null) keys(state, pair.keys, middle, colors.onPrimary)
                else if (right - left > m.size.width + 8.dp.toPx()) drawText(m, topLeft = Offset((left + right - m.size.width) / 2, middle - m.size.height / 2f))
            } }
        }
    }
}

/** Quanto è larga, in dp, la colonna con le lettere e gli occhi, sopra le strisce. */
internal const val HEADER = 48

/**
 * Porta [held] dove va il dito: [grab] è quanto dopo il suo inizio lo si è preso. Vicino ai bordi le strisce scorrono, anche in verticale.
 * Restituisce l'istante dove lo si lascia, null se il gesto si interrompe o se lo si lascia fuori dalle strisce.
 */
private suspend fun AwaitPointerEventScope.carry(
    pointer: PointerId, from: Offset, grab: Long, held: Held, now: () -> StripState, climb: ScrollState, snap: () -> Boolean, scroll: (Long) -> Unit, show: (Carried) -> Unit,
): Long? {
    var finger = from
    var scrolled = 0L
    while (true) {
        val state = now()
        val p = state.project
        val px = state.zoom.dp.toPx()
        val row = state.rows.nearest((finger.y + climb.value).toDp().value, held) ?: return null
        val first = row.track == 0 && !held.sound
        val under = state.position + ((finger.x - size.width / 2f) / px * 1_000_000).toLong()
        var at = if (first) under else under - grab
        val length = SoundEdits.find(p, held.id)?.length ?: OverlayEdits.find(p, held.id)?.length ?: p.clips.getOrNull(held.index)?.length ?: return null
        if (!first && snap()) {
            // si aggancia col suo inizio o con la sua fine
            val reach = (8.dp.toPx() / px * 1_000_000).toLong()
            at = Edits.snap(p, at, reach) ?: Edits.snap(p, at + length, reach)?.let { it - length } ?: at
        }
        val landing = if (held.sound) SoundEdits.room(p, held.id.orEmpty(), row.track, at)?.let { OverlayEdits.Landing(it, it + length) } else OverlayEdits.landing(p, held.index, held.id, row.track, at)
        val away = finger.y < -AWAY.dp.toPx() || finger.y > size.height + AWAY.dp.toPx()
        show(Carried(held, Offset(finger.x - grab / 1_000_000f * px, finger.y - row.height.dp.toPx() / 2), row, landing.takeIf { !away }, at, away))
        val event = withTimeoutOrNull(EDGE_TICK) { awaitPointerEvent(PointerEventPass.Main) }
        if (event != null) {
            val change = event.changes.firstOrNull { it.id == pointer } ?: return null
            event.changes.forEach { it.consume() }
            if (!change.pressed) return at.takeIf { !away }
            finger = change.position
        }
        val time = android.os.SystemClock.uptimeMillis()
        if (time - scrolled < EDGE_TICK) continue
        scrolled = time
        // un pezzo preso già vicino a un bordo non fa scorrere finché il dito non ci va incontro
        val gone = finger - from
        val slop = viewConfiguration.touchSlop
        val side = if (finger.x < EDGE.dp.toPx() && gone.x < -slop) -1 else if (finger.x > size.width - EDGE.dp.toPx() && gone.x > slop) 1 else 0
        if (side != 0) scroll((state.position + (side * EDGE_STEP.dp.toPx() / px * 1_000_000).toLong()).coerceIn(0, p.length))
        val end = if (finger.y < (TOP + END).dp.toPx() && gone.y < -slop) -1 else if (finger.y > size.height - END.dp.toPx() && gone.y > slop) 1 else 0
        if (end != 0) climb.dispatchRawDelta(end * END_STEP.dp.toPx())
    }
}

/** Dove passa [at] nella striscia: il cursore sta in mezzo. */
private fun DrawScope.place(s: StripState, at: Long) = size.width / 2f + (at - s.position) / 1_000_000f * s.zoom.dp.toPx()

/** La lettera di ogni ripresa in cima alla sua striscia, che resta in vista anche scorrendo. */
private fun DrawScope.letters(s: StripState, shots: List<Pair<Color, Color>>, letter: (Int, Offset) -> Unit) {
    val side = 18.dp.toPx()
    for (row in s.rows.all) {
        val at = Offset(4.dp.toPx(), (row.top + 4).dp.toPx())
        drawRoundRect(shots[row.track].first, at, Size(side, side), CornerRadius(5.dp.toPx()))
        letter(row.track, at + Offset(side / 2, side / 2))
    }
}

/** Un rombo per ogni punto corretto, più grande quello su cui si è. */
private fun DrawScope.keys(s: StripState, all: List<Long>, middle: Float, color: Color) {
    for (at in all) {
        val x = place(s, at)
        if (x < -20 || x > size.width + 20) continue
        val r = (if (abs(at - s.position) < 1_000) 8 else 5).dp.toPx()
        drawPath(Path().apply {
            moveTo(x, middle - r)
            lineTo(x + r, middle)
            lineTo(x, middle + r)
            lineTo(x - r, middle)
            close()
        }, color)
    }
}

/** Il tratto che si modifica, acceso sulle due strisce, e sotto la barra coi suoi estremi. */
private fun DrawScope.light(s: StripState, lit: LongRange, color: Color, times: (Float, Float, Float) -> Unit) {
    val left = place(s, lit.first)
    val right = maxOf(place(s, lit.last), left + 3.dp.toPx())
    val top = (TOP - 2).dp.toPx()
    val bar = (s.rows.bottom + 4).dp.toPx()
    val band = BAND.dp.toPx()
    drawRect(color.copy(alpha = .16f), Offset(left, top), Size(right - left, bar - top))
    for (x in listOf(left, right)) drawLine(color, Offset(x, top), Offset(x, bar + band), 2.dp.toPx())
    drawRoundRect(color, Offset(left, bar), Size(right - left, band), CornerRadius(5.dp.toPx()))
    // i tempi stanno nella parte che si vede
    times(maxOf(left, 0f), minOf(right, size.width), bar + band / 2)
}

private class Inks(val back: Color, val primary: Color, val secondary: Color, val tertiary: Color, val on: Color, val error: Color, val errorBack: Color, val tracks: List<Color>)

private fun DrawScope.draw(
    s: StripState, frames: FrameCache, views: List<List<PairView>>, overViews: List<List<PairView>>, carried: Carried?, scroll: Float, inks: Inks, fresh: String, nameOf: (Sound) -> String, mic: VectorPainter,
    flag: (String, Int?, Color, Float, Float, Float, Float) -> Unit, fileName: (File) -> String,
    text: (String, Color, Float, Float, Float, Float) -> Unit, full: (Carried) -> String, label: (Float, String) -> Unit,
) {
    drawRect(inks.back)
    val primary = inks.primary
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
    val radius = CornerRadius(7.dp.toPx())

    /** I fotogrammi di [file] in una riga, dal suo istante [from] e per quanto dura [span]: ogni cella mostra quello sotto la sua metà, arrotondato perché si possa ritrovare. */
    fun row(file: File, pose: Pose, from: Long, span: FileSpan, still: Boolean, left: Float, right: Float, top: Float, tall: Float, hidden: FrameCache.Hidden?) = clipRect(left, top, right, top + tall) {
        val cell = tall * 16 / 9
        drawRect(Color.Black, Offset(left, top), Size(right - left, tall))
        var k = maxOf(left, -cell)
        k = left + ((k - left) / cell).toInt() * cell
        while (k < minOf(right, size.width)) {
            val t = (from + span.covers(((k + cell / 2 - left) / pps * 1_000_000).toLong().coerceIn(0, span.length))).coerceAtLeast(0)
            frames.get(file, if (still && hidden == null) 0 else t / 500_000 * 500_000, pose, hidden)?.let { f ->
                val zoom = max(cell / f.width, tall / f.height)
                drawImage(f, dstOffset = IntOffset((k + (cell - f.width * zoom) / 2).roundToInt(), (top + (tall - f.height * zoom) / 2).roundToInt()),
                    dstSize = IntSize((f.width * zoom).roundToInt(), (f.height * zoom).roundToInt()))
            }
            k += cell
        }
    }
    fun hidden(c: Clip) = if (c.zones.isEmpty()) null else FrameCache.Hidden(c.zones, c.start, c.end, still = c.still)
    fun hidden(o: Overlay) = if (o.zones.isEmpty()) null else FrameCache.Hidden(o.zones, o.start, o.end, still = o.still)
    fun gone(left: Float, right: Float, at: Float, h: Float) = clipRect(left, at, right, at + h) {
        drawRect(inks.errorBack, Offset(left, at), Size(right - left, h))
        var k = left - h
        while (k < right) {
            drawLine(inks.error.copy(alpha = .4f), Offset(k, at + h), Offset(k + h, at), 2.dp.toPx())
            k += 10.dp.toPx()
        }
    }

    // quello che è scelto si disegna per ultimo, sopra i vicini
    val choosing = s.pair == null && (s.selected >= 0 || s.over != null || s.sound != null)
    var above: (() -> Unit)? = null

    /** Il contorno di un pezzo e, se è scelto, quello grosso del colore della sua traccia coi bordi da trascinare; gli altri intanto sono un po' spenti. */
    fun outline(left: Float, right: Float, at: Float, tall: Float, selected: Boolean, color: Color, name: String, track: Int?) {
        if (!selected) {
            drawRoundRect(Color.Black.copy(alpha = .35f), Offset(left, at), Size(right - left, tall), radius, style = Stroke(1.5f.dp.toPx()))
            if (choosing) drawRoundRect(inks.back.copy(alpha = .45f), Offset(left, at), Size(right - left, tall), radius)
            return
        }
        above = {
            val tight = right - left < TIGHT.dp.toPx()
            edged(Rect(left, at, maxOf(right, left + 4.dp.toPx()), at + tall), color, radius.x)
            val wide = 12.dp.toPx()
            for (end in listOf(false, true)) {
                val from = if (tight) (if (end) right + 5.dp.toPx() else left - 5.dp.toPx() - wide) else if (end) right - wide else left
                if (tight) drawRoundRect(Edge, Offset(from - 1.5f.dp.toPx(), at - 1.5f.dp.toPx()), Size(wide + 3.dp.toPx(), tall + 3.dp.toPx()), CornerRadius(6.dp.toPx()))
                drawRoundRect(color, Offset(from, at), Size(wide, tall), CornerRadius(5.dp.toPx()))
                drawLine(Edge, Offset(from + wide / 2, at + tall * .3f), Offset(from + wide / 2, at + tall * .7f), 2.dp.toPx())
            }
            if (tight) flag(name, track, color, left, right, at, tall)
        }
    }

    /** L'audio di un tratto: alto quanto il suo volume, piatto se è muto. */
    fun volume(gain: Float, muted: Boolean, color: Color, left: Float, right: Float, top: Float, tall: Float) {
        drawRoundRect(color.copy(alpha = .22f), Offset(left, top), Size(right - left, tall), CornerRadius(6.dp.toPx()))
        if (!muted) {
            val level = (Math.pow(10.0, gain / 30.0).toFloat() * 0.55f).coerceIn(0.1f, 1f)
            drawRoundRect(color.copy(alpha = .8f), Offset(left, top + tall * (1 - level) / 2), Size(right - left, tall * level), CornerRadius(3.dp.toPx()))
        } else drawLine(color, Offset(left, top + tall / 2), Offset(right, top + tall / 2), 1.5f.dp.toPx())
    }

    /** Un tratto lungo quanto il video: una traccia vuota, o dove si può lasciare quello che si porta. */
    fun lane(color: Color, top: Float, tall: Float, outlined: Boolean = false) {
        drawRoundRect(color, Offset(x(0), top), Size(maxOf(0f, x(length) - x(0)), tall), radius)
        if (outlined) drawRoundRect(primary, Offset(x(0), top), Size(maxOf(0f, x(length) - x(0)), tall), radius, style = Stroke(1.5f.dp.toPx()))
    }
    fun dim(top: Float, tall: Float) = drawRect(inks.back.copy(alpha = .7f), Offset(0f, top), Size(size.width, tall))

    fun clips(top: Float, tall: Float) = p.clips.forEachIndexed { i, c ->
        val left = x(starts[i])
        val right = x(starts[i] + c.length) - 2.dp.toPx()
        if (right < 0 || left > size.width) return@forEachIndexed
        if (c.file in s.missing) gone(left, right, top, tall) else {
            row(c.file, c.pose, c.start, c, c.still, left, right, top, tall, hidden(c))
            // dove si vede solo una ripresa l'altra c'è ancora, ma nel video no: è più scura
            for (v in views[i]) if (v.layout == PairLayout.SECOND) shade(x(starts[i] + c.elapsedAt(v.span.start)), minOf(x(starts[i] + c.elapsedAt(v.span.end)), right), top, tall)
        }
        outline(left, right, top, tall, i == s.selected, inks.tracks[0], fileName(c.file), 0)
        if (i > 0 && c.transition != null && s.pair == null) {
            val cx = x(starts[i]) - 1.dp.toPx()
            val cy = top + tall / 2
            val r = 8.dp.toPx()
            drawPath(Path().apply {
                moveTo(cx, cy - r)
                lineTo(cx + r, cy)
                lineTo(cx, cy + r)
                lineTo(cx - r, cy)
                close()
            }, inks.tertiary)
        }
    }

    fun seconds(top: Float, tall: Float) = p.clips.forEachIndexed { i, c ->
        val second = c.second ?: return@forEachIndexed
        val left = x(starts[i])
        val right = x(starts[i] + c.length) - 2.dp.toPx()
        if (right < 0 || left > size.width || c.file in s.missing) return@forEachIndexed
        if (second.file in s.missing) gone(left, right, top, tall)
        else row(second.file, second.pose ?: c.pose, c.start + second.offset, c, false, left, right, top, tall, if (second.zones.isEmpty()) null else FrameCache.Hidden(second.zones, c.start, c.end, second.offset))
        for (v in views[i]) if (v.layout == PairLayout.FIRST) shade(x(starts[i] + c.elapsedAt(v.span.start)), minOf(x(starts[i] + c.elapsedAt(v.span.end)), right), top, tall)
        if (i == s.selected) edged(Rect(left, top, right, top + tall), inks.tracks[Tracks.SECOND], radius.x)
        else {
            drawRoundRect(Color.Black.copy(alpha = .35f), Offset(left, top), Size(right - left, tall), radius, style = Stroke(1.5f.dp.toPx()))
            if (choosing) drawRoundRect(inks.back.copy(alpha = .45f), Offset(left, top), Size(right - left, tall), radius)
        }
    }

    fun overlays(track: Int, top: Float, tall: Float) = p.overlays.forEachIndexed { i, o ->
        val left = x(o.at)
        val right = x(o.until) - 2.dp.toPx()
        if (o.track != track || right < 0 || left > size.width) return@forEachIndexed
        if (o.file in s.missing) gone(left, right, top, tall) else row(o.file, o.pose, o.start, o, o.still, left, right, top, tall, hidden(o))
        for (v in overViews.getOrNull(i).orEmpty()) if (v.layout == PairLayout.FIRST) shade(x(o.at + o.elapsedAt(v.span.start)), minOf(x(o.at + o.elapsedAt(v.span.end)), right), top, tall)
        // quello che avanza oltre la fine di A non si vede
        shade(maxOf(left, x(length)), right, top, tall)
        outline(left, right, top, tall, o.id == s.over, inks.tracks[o.track], fileName(o.file), o.track)
    }

    fun heard(sound: Sound, chosen: Boolean, left: Float, right: Float, top: Float, tall: Float, muted: Boolean) {
        if (sound.file in s.missing) gone(left, right, top, tall) else volume(sound.gain, muted, inks.tertiary, left, right, top, tall)
        var from = maxOf(left, HEADER.dp.toPx()) + 8.dp.toPx()
        val icon = minOf(16.dp.toPx(), tall)
        if (sound.recorded && right - from > icon) {
            translate(from, top + (tall - icon) / 2) { with(mic) { draw(Size(icon, icon), colorFilter = ColorFilter.tint(inks.on)) } }
            from += icon + 4.dp.toPx()
        }
        text(nameOf(sound), inks.on, from, top, right - from - 8.dp.toPx(), tall)
        outline(left, right, top, tall, chosen, inks.tertiary, nameOf(sound), null)
    }

    clipRect(top = if (s.pair == null) (TOP - 2).dp.toPx() else 0f) {
        for (r in s.rows.all) {
            val top = r.top.dp.toPx() - scroll
            val tall = r.height.dp.toPx()
            if (top > size.height || top + tall < 0) continue
            when (r.kind) {
                StripRows.Kind.VIDEO -> {
                    // una traccia c'è anche dove è vuota, lunga quanto A
                    if (r.track > 0) lane(if (r.track == Tracks.SECOND) inks.on.copy(alpha = .07f) else inks.tracks[r.track].copy(alpha = .12f), top, tall)
                    if (r.track == 0) clips(top, tall)
                    if (r.track == Tracks.SECOND) seconds(top, tall)
                    if (r.track > 0) overlays(r.track, top, tall)
                    if (r.track == 0 && p.hiddenFirst || r.track > 0 && p.hidden(r.track)) dim(top, tall)
                }
                StripRows.Kind.FIRST_SOUND -> p.clips.forEachIndexed { i, c ->
                    val left = x(starts[i])
                    val right = x(starts[i] + c.length) - 2.dp.toPx()
                    if (right >= 0 && left <= size.width) volume(c.sound.gain, c.sound.muted || p.mutedFirst, inks.secondary, left, right, top, tall)
                }
                StripRows.Kind.SOUND -> {
                    lane(inks.on.copy(alpha = .07f), top, tall)
                    for (m in p.sounds) if (m.track == r.track && x(m.until) >= 0 && x(m.at) <= size.width) heard(m, m.id == s.sound, x(m.at), x(m.until) - 2.dp.toPx(), top, tall, m.track in p.mutedSounds)
                    if (r.track in p.mutedSounds) dim(top, tall)
                }
                StripRows.Kind.LANES -> lanes(s, top, inks)
            }
            // quelli dei pezzi sopra stanno sul loro bordo: fra le righe sottili si confonderebbero con quelli di A
            if (r.kind == StripRows.Kind.VIDEO && r.track > 0 && s.pair == null) {
                val line = 7.dp.toPx()
                for (e in OverlayEdits.effectRuns(p)) if (OverlayEdits.find(p, e.over)?.track == r.track)
                    drawRoundRect(primary, Offset(x(e.start), top + tall - line), Size((e.end - e.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
            }
            if (r.fresh) text(fresh, inks.on, maxOf(x(0), HEADER.dp.toPx()) + 10.dp.toPx(), top, size.width, tall)
        }
        above?.invoke()
        if (carried != null) {
            val at = carried.row.top.dp.toPx() - scroll
            val tall = carried.row.height.dp.toPx()
            lane(primary.copy(alpha = .18f), at, tall, true)
            // il pezzo sotto il dito, e il posto dove cadrà
            val sound = SoundEdits.find(p, carried.held.id).takeIf { carried.held.sound }
            val over = OverlayEdits.find(p, carried.held.id)
            val clip = p.clips.getOrNull(carried.held.index)
            val width = ((sound?.length ?: over?.length ?: clip?.length ?: 0) / 1_000_000f * pps).coerceAtLeast(2f)
            val (left, top) = carried.at
            if (sound != null) heard(sound, false, left, left + width, top, tall, false)
            else if (over != null) row(over.file, over.pose, over.start, over, over.still, left, left + width, top, tall, hidden(over))
            else if (clip != null) row(clip.file, clip.pose, clip.start, clip, clip.still, left, left + width, top, tall, hidden(clip))
            drawRect(inks.back.copy(alpha = .3f), carried.at, Size(width, tall))
            carried.landing?.let { l ->
                if (carried.row.track == 0 && !carried.held.sound) drawRoundRect(primary, Offset(x(l.from) - 3.dp.toPx(), at - 3.dp.toPx()), Size(6.dp.toPx(), tall + 6.dp.toPx()), CornerRadius(3.dp.toPx()))
                else {
                    drawRoundRect(primary.copy(alpha = .35f), Offset(x(l.from), at), Size(x(l.to) - x(l.from), tall), radius)
                    drawRoundRect(primary, Offset(x(l.from), at), Size(x(l.to) - x(l.from), tall), radius, style = Stroke(3.dp.toPx()))
                }
            }
            // il tempo dove cade, o perché lì non può stare
            val l = carried.landing
            if (l != null) flag(clock(l.from), null, primary, x(l.from), x(l.to), at, tall)
            else if (!carried.away) flag(full(carried), null, inks.error, x(carried.time), x(carried.time) + width, at, tall)
        }
    }
    if (s.pair == null) mark(s, primary, minOf(size.height, (s.rows.first(StripRows.Kind.LANES)?.top ?: s.height).dp.toPx() - scroll))
    // il cursore
    // chiaro con lo scuro attorno: si vede sopra qualunque fotogramma
    val head = Path().apply {
        moveTo(mid - 8.dp.toPx(), 0f)
        lineTo(mid + 8.dp.toPx(), 0f)
        lineTo(mid, 11.dp.toPx())
        close()
    }
    drawLine(Edge, Offset(mid, 0f), Offset(mid, size.height), 6.dp.toPx())
    drawPath(head, Edge, style = Stroke(3.dp.toPx()))
    drawLine(Color.White, Offset(mid, 0f), Offset(mid, size.height), 3.dp.toPx())
    drawPath(head, Color.White)
}

private fun DrawScope.shade(from: Float, to: Float, top: Float, tall: Float) {
    if (to > from) drawRect(Color.Black.copy(alpha = .6f), Offset(from, top), Size(to - from, tall))
}

/** Sotto le tracce: gli effetti di A e i testi. */
private fun DrawScope.lanes(s: StripState, top: Float, inks: Inks) {
    val pps = s.zoom.dp.toPx()
    val line = 7.dp.toPx()
    for (r in Edits.effectRuns(s.project)) drawRoundRect(inks.primary, Offset(place(s, r.start), top + 1.dp.toPx()), Size((r.end - r.start) / 1_000_000f * pps, line), CornerRadius(line / 2))
    // con mille sottotitoli si disegnano solo quelli che si vedono
    for (t in s.project.titles) {
        val x = place(s, t.start)
        val long = (t.end - t.start) / 1_000_000f * pps
        if (x + long >= 0 && x <= size.width) drawRoundRect(inks.secondary, Offset(x, top + 9.dp.toPx()), Size(long, line), CornerRadius(line / 2))
    }
}

/** Il tratto segnato, fino a [bottom]. */
private fun DrawScope.mark(s: StripState, primary: Color, bottom: Float) {
    val mark = s.mark ?: s.markStart?.let { minOf(it, s.position)..maxOf(it, s.position) } ?: return
    val at = Offset(place(s, mark.first), 18.dp.toPx())
    val part = Size((mark.last - mark.first) / 1_000_000f * s.zoom.dp.toPx(), maxOf(0f, bottom - at.y))
    drawRoundRect(primary.copy(alpha = .25f), at, part, CornerRadius(8.dp.toPx()))
    drawRoundRect(primary, at, part, CornerRadius(8.dp.toPx()), style = Stroke(2.dp.toPx()))
}

/** «1:05,3», col separatore dei decimali della lingua. */
fun clock(us: Long): String {
    val t = us.coerceAtLeast(0) / 100_000
    return "${t / 600}:${(t / 10 % 60).toString().padStart(2, '0')}${Formats.symbols.decimalSeparator}${t % 10}"
}
