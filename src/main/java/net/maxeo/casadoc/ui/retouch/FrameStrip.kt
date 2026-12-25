package net.maxeo.casadoc.ui.retouch

import android.media.MediaMetadataRetriever
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.VideoEditing
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private const val FRAMES = 10

/** I fotogrammi del video in fila, coi due bordi da trascinare. Per TalkBack ci sono i pulsanti sotto, che dicono gli stessi tempi. */
@Composable
internal fun FrameStrip(editing: VideoEditing, position: Long, onMove: (end: Boolean, to: Long) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val frames = remember(editing) { mutableStateListOf<ImageBitmap?>() }
    LaunchedEffect(editing) {
        withContext(Dispatchers.IO) {
            val r = MediaMetadataRetriever()
            try {
                r.setDataSource(editing.target.file.path)
                for (i in 0 until FRAMES) {
                    ensureActive()
                    // il fotogramma chiave più vicino basta, ed è subito pronto
                    val b = r.getScaledFrameAtTime(editing.source.length * (2 * i + 1) / (2 * FRAMES), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 240, 240)
                    frames += b?.asImageBitmap()
                }
            } catch (e: RuntimeException) {
                // senza fotogrammi restano i bordi e i tempi
            } finally {
                r.release()
            }
        }
    }
    val move by rememberUpdatedState(onMove)
    val color = MaterialTheme.colorScheme.primary
    val length = editing.source.length
    Canvas(Modifier.fillMaxWidth().height(64.dp).systemGestureExclusion().clearAndSetSemantics { }.pointerInput(editing) {
        val edge = 14.dp.toPx()
        val track = size.width - 2 * edge
        fun at(time: Long) = edge + track * time / length
        awaitEachGesture {
            val down = awaitFirstDown()
            val r = editing.range
            val (a, b) = abs(down.position.x - at(r.start) + edge / 2) to abs(down.position.x - at(r.end) - edge / 2)
            if (minOf(a, b) > 36.dp.toPx()) return@awaitEachGesture
            down.consume()
            val end = b < a
            // il dito tiene il bordo dove l'ha preso, senza farlo saltare
            val gap = at(if (end) r.end else r.start) - down.position.x
            horizontalDrag(down.id) {
                it.consume()
                move(end, ((it.position.x + gap - edge) / track * length).toLong())
            }
        }
    }) {
        val edge = 14.dp.toPx()
        val track = size.width - 2 * edge
        val cell = track / FRAMES
        fun at(time: Long) = edge + track * time / length
        frames.forEachIndexed { i, f ->
            if (f == null) return@forEachIndexed
            val left = edge + cell * i
            val zoom = max(cell / f.width, size.height / f.height)
            clipRect(left, 0f, left + cell, size.height) {
                drawImage(f, dstOffset = IntOffset((left + (cell - f.width * zoom) / 2).roundToInt(), ((size.height - f.height * zoom) / 2).roundToInt()), dstSize = IntSize((f.width * zoom).roundToInt(), (f.height * zoom).roundToInt()))
            }
        }
        val from = at(editing.range.start)
        val to = at(editing.range.end)
        val shade = Color.Black.copy(alpha = 0.65f)
        drawRect(shade, Offset(edge, 0f), Size(from - edge, size.height))
        drawRect(shade, Offset(to, 0f), Size(size.width - edge - to, size.height))
        val thick = 3.dp.toPx()
        drawRect(color, Offset(from, 0f), Size(to - from, thick))
        drawRect(color, Offset(from, size.height - thick), Size(to - from, thick))
        for (x in listOf(from - edge, to)) {
            drawRoundRect(color, Offset(x, 0f), Size(edge, size.height), CornerRadius(5.dp.toPx()))
            drawLine(Color.Black, Offset(x + edge / 2, size.height * 0.35f), Offset(x + edge / 2, size.height * 0.65f), 2.dp.toPx())
        }
        val x = at(position.coerceIn(editing.range.start, editing.range.end))
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 2.dp.toPx())
    }
}
