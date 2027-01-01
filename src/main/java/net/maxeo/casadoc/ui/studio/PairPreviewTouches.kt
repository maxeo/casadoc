package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.PairDivider
import net.maxeo.casadoc.ui.pairTouches
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.ui.percent
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairRect
import net.maxeo.casadoc.video.PairSnap
import net.maxeo.casadoc.video.PairTarget
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.corner
import net.maxeo.casadoc.video.drag
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.seenAt
import net.maxeo.casadoc.video.target
import kotlin.math.hypot
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.PLACE
import net.maxeo.casadoc.studio.VideoCommands.WAS
import net.maxeo.casadoc.studio.VideoCommands.LOOK
import net.maxeo.casadoc.studio.VideoCommands

/** I colori delle tracce video nell'editor: uguali nelle strisce, nei pulsanti e nel bordo mentre si tocca. Nel video non ci sono. */
@Composable
internal fun shotColor(index: Int) = when (index) {
    0 -> MaterialTheme.colorScheme.primary
    1 -> MaterialTheme.colorScheme.tertiary
    // girando di un angolo aureo due vicine non si somigliano mai, quante che siano
    else -> Color.hsl((95 + (index - 2) * 137.5f) % 360, .7f, .72f)
}

@Composable
internal fun onShotColor(index: Int) = when (index) {
    0 -> MaterialTheme.colorScheme.onPrimary
    1 -> MaterialTheme.colorScheme.onTertiary
    else -> Color.Black
}

internal fun shotLetter(index: Int) = Tracks.letter(index)

/**
 * I pezzi sotto le dita, coi gesti della fotocamera. Un tocco sceglie quello più in alto, un altro lì stesso quello sotto; riquadri e linee si spostano senza
 * sceglierli prima. Nello spazio delle due camere si sistemano anche le riprese, e il tocco sul riquadro porta ad «Aspetto». [behind]: dopo un salto, l'istante
 * dell'immagine che si vede ancora; [before]: dopo una modifica, il montaggio com'è lì. Il contorno la aspetta.
 */
