package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairSnap
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks

/** Lo scuro attorno al colore di quello che è scelto: si vede anche sul bianco, che un riquadro può avere di suo. */
internal val Edge = Color(0xFF04141C)

/** Le righe dove si aggancia quello che si trascina. */
private val Guide = Color(0xFFFFB300)

/** «Traccia B · nome · Da 0:00,8 a 0:05,0»; un nome lungo si accorcia in mezzo, così i tempi si leggono sempre. */
@Composable
private fun pieceText(track: String, name: String, from: Long, to: Long): String {
    val short = if (name.length <= LONGEST) name else name.take(LONGEST - 9) + "…" + name.takeLast(8)
    return listOf(track, short, stringResource(R.string.webedit_video_from_to, clock(from), clock(to))).joinToString(" · ")
}

private const val LONGEST = 28

/** Che cosa è scelto nella striscia; null se niente, o se è un tratto. */
@Composable
internal fun chosenText(s: EditorSession): String? {
    val p = s.project
    OverlayEdits.find(p, s.selectedOver)?.let { return pieceText(stringResource(R.string.over_track, shotLetter(it.track)), s.nameOf(it.file), it.at, it.until) }
    SoundEdits.find(p, s.selectedSound)?.let { return pieceText(stringResource(R.string.over_track_sound, it.track), if (it.recorded) stringResource(R.string.voice_name) else s.nameOf(it.file), it.at, it.until) }
    val clip = p.clips.getOrNull(s.selected) ?: return null
    val at = p.starts[s.selected]
    return pieceText(stringResource(R.string.over_track, tracks(clip.second != null)), s.nameOf(clip.file), at, at + clip.length)
}

/** Una ripresa a due camere sta su tutte e due. */
private fun tracks(both: Boolean) = if (both) "${shotLetter(0)} + ${shotLetter(Tracks.SECOND)}" else shotLetter(0)

/** In cima al pannello: il pezzo che si modifica, con la lettera e il colore che ha nella striscia. */
@Composable
internal fun PieceLine(s: EditorSession, place: PairPlace) = Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
    ShotBadge(place.upper)
    Text(pieceText(stringResource(R.string.over_track, if (place.free) shotLetter(place.upper) else tracks(true)), s.nameOf(if (place.free) place.other else place.first), place.whole.first, place.whole.last),
        style = MaterialTheme.typography.titleSmall)
}

/**
 * Sull'immagine, quello che è scelto: il contorno del colore della sua traccia, scuro fuori, le maniglie piene sugli angoli del riquadro e la targhetta con la
 * lettera e il nome. [look] null: una ripresa che prende tutto il fotogramma.
 */
@Composable
internal fun ChosenMarks(track: Int, name: String, look: PairLook?, geometry: PairGeometry, lines: PairSnap? = null) {
    val color = shotColor(track)
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            lines?.x?.let { drawLine(Guide, Offset(it * size.width, 0f), Offset(it * size.width, size.height), 2.dp.toPx()) }
            lines?.y?.let { drawLine(Guide, Offset(0f, it * size.height), Offset(size.width, it * size.height), 2.dp.toPx()) }
            if (look?.layout == PairLayout.HALVES) {
                val (a, b) = geometry.line(look).ends() ?: return@Canvas
                for ((ink, wide) in listOf(Edge to 8.dp, color to 4.dp)) drawLine(ink, Offset(a.x * size.width, a.y * size.height), Offset(b.x * size.width, b.y * size.height), wide.toPx())
                return@Canvas
            }
            val inset = look?.takeIf { it.layout == PairLayout.INSET }
            val rect = inset?.let(geometry::inset)
            val box = if (rect == null) Rect(Offset.Zero, size).deflate(3.dp.toPx()) else Rect(rect.left * size.width, rect.top * size.height, rect.right * size.width, rect.bottom * size.height)
            edged(box, color, if (inset == null) 0f else minOf(box.width, box.height) / 2 * geometry.radius(inset))
            if (rect != null) for (corner in listOf(box.topLeft, box.topRight, box.bottomLeft, box.bottomRight)) {
                drawCircle(Edge, 11.dp.toPx(), corner)
                drawCircle(color, 8.5f.dp.toPx(), corner)
            }
        }
        val rect = look?.takeIf { it.layout == PairLayout.INSET }?.let(geometry::inset)
        Row(Modifier.layout { measurable, limits ->
            val tag = measurable.measure(limits.copy(minWidth = 0, minHeight = 0))
            layout(limits.maxWidth, limits.maxHeight) {
                // sopra al suo riquadro; se lì non c'è posto sotto, e se no dentro
                val below = (rect?.bottom ?: 1f) * limits.maxHeight + 14.dp.toPx()
                val top = (rect?.top ?: 0f) * limits.maxHeight
                val above = top - tag.height - 14.dp.roundToPx()
                tag.place(((rect?.left ?: 0f) * limits.maxWidth).toInt().coerceIn(4, maxOf(4, limits.maxWidth - tag.width - 4)),
                    (if (above >= 0) above else if (below + tag.height <= limits.maxHeight) below else top + 14.dp.toPx()).toInt().coerceIn(4, maxOf(4, limits.maxHeight - tag.height - 4)))
            }
        }.background(Edge, RoundedCornerShape(8.dp)).border(1.5f.dp, color, RoundedCornerShape(8.dp)).padding(start = 3.dp, top = 3.dp, end = 8.dp, bottom = 3.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            ShotBadge(track)
            Text(name, Modifier.widthIn(max = 160.dp), Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Il contorno di quello che è scelto: [color], con lo scuro fuori e un filo dentro. */
internal fun DrawScope.edged(box: Rect, color: Color, radius: Float) {
    val round = CornerRadius(radius)
    drawRoundRect(Edge, box.topLeft, box.size, round, Stroke(7.5f.dp.toPx()))
    drawRoundRect(color, box.topLeft, box.size, round, Stroke(4.dp.toPx()))
}
