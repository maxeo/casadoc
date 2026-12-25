package net.maxeo.casadoc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.PdfPages
import kotlin.math.abs
import kotlin.math.roundToInt

/** Dove si è in un PDF che scorre dall'alto in basso: la riga delle pagine, quanto è ingrandita e quanto è spostata di lato. */
class PdfScrollState(val list: LazyListState) {
    var scale by mutableFloatStateOf(1f)
        internal set
    internal var side by mutableFloatStateOf(0f)
    internal var width = 1
    internal var moving: Job? = null

    /** La pagina che sta in mezzo allo schermo. */
    val page by derivedStateOf {
        val info = list.layoutInfo
        val middle = (info.viewportStartOffset + info.viewportEndOffset) / 2
        info.visibleItemsInfo.minByOrNull { if (middle in it.offset..it.offset + it.size) 0 else minOf(abs(it.offset - middle), abs(it.offset + it.size - middle)) }?.index ?: list.firstVisibleItemIndex
    }

    internal fun shift(by: Float) {
        val limit = width * (scale - 1) / 2
        side = (side + by).coerceIn(-limit, limit)
    }

    /** Ingrandisce tenendo fermo il punto [around]. */
    internal fun zoom(to: Float, around: Offset) {
        val next = to.coerceIn(1f, LARGEST)
        val by = next / scale
        if (by == 1f) return
        val info = list.layoutInfo
        val y = around.y + info.viewportStartOffset
        val under = info.visibleItemsInfo.lastOrNull { it.offset <= y } ?: info.visibleItemsInfo.firstOrNull()
        val x = around.x - width / 2f
        scale = next
        side = (side - x) * by + x
        shift(0f)
        if (under != null) list.requestScrollToItem(under.index, ((y - under.offset) * by - y).roundToInt())
    }

    internal companion object {
        const val LARGEST = 6f
    }
}

/**
 * Le pagine di un PDF una sotto l'altra, da scorrere e ingrandire tutte insieme. [bars] è lo spazio sopra e sotto coperto dalle barre;
 * [overlay] disegna sopra una pagina, [onTap] e [onHold] ricevono la pagina e il punto toccato in parti della pagina.
 */
@Composable
fun PdfScroll(pages: PdfPages, title: String, state: PdfScrollState, bars: PaddingValues, overlay: DrawScope.(Int) -> Unit, onHold: (Int, Offset) -> Unit, onTap: (Int?, Offset) -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val width = maxWidth
    state.width = constraints.maxWidth
    // finché non si sanno le misure di tutte si suppongono come la prima
    val shapes by produceState(emptyList<Float>(), pages) {
        withContext(Dispatchers.IO) {
            val out = ArrayList<Float>()
            for (i in 0 until pages.count) {
                out += pages.size(i)?.let { it.height.toFloat() / it.width } ?: out.firstOrNull() ?: 1.414f
                if (i == 0 || i % 200 == 199 || i == pages.count - 1) value = out.toList()
            }
        }
    }
    val tapped by rememberUpdatedState(onTap)
    val held by rememberUpdatedState(onHold)
    if (shapes.isEmpty()) return@BoxWithConstraints Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) }

    fun toggle(at: Offset) {
        val from = state.scale
        val to = if (from > 1.01f) 1f else 2.5f
        state.moving?.cancel()
        state.moving = scope.launch { Animatable(from).animateTo(to) { state.zoom(value, at) } }
    }
    LazyColumn(
        Modifier.fillMaxSize().clipToBounds()
            // fuori dalle pagine
            .pointerInput(state) { detectTapGestures(onDoubleTap = ::toggle) { tapped(null, Offset.Zero) } }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    state.moving?.cancel()
                    val speed = VelocityTracker()
                    var gone = Offset.Zero
                    var fingers = 1
                    var dragging = false
                    do {
                        // prima delle pagine: superata la soglia non è più un tocco
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed > 0 && pressed != fingers) speed.resetTracking()
                        if (pressed > 0) fingers = pressed
                        if (pressed == 1) event.changes.first { it.pressed }.let(speed::addPointerInputChange)
                        val pan = event.calculatePan()
                        gone += pan
                        if (pressed > 1 || gone.getDistance() > viewConfiguration.touchSlop) dragging = true
                        if (dragging && pressed > 0) {
                            if (pressed > 1) event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified }?.let { state.zoom(state.scale * event.calculateZoom(), it) }
                            state.shift(pan.x)
                            state.list.dispatchRawDelta(-pan.y)
                        }
                        if (dragging) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (dragging && fingers == 1) {
                        val v = speed.calculateVelocity()
                        state.moving = scope.launch {
                            if (state.scale > 1.01f) launch {
                                var last = 0f
                                AnimationState(0f, v.x).animateDecay(splineBasedDecay(density)) {
                                    state.shift(value - last)
                                    last = value
                                }
                            }
                            state.list.scroll {
                                var last = 0f
                                AnimationState(0f, -v.y).animateDecay(splineBasedDecay(density)) {
                                    val by = value - last
                                    last = value
                                    // arrivati in fondo non c'è più niente da scorrere
                                    if (abs(by - scrollBy(by)) > 0.5f) cancelAnimation()
                                }
                            }
                        }
                    }
                }
            },
        state.list, bars, verticalArrangement = Arrangement.spacedBy(GAP, Alignment.CenterVertically), userScrollEnabled = false,
    ) {
        items(pages.count) { i ->
            // quella che si guarda è molto più fitta, così ingrandendola resta nitida
            val picture by rememberPage(pages, i, if (state.page == i && !state.list.isScrollInProgress) 4000 else 1600)
            val bitmap = picture?.bitmap
            val shape = shapes.getOrElse(i) { shapes[0] }
            val w: Dp = width * state.scale
            val h: Dp = w * shape
            Box(Modifier.fillMaxWidth().height(h).wrapContentSize(unbounded = true)) {
                Canvas(Modifier.requiredSize(w, h).offset { IntOffset(state.side.roundToInt(), 0) }.semantics {
                    contentDescription = tr(R.string.pdf_page_named, i + 1, title)
                    role = Role.Image
                }.pointerInput(state, i) {
                    fun part(at: Offset) = Offset(at.x / size.width, at.y / size.height)
                    // il doppio tocco è in misure della pagina: serve il punto sullo schermo
                    fun onScreen(at: Offset): Offset {
                        val info = state.list.layoutInfo
                        val top = info.visibleItemsInfo.firstOrNull { it.index == i }?.offset ?: 0
                        return Offset(at.x + state.side - (size.width - state.width) / 2f, at.y + top - info.viewportStartOffset)
                    }
                    detectTapGestures(onDoubleTap = { toggle(onScreen(it)) }, onLongPress = { held(i, part(it)) }) { tapped(i, part(it)) }
                }) {
                    if (bitmap == null) drawRect(Color.White.copy(alpha = if (picture == null) 0.9f else 0.2f))
                    else {
                        drawImage(bitmap, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), filterQuality = FilterQuality.Medium)
                        overlay(i)
                    }
                }
                if (picture == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else if (bitmap == null) Text(stringResource(R.string.pdf_page_unreadable), Modifier.align(Alignment.Center), Color.White)
            }
        }
    }
}

private val GAP = 8.dp
