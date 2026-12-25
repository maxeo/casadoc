package net.maxeo.casadoc.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.neverEqualPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt

private val HANDLE = 56.dp
private val GAP = 34.dp

/**
 * La linguetta per scorrere in fretta un elenco lungo: compare scorrendo, si trascina, e intanto dice dove si è; lungo il bordo si leggono gli
 * anni o le iniziali. Va in un [Box] sopra la griglia. [lead] sono le voci in cima larghe quanto lo schermo; [mark] riceve la posizione dopo quelle.
 */
@Composable
fun FastScroller(state: LazyGridState, modifier: Modifier = Modifier, lead: Int = 0, mark: (Int) -> ScrollMark?) {
    val first by rememberUpdatedState(lead)
    val long by remember(state) { derivedStateOf { track(state, first)?.long == true } }
    if (long) Track(state, modifier, first, mark)
}

private fun track(state: LazyGridState, lead: Int): ScrollTrack? {
    val info = state.layoutInfo
    val body = info.visibleItemsInfo.filter { it.index >= lead }
    if (body.isEmpty()) return null
    val row = body.groupBy { it.row }.values.map { r -> r.maxOf { it.size.height } }.average().toFloat() + info.mainAxisItemSpacing
    val view = info.viewportSize.height - info.beforeContentPadding - info.afterContentPadding
    return if (row <= 0 || view <= 0) null else ScrollTrack(info.totalItemsCount, lead, body.maxOf { it.column } + 1, row, view.toFloat())
}

private fun fraction(state: LazyGridState, lead: Int): Float {
    if (!state.canScrollForward) return 1f
    val t = track(state, lead) ?: return 0f
    val height = state.layoutInfo.visibleItemsInfo.firstOrNull { it.index == state.firstVisibleItemIndex }?.size?.height ?: return 0f
    return t.fraction(t.lineOf(state.firstVisibleItemIndex) + (state.firstVisibleItemScrollOffset / height.coerceAtLeast(1).toFloat()).coerceAtMost(1f))
}

@Composable
private fun Track(state: LazyGridState, modifier: Modifier, lead: Int, mark: (Int) -> ScrollMark?) {
    // le misure di quando si è cominciato a trascinare: le righe non sono tutte alte uguali, e la linguetta scapperebbe da sotto il dito
    var held by remember { mutableStateOf<ScrollTrack?>(null) }
    var finger by remember { mutableFloatStateOf(0f) }
    var shown by remember { mutableStateOf(false) }
    var handle by remember { mutableStateOf<LayoutCoordinates?>(null, neverEqualPolicy()) }
    val busy = held != null || state.isScrollInProgress
    LaunchedEffect(busy) {
        if (!busy) delay(1500)
        shown = busy
    }
    BoxWithConstraints(modifier.fillMaxSize().clearAndSetSemantics { }) {
        val density = LocalDensity.current
        val range = with(density) { (maxHeight - HANDLE).toPx() }.coerceAtLeast(1f)
        val at = remember(state, lead) { derivedStateOf { if (held != null) finger else fraction(state, lead) } }
        held?.let { t ->
            val half = HANDLE / 2
            val here = with(density) { (at.value * range).toDp() } + half
            val marks = remember(t, mark) { groups(t, mark) }
            var last = (-1000).dp
            for ((f, text) in marks) {
                val y = with(density) { (f * range).toDp() } + half
                // quelle che si coprirebbero fra loro, o con l'etichetta, si saltano
                if (y - last < GAP) continue
                last = y
                if (abs((y - here).value) >= GAP.value + 6) Tag(text, MaterialTheme.typography.labelLarge, Modifier.align(Alignment.TopEnd).offset(y = y - 40.dp).padding(end = 72.dp))
            }
            mark(t.place(at.value).first - t.lead)?.let {
                Tag(it.label, MaterialTheme.typography.titleMedium, Modifier.align(Alignment.TopEnd).offset(y = here - 40.dp).padding(end = 72.dp), MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
            }
        }
        AnimatedVisibility(shown || held != null, Modifier.align(Alignment.TopEnd).absoluteOffset { IntOffset(0, (at.value * range).roundToInt()) },
            enter = fadeIn() + slideInHorizontally { it }, exit = fadeOut() + slideOutHorizontally { it }) {
            Surface(
                // al bordo Android aspetta il gesto «indietro»: qui no
                Modifier.systemGestureExclusion().onGloballyPositioned { handle = it }.pointerInput(state, lead, range) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        val from = fraction(state, lead)
                        // la linguetta si sposta sotto il dito: si guarda dov'è il dito sullo schermo, non di quanto si è mosso su di lei
                        val start = screenY(handle, down.position)
                        finger = from
                        held = track(state, lead)
                        try {
                            while (true) {
                                val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) break
                                finger = (from + (screenY(handle, change.position) - start) / range).coerceIn(0f, 1f)
                                held?.place(finger)?.let { (index, offset) -> state.requestScrollToItem(index, offset) }
                            }
                        } finally {
                            held = null
                        }
                    }
                }.size(48.dp, HANDLE),
                RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp), MaterialTheme.colorScheme.surfaceContainerHighest, shadowElevation = 4.dp,
            ) { Box(contentAlignment = Alignment.Center) { Icon(Icons.UpDown, null, Modifier.size(26.dp), if (held != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) } }
        }
    }
}

private fun screenY(handle: LayoutCoordinates?, at: Offset): Float = handle?.takeIf { it.isAttached }?.localToRoot(at)?.y ?: at.y

/** Dove comincia ogni gruppo, da 0 a 1. */
private fun groups(t: ScrollTrack, mark: (Int) -> ScrollMark?): List<Pair<Float, String>> = buildList {
    var before: String? = null
    for (i in 0 until t.total - t.lead) {
        val group = mark(i)?.group
        if (group != null && group != before) add(t.fraction(t.lineOf(i + t.lead).toFloat()) to group)
        before = group
    }
}

/** Una scritta sul bordo, a mezza altezza di uno spazio di 80 punti: così resta centrata anche coi caratteri grandi. */
@Composable
private fun Tag(text: String, style: TextStyle, modifier: Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainerHighest, content: Color = MaterialTheme.colorScheme.onSurface) =
    Box(modifier.height(80.dp), Alignment.CenterEnd) {
        Surface(Modifier.wrapContentHeight(), CircleShape, color, content, shadowElevation = 3.dp) { Text(text, Modifier.padding(horizontal = 14.dp, vertical = 5.dp), style = style, maxLines = 1) }
    }
