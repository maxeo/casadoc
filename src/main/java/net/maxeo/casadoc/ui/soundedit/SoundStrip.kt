package net.maxeo.casadoc.ui.soundedit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.SoundSession
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundCommands.END
import net.maxeo.casadoc.soundedit.SoundCommands.PIECE
import net.maxeo.casadoc.soundedit.SoundCommands.START
import net.maxeo.casadoc.soundedit.SoundMap
import net.maxeo.casadoc.soundedit.SoundPiece
import net.maxeo.casadoc.soundedit.SoundProject
import net.maxeo.casadoc.ui.studio.clock
import java.io.File
import kotlin.math.abs
import kotlin.math.pow

/** Fin dove si ingrandisce, in dp al secondo. */
internal const val CLOSEST = 400f

/** Quanto è alto il suono di [piece] fra [from] e [to], tempi del pezzo, da 0 a 1; [map] è del suo file. */
private fun height(map: SoundMap?, piece: SoundPiece, from: Long, to: Long): Float {
    if (map == null) return .04f
    val first = ((piece.start + piece.source(from)) * SoundMap.PEAKS / 1_000_000).toInt().coerceIn(0, maxOf(0, map.peaks.size - 1))
    val last = ((piece.start + piece.source(to)) * SoundMap.PEAKS / 1_000_000).toInt().coerceIn(first, maxOf(0, map.peaks.size - 1))
    var top = 0
    for (i in first..minOf(last, map.peaks.lastIndex)) top = maxOf(top, map.peaks[i].toInt() and 255)
    var level = top / 255f * 10f.pow(piece.gain / 20)
    val (fadeIn, fadeOut) = piece.fades
    if (from < fadeIn) level *= from.toFloat() / fadeIn
    if (piece.length - to < fadeOut) level *= (piece.length - to).coerceAtLeast(0).toFloat() / fadeOut
    // il parlato è quasi tutto piano: così si vede anche quello
    return level.coerceIn(0f, 1f).pow(.7f).coerceAtLeast(.03f)
}

/** L'onda di [p] a barre, da [top] per [tall] punti; [x] dice dove cade un istante. Solo quello che si vede. */
private fun DrawScope.wave(p: SoundProject, maps: (File) -> SoundMap?, top: Float, tall: Float, x: (Long) -> Float, color: (SoundPiece) -> Color) {
    val step = 3.dp.toPx()
    val bar = 2.dp.toPx()
    p.pieces.forEachIndexed { i, piece ->
        val (a, b) = x(p.starts[i]) to x(p.starts[i + 1])
        if (b < 0 || a > size.width || b <= a) return@forEachIndexed
        val (map, ink) = maps(piece.file) to color(piece)
        // le barre stanno ferme rispetto al pezzo: scorrendo non tremano
        var n = maxOf(0, ((-a) / step).toInt())
        val perStep = piece.length / ((b - a) / step)
        while (a + n * step < minOf(b, size.width)) {
            val h = height(map, piece, (n * perStep).toLong(), minOf(((n + 1) * perStep).toLong(), piece.length)) * tall
            drawRoundRect(ink, Offset(a + n * step, top + (tall - h) / 2), Size(minOf(bar, b - a), h), CornerRadius(bar / 2))
            n++
        }
    }
}

