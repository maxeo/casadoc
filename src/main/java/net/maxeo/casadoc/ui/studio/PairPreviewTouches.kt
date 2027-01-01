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
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.PairDivider
import net.maxeo.casadoc.ui.pairTouches
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairTarget
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.drag
import net.maxeo.casadoc.video.target
import kotlin.math.roundToInt
import net.maxeo.casadoc.studio.VideoCommands.PIECE
import net.maxeo.casadoc.studio.VideoCommands.FROM
import net.maxeo.casadoc.studio.VideoCommands.TO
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
 * Le due camere sotto le dita, coi gesti della fotocamera. Fuori dal loro spazio si toccano solo il riquadro e la linea, e lo aprono; dentro, il
 * tocco sul riquadro porta ad «Aspetto».
 */
@Composable
internal fun PairPreviewTouches(editing: PairEditing, place: PairPlace, sources: Sources, aspect: Float) {
    val look = editing.look ?: return
    var active by remember { mutableStateOf<PairTarget?>(null) }
    val geometry = remember(aspect) { PairGeometry(aspect) }
    val aspects by produceState(listOf(aspect, aspect), place.first, place.other, place.composed, place.firstPose, place.otherPose, aspect) {
        value = withContext(Dispatchers.IO) {
            listOf(place.firstPose.aspect(sources.aspect(place.first)).takeIf { !place.composed } ?: aspect, place.otherPose.aspect(sources.aspect(place.other)) ?: aspect)
        }
    }
    DisposableEffect(editing) { onDispose { editing.settle(commit = false) } }
    val views = stringResource(R.string.studio_two_views)
    val moves = if (look.layout != PairLayout.INSET) emptyList() else listOf(
        R.string.pair_left to (-STEP to 0f), R.string.pair_right to (STEP to 0f), R.string.pair_up to (0f to -STEP), R.string.pair_down to (0f to STEP),
    ).map { (label, step) ->
        CustomAccessibilityAction(stringResource(label)) {
            editing.apply { p -> VideoCommands.look(PIECE of p.id, FROM of p.span.start, TO of p.span.end, WAS of p.look, LOOK of geometry.moveInset(p.look, step.first, step.second)) }
            true
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds().semantics {
        contentDescription = views
        if (editing.open) customActions = moves else onClick { editing.enter(); true }
    }.pairTouches(
        hit = { point, reach -> geometry.target(look, point, reach)?.takeIf { editing.open || it !is PairTarget.Shot } },
        tap = { target, _ ->
            if (!editing.open) editing.enter()
            else if (target == PairTarget.Inset) editing.styling = true
        },
        press = { active = it },
        drag = { target, step ->
            val start = editing.look
            if (start != null) {
                val next = geometry.drag(start, target, aspects::get, step)
                if (next != start) editing.attempt(next)
            }
        },
        finish = { commit ->
            if (commit) editing.draft?.let { editing.attempt(geometry.settled(it)) }
            editing.settle(commit)
            // chi sposta senza aver aperto vede subito quanto dura la modifica, e può cambiarla
            if (commit && !editing.open) editing.enter()
        },
    )) {
        val target = active
        if (look.layout == PairLayout.HALVES) PairDivider(geometry, look, target == PairTarget.Line)
        val index = when (target) {
            PairTarget.Inset -> if (look.swapped) 0 else 1
            is PairTarget.Shot -> target.index.takeIf { editing.open }
            PairTarget.Line, null -> null
        } ?: return@BoxWithConstraints
        val rect = geometry.slot(look, index) ?: return@BoxWithConstraints
        val rounding = if (target == PairTarget.Inset) (geometry.radius(look) * 50).roundToInt() else 0
        // il riquadro può essere più grande del video: la misura non si riduce, e quello che esce si taglia
        Box(Modifier.absoluteOffset(maxWidth * (rect.x - .5f), maxHeight * (rect.y - .5f)).align(Alignment.Center)
            .requiredSize(maxWidth * rect.width, maxHeight * rect.height).border(2.dp, shotColor(place.shot(index)), RoundedCornerShape(rounding)))
        ShotBadge(place.shot(index), Modifier.absoluteOffset((maxWidth * rect.left + 6.dp).coerceIn(6.dp, maxOf(6.dp, maxWidth - 28.dp)),
            (maxHeight * rect.top + 6.dp).coerceIn(6.dp, maxOf(6.dp, maxHeight - 28.dp))))
    }
}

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