@Composable
internal fun PictureTouches(s: EditorSession, editing: PairEditing, sources: Sources, aspect: Float, behind: Long?, before: VideoProject?) {
    val place = editing.place
    val look = editing.look
    var active by remember { mutableStateOf<PairTarget?>(null) }
    // il pezzo preso dal gesto, e dove si era toccato l'ultima volta
    var taken by remember { mutableStateOf<String?>(null) }
    var last by remember { mutableStateOf<PairPoint?>(null) }
    // dov'è davvero il dito, senza lo scatto: se no dal centro non si uscirebbe più
    var free by remember { mutableStateOf<PairLook?>(null) }
    var lines by remember { mutableStateOf<PairSnap?>(null) }
    val geometry = remember(aspect) { PairGeometry(aspect) }
    val aspects = shotShapes(place, sources, aspect)
    DisposableEffect(editing) { onDispose { editing.settle(commit = false) } }
    val preview = stringResource(R.string.webedit_video_preview)
    val moves = if (look?.layout != PairLayout.INSET) emptyList() else listOf(
        R.string.pair_left to (-STEP to 0f), R.string.pair_right to (STEP to 0f), R.string.pair_up to (0f to -STEP), R.string.pair_down to (0f to STEP),
    ).map { (label, step) ->
        CustomAccessibilityAction(stringResource(label)) {
            editing.apply { p -> VideoCommands.look(PIECE of p.id, PLACE of p.at, WAS of p.look, LOOK of geometry.moveInset(p.look, step.first, step.second)) }
            true
        }
    }
    fun pile(point: PairPoint) = if (point !in PairRect.FULL) emptyList() else s.project.seenAt(minOf(s.position, s.project.length - 1), point, geometry)
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().semantics {
        contentDescription = preview
        customActions = moves
    }.pairTouches(
        hit = hit@{ point, reach ->
            taken = null
            // quello scelto viene prima degli altri, anche se sta sotto
            if (look != null) {
                if (geometry.corner(look, point, reach)) return@hit PairTarget.Corner
                geometry.target(look, point, reach)?.let { if (editing.open && pile(point).firstOrNull()?.inset != true || it !is PairTarget.Shot) return@hit it }
            }
            if (s.markStart != null) return@hit null
            val top = pile(point).firstOrNull() ?: return@hit null
            taken = top.id
            if (top.inset) PairTarget.Inset else PairTarget.Shot(0)
        },
        tap = tap@{ target, point ->
            if (editing.open) {
                val other = taken
                if (other == null) { if (target == PairTarget.Inset) editing.styling = true } else pile(point).find { it.id == other }?.let { editing.enter(it.track) }
                return@tap
            }
            if (s.markStart != null) return@tap
            val all = pile(point)
            val again = last?.let { hypot((it.x - point.x) * aspect, it.y - point.y) < SAME } == true
            last = point
            val now = all.indexOfFirst { it.id == place?.id || s.project.clips.getOrNull(s.selected)?.id == it.id }
            all.getOrNull(if (again && now >= 0) (now + 1) % all.size else 0)?.let { editing.pick(it.id) }
        },
        press = { active = it },
        drag = drag@{ target, step ->
            val other = taken
            if (other != null) {
                // le riprese intere non si spostano
                if (target !is PairTarget.Inset) return@drag
                taken = null
                if (editing.open) pile(step.at).find { it.id == other }?.let { editing.enter(it.track) } else editing.pick(other)
            }
            if (target is PairTarget.Shot && !editing.open) return@drag
            val start = free ?: editing.look ?: return@drag
            val next = geometry.drag(start, target, aspects::get, step)
            if (next == start) return@drag
            free = next
            lines = if (target is PairTarget.Inset && s.snap) geometry.snapped(next) else null
            editing.attempt(lines?.look ?: next)
        },
        finish = { commit ->
            free = null
            lines = null
            if (commit) editing.draft?.let { editing.attempt(geometry.settled(it)) }
            editing.settle(commit)
        },
    )) {
        if (place == null || look == null) {
            // un pezzo di A senza altre riprese
            val index = Edits.clipAt(s.project, s.position)
            if (index >= 0 && index == s.selected) ChosenMarks(0, s.nameOf(s.project.clips[index].file), null, geometry)
            return@BoxWithConstraints
        }
        // mentre si trascina, al posto del nome c'è la misura o dov'è il centro
        val measure = if (free == null) null else if (active == PairTarget.Corner) percent(look.size) else if (active == PairTarget.Inset) "${percent(look.x)} · ${percent(look.y)}" else null
        val seen = when {
            editing.draft != null -> look
            before != null -> before.lookOn(place.upper, behind ?: s.position)
            behind != null -> place.lookAt(behind)
            else -> look
        } ?: return@BoxWithConstraints
        ChosenMarks(place.upper, measure ?: s.nameOf(place.other), seen, geometry, lines)
        val target = active
        if (seen.layout == PairLayout.HALVES) PairDivider(geometry, seen, target == PairTarget.Line)
        // sistemando una ripresa si vede quale
        val index = (target as? PairTarget.Shot)?.index?.takeIf { editing.open && taken == null } ?: return@BoxWithConstraints
        val rect = geometry.slot(look, index) ?: return@BoxWithConstraints
        Box(Modifier.absoluteOffset(maxWidth * (rect.x - .5f), maxHeight * (rect.y - .5f)).align(Alignment.Center)
            .requiredSize(maxWidth * rect.width, maxHeight * rect.height).border(2.dp, shotColor(place.shot(index))))
        ShotBadge(place.shot(index), Modifier.absoluteOffset((maxWidth * rect.left + 6.dp).coerceIn(6.dp, maxOf(6.dp, maxWidth - 28.dp)),
            (maxHeight * rect.top + 6.dp).coerceIn(6.dp, maxOf(6.dp, maxHeight - 28.dp))))
    }
}

/** L'aspetto di quello che c'è sulla traccia [track] all'istante [at]. */
private fun VideoProject.lookOn(track: Int, at: Long): PairLook? {
    val time = minOf(at, length - 1)
    OverlayEdits.at(this, time, track)?.let { return it.lookAt(it.fileAt(time - it.at).coerceIn(it.start, it.end - 1)) }
    val index = Edits.clipAt(this, time)
    return clips.getOrNull(index)?.second?.takeIf { track == Tracks.SECOND }?.lookAt(Edits.fileTime(this, index, time))
}

/** La forma delle due riprese di [place] in un video di forma [aspect], senza le bande nere. */
@Composable
internal fun shotShapes(place: PairPlace?, sources: Sources, aspect: Float): List<Float> {
    val shapes by produceState(listOf(aspect, aspect), place?.first, place?.other, place?.composed, place?.firstPose, place?.otherPose, aspect) {
        if (place != null) value = withContext(Dispatchers.IO) {
            listOf(place.firstPose.aspect(sources.aspect(place.first)).takeIf { !place.composed } ?: aspect, place.otherPose.aspect(sources.aspect(place.other)) ?: aspect)
        }
    }
    return shapes
}

/** Due tocchi così vicini, in altezze del fotogramma, sono nello stesso punto. */
private const val SAME = .06f

/** La lettera della ripresa sul suo colore. */
@Composable
internal fun ShotBadge(index: Int, modifier: Modifier = Modifier) =
    Box(modifier.size(22.dp).background(shotColor(index), RoundedCornerShape(6.dp)), contentAlignment = Alignment.Center) {
        // la lettera sta nel suo quadretto anche coi caratteri grandi
        val scale = LocalDensity.current.fontScale
        Text(shotLetter(index), color = onShotColor(index), fontWeight = FontWeight.Bold, fontSize = (14 / scale).sp, lineHeight = (18 / scale).sp)
    }

/** Di quanto si sposta il riquadro con le azioni di TalkBack. */
private const val STEP = .1f