/** Tutto l'audio in una riga, col tratto che si vede sotto e quelli che si stanno per togliere, [pauses]: toccandola ci si va. */
@Composable
internal fun SoundOverview(s: SoundSession, maps: (File) -> SoundMap?, seen: LongRange, pauses: List<LongRange>, seek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.sound_overview)
    val p = s.project
    val go by rememberUpdatedState(seek)
    val length by rememberUpdatedState(p.length)
    val reading = s.reading
    Canvas(modifier.fillMaxWidth().height(48.dp).semantics {
        contentDescription = label
        stateDescription = "${clock(s.position)} / ${clock(p.length)}"
        progressBarRangeInfo = ProgressBarRangeInfo(s.position.toFloat(), 0f..p.length.toFloat().coerceAtLeast(1f))
        setProgress { go(it.toLong()); true }
    }.pointerInput(Unit) {
        awaitEachGesture {
            var c = awaitFirstDown()
            while (c.pressed) {
                go((c.position.x / size.width * length).toLong().coerceIn(0, length))
                c.consume()
                c = awaitPointerEvent().changes.firstOrNull { it.id == c.id } ?: break
            }
        }
    }) {
        reading.let { }
        fun x(t: Long) = t.toFloat() / p.length.coerceAtLeast(1) * size.width
        wave(p, maps, 4.dp.toPx(), size.height - 8.dp.toPx(), ::x) { colors.onSurfaceVariant.copy(alpha = .7f) }
        for (at in p.starts.drop(1).dropLast(1)) drawRect(colors.surface, Offset(x(at) - 1, 0f), Size(2f, size.height))
        for (r in pauses) drawRect(colors.tertiary.copy(alpha = .4f), Offset(x(r.first), 0f), Size(maxOf(x(r.last) - x(r.first), 1f), size.height))
        val (a, b) = x(seen.first.coerceAtLeast(0)) to x(seen.last.coerceAtMost(p.length))
        drawRoundRect(colors.primary.copy(alpha = .18f), Offset(a, 0f), Size(maxOf(b - a, 4.dp.toPx()), size.height), CornerRadius(6.dp.toPx()))
        drawRoundRect(colors.primary, Offset(a, 0f), Size(maxOf(b - a, 4.dp.toPx()), size.height), CornerRadius(6.dp.toPx()), style = Stroke(1.5.dp.toPx()))
        drawRect(colors.primary, Offset(x(s.position) - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}

/** I pezzi uno dopo l'altro, col cursore fermo in mezzo: si scorre sotto al dito, con due si ingrandisce, e i bordi del pezzo scelto si trascinano. */
@Composable
internal fun SoundStrip(s: SoundSession, maps: (File) -> SoundMap?, tall: Int, pauses: List<LongRange>, seek: (Long) -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(R.string.sound_wave)
    val measurer = rememberTextMeasurer(cacheSize = 32)
    val small = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val density = LocalDensity.current
    val go by rememberUpdatedState(seek)
    val p = s.project
    val reading = s.reading
    Canvas(modifier.fillMaxWidth().height(tall.dp).semantics {
        contentDescription = label
        stateDescription = "${clock(s.position)} / ${clock(p.length)}"
        progressBarRangeInfo = ProgressBarRangeInfo(s.position.toFloat(), 0f..p.length.toFloat().coerceAtLeast(1f))
        setProgress { go(it.toLong()); true }
    }.pointerInput(s) {
        awaitEachGesture {
            val down = awaitFirstDown()
            fun px() = with(density) { s.zoom.dp.toPx() }
            fun timeAt(x: Float) = s.position + ((x - size.width / 2f) / px() * 1_000_000).toLong()
            fun xOf(t: Long) = size.width / 2f + (t - s.position) / 1_000_000f * px()
            val i = s.project.pieces.indexOfFirst { it.id == s.selected }
            val chosen = s.project.pieces.getOrNull(i)
            val edge = chosen?.let {
                val reach = 24.dp.toPx()
                val (left, right) = xOf(s.project.starts[i]) to xOf(s.project.starts[i + 1])
                if (abs(down.position.x - right) <= reach) true else if (abs(down.position.x - left) <= reach) false else null
            }
            var anchor = s.position
            var anchorX = down.position.x
            var moved = false
            var span = 0f
            // allungando il bordo di sinistra il resto scorre: il conto si fa da dove si è preso
            val scale = px()
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    val now = abs(pressed[0].position.x - pressed[1].position.x).coerceAtLeast(1f)
                    if (span > 0) s.zoom = (s.zoom * now / span).coerceIn(least(size.width / density.density, s.project.length), CLOSEST)
                    span = now
                    moved = true
                    event.changes.forEach { it.consume() }
                    continue
                }
                val c = pressed.first()
                if (span > 0) {
                    span = 0f
                    anchor = s.position
                    anchorX = c.position.x
                }
                if (!moved && abs(c.position.x - down.position.x) < viewConfiguration.touchSlop) continue
                moved = true
                c.consume()
                if (edge != null && chosen != null) {
                    val by = chosen.source(((c.position.x - down.position.x) / scale * 1_000_000).toLong())
                    s.run(if (edge) SoundCommands.trim(PIECE of chosen.id, END of chosen.end + by) else SoundCommands.trim(PIECE of chosen.id, START of chosen.start + by), live = true)
                } else go(anchor - ((c.position.x - anchorX) / px() * 1_000_000).toLong())
            }
            if (edge != null && moved) s.work.settle()
            else if (!moved) {
                val t = timeAt(down.position.x)
                val piece = s.project.pieces.getOrNull(s.project.at(t))?.takeIf { t in 0..s.project.length }
                s.selected = piece?.id?.takeIf { it != s.selected }
                s.markStart = null
                s.markEnd = null
            }
        }
    }) {
        reading.let { }
        val px = s.zoom.dp.toPx()
        fun x(t: Long) = size.width / 2f + (t - s.position) / 1_000_000f * px
        val top = 20.dp.toPx()
        val room = size.height - top
        val round = CornerRadius(8.dp.toPx())
        // i tempi, ogni tanto quanto ci sta
        val every = STEPS.first { it / 1_000_000f * px >= 64.dp.toPx() || it == STEPS.last() }
        var t = (s.position - (size.width / 2 / px * 1_000_000).toLong()).coerceAtLeast(0) / every * every
        while (t <= p.length && x(t) < size.width) {
            drawText(measurer.measure(clock(t), small), topLeft = Offset(x(t) + 3.dp.toPx(), 0f))
            drawRect(colors.outlineVariant, Offset(x(t), 0f), Size(1f, top))
            t += every
        }
        p.pieces.forEachIndexed { i, piece ->
            val (a, b) = x(p.starts[i]) to x(p.starts[i + 1])
            if (b < 0 || a > size.width) return@forEachIndexed
            val gap = if (b - a > 6.dp.toPx()) 1.dp.toPx() else 0f
            drawRoundRect(if (piece.id == s.selected) colors.primaryContainer else colors.surfaceContainerHighest, Offset(a + gap, top), Size(maxOf(b - a - gap * 2, 1f), room), round)
        }
        clipRect(top = top) { wave(p, maps, top + 6.dp.toPx(), room - 12.dp.toPx(), ::x) { if (it.id == s.selected) colors.onPrimaryContainer else colors.primary } }
        // quello che si sente sotto è una riga in fondo
        p.bed?.takeIf { it.at < p.length }?.let { bed ->
            val (a, b) = x(bed.at) to x(if (bed.repeat) p.length else minOf(p.length, bed.at + bed.total - bed.skip))
            drawRoundRect(colors.tertiary, Offset(a, size.height - 5.dp.toPx()), Size(maxOf(b - a, 1f), 4.dp.toPx()), CornerRadius(2.dp.toPx()))
        }
        for (r in pauses) {
            val (a, b) = x(r.first) to x(r.last)
            if (b < 0 || a > size.width) continue
            drawRect(colors.tertiary.copy(alpha = .28f), Offset(a, top), Size(b - a, room))
            for (at in listOf(a, b)) drawRect(colors.tertiary, Offset(at - 1, top), Size(2f, room))
        }
        val mark = s.span ?: s.markStart?.let { minOf(it, s.position)..maxOf(it, s.position) }
        if (mark != null) {
            val (a, b) = x(mark.first) to x(mark.last)
            drawRoundRect(colors.tertiary.copy(alpha = .28f), Offset(a, top), Size(b - a, room), round)
            drawRoundRect(colors.tertiary, Offset(a, top), Size(b - a, room), round, style = Stroke(2.dp.toPx()))
        }
        p.pieces.indexOfFirst { it.id == s.selected }.takeIf { it >= 0 }?.let { i ->
            val (a, b) = x(p.starts[i]) to x(p.starts[i + 1])
            val grip = 12.dp.toPx()
            for (left in listOf(a - grip / 2, b - grip / 2)) {
                drawRoundRect(colors.primary, Offset(left, top), Size(grip, room), CornerRadius(5.dp.toPx()))
                drawRoundRect(colors.onPrimary, Offset(left + grip / 2 - 1.dp.toPx(), top + room / 2 - 10.dp.toPx()), Size(2.dp.toPx(), 20.dp.toPx()), CornerRadius(2f))
            }
        }
        drawRect(colors.onSurface, Offset(size.width / 2 - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
    }
}

/** Il più lontano: tutto l'audio in [width] dp. */
internal fun least(width: Float, length: Long) = (width / (length / 1_000_000f).coerceAtLeast(.02f)).coerceAtMost(CLOSEST)

private val STEPS = listOf(100_000L, 200_000L, 500_000L, 1_000_000L, 2_000_000L, 5_000_000L, 10_000_000L, 30_000_000L, 60_000_000L, 300_000_000L, 600_000_000L, 1_800_000_000L)
