package net.maxeo.casadoc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.splineBasedDecay
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.animateScrollBy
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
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
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.Area
import net.maxeo.casadoc.pdf.PdfPages
import kotlin.math.abs
import kotlin.math.roundToInt

/** Dove si è in un PDF che scorre dall'alto in basso: la riga delle pagine, quanto è ingrandita e quanto è spostata di lato. */
class PdfScrollState(val list: LazyListState) : PdfSight {
    var scale by mutableFloatStateOf(1f)
        internal set
    internal var side by mutableFloatStateOf(0f)
    internal var width = 1
    internal var moving: Job? = null

    /** Quanto è alta, rispetto alla larghezza, ogni pagina già misurata; le altre si suppongono come la prima ([usual]). */
    internal val shapes = mutableStateMapOf<Int, Float>()
    internal var usual by mutableStateOf<Float?>(null)
    internal var pages: PdfPages? = null

    internal fun shape(page: Int) = shapes[page] ?: usual ?: A4

    /** Misura la pagina [index]; se cambia l'altezza di quella tagliata in cima allo schermo, quello che si guarda non si muove. */
    internal suspend fun measure(pages: PdfPages, index: Int) {
        val size = withContext(Dispatchers.IO) { pages.size(index) }
        val old = shape(index)
        val next = size?.let { it.height.toFloat() / it.width } ?: usual ?: A4
        if (next == old) {
            shapes[index] = next
            return
        }
        val info = list.layoutInfo
        val first = info.visibleItemsInfo.firstOrNull { it.index == list.firstVisibleItemIndex }
        val gone = list.firstVisibleItemScrollOffset
        shapes[index] = next
        if (first?.index != index || gone <= 0) return
        val grown = first.size * (next / old - 1)
        // se sotto si vede altro resta ferma la sua fine, se no il punto che si sta guardando
        val by = if (first.offset + first.size < info.viewportEndOffset) grown else grown * gone / first.size
        withFrameNanos { }
        list.dispatchRawDelta(by)
    }

    /** Dov'è sullo schermo la pagina [page], se si vede. */
    internal fun spot(page: Int): PageSpot? {
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == page } ?: return null
        return PageSpot(across(0f), (item.offset - info.viewportStartOffset).toFloat(), width * scale, item.size.toFloat(), width, info.viewportSize.height)
    }

    // finché un dito trascina o le pagine vanno da sé dopo che lo si è tolto
    internal var held by mutableStateOf(false)
    override var moves by mutableIntStateOf(0)
        internal set
    override val idle get() = !held && !list.isScrollInProgress
    override val top get() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.offset + it.size > 0 }?.let { it.index to (-it.offset.toFloat() / it.size).coerceAtLeast(0f) } ?: (page to 0f)

    // le barre sopra e sotto non contano: lo spazio che si vede comincia dopo la prima
    private fun across(x: Float) = width / 2f + side + (x - 0.5f) * width * scale

    override fun sees(page: Int, area: Area): Boolean {
        val info = list.layoutInfo
        val item = info.visibleItemsInfo.firstOrNull { it.index == page } ?: return false
        val low = item.offset + item.size * area.bottom
        return item.offset + item.size * area.top >= -1 && low <= info.viewportEndOffset + 1 && (scale < 1.01f || across(area.left) >= -1 && across(area.right).let { it <= width + 1 || area.right - area.left > 1 / scale })
    }

    override suspend fun show(page: Int, area: Area, whole: Area) = coroutineScope {
        moved()
        // il punto dentro la pagina viene giusto solo con le sue misure
        if (page !in shapes) pages?.let {
            measure(it, page)
            withFrameNanos { }
        }
        val job = launch {
            val height = list.layoutInfo.viewportEndOffset
            val item = list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == page }
            val size = item?.size?.toFloat() ?: (width * scale * shape(page))
            val y = (if ((whole.bottom - whole.top) * size < height * 0.65f) whole.top else area.top) * size - height * 0.2f
            if (scale > 1.01f && !(across(area.left) >= 0 && across(area.right) <= width)) shift(width * 0.1f - across(area.left))
            if (item == null) list.scrollToItem(page, y.roundToInt()) else list.animateScrollBy(item.offset + y)
        }
        // un dito sullo schermo lo ferma
        moving = job
        job.join()
    }

    /** La pagina a cui si è voluti andare: vicino al fondo non arriva in cima allo schermo, ma finché non ci si sposta è quella che si guarda. */
    private var chosen by mutableStateOf<Int?>(null)

    /** La pagina che si sta guardando. */
    val page by derivedStateOf {
        val info = list.layoutInfo
        val rows = info.visibleItemsInfo
        // le barre coprono le pagine sopra e sotto
        val end = info.viewportEndOffset - info.afterContentPadding
        if (rows.isEmpty()) list.firstVisibleItemIndex
        else chosen?.takeIf { c -> rows.any { it.index == c && it.offset < end && it.offset + it.size > 0 } }
            ?: rows[watched(rows.map { it.offset..it.offset + it.size }, end, !list.canScrollBackward, !list.canScrollForward)].index
    }

    suspend fun goTo(page: Int) {
        chosen = page
        list.scrollToItem(page)
    }

    /** Ci si sposta col dito o seguendo la lettura: conta di nuovo quello che si vede. */
    internal fun moved() {
        chosen = null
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
        const val A4 = 1.414f

        /**
         * Quale delle pagine [rows], coi loro bordi sopra e sotto, si guarda in uno schermo che va da 0 a [end]: in cima al documento la prima, in
         * fondo l'ultima, se no quella che si vede di più. Fra due che si vedono quasi uguali è la più in alto: un piccolo spostamento non la cambia.
         */
        fun watched(rows: List<IntRange>, end: Int, top: Boolean, bottom: Boolean): Int {
            if (top) return 0
            if (bottom) return rows.lastIndex
            // mentre sale la tastiera può non restare posto per nessuna
            val seen = rows.map { (minOf(it.last, end) - maxOf(it.first, 0)).coerceAtLeast(0) }
            return seen.indexOfFirst { it >= seen.max() * 0.9f }
        }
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
    state.pages = pages
    // le misure si chiedono pagina per pagina, quando serve: tutte insieme, in un documento lungo, costano secondi e centinaia di MB
    LaunchedEffect(pages) {
        state.usual = withContext(Dispatchers.IO) { pages.size(0) }?.let { it.height.toFloat() / it.width } ?: PdfScrollState.A4
    }
    val details = remember(pages) { PdfDetails(pages) }
    val tapped by rememberUpdatedState(onTap)
    val held by rememberUpdatedState(onHold)
    if (state.usual == null) return@BoxWithConstraints Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator(color = Color.White) }

    fun toggle(at: Offset) {
        val from = state.scale
        val to = if (from > 1.01f) 1f else 2.5f
        state.moving?.cancel()
        state.moves++
        state.moved()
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
                        if (!dragging && (pressed > 1 || gone.getDistance() > viewConfiguration.touchSlop)) {
                            dragging = true
                            state.held = true
                            state.moved()
                        }
                        if (dragging && pressed > 0) {
                            if (pressed > 1) event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified }?.let { state.zoom(state.scale * event.calculateZoom(), it) }
                            state.shift(pan.x)
                            state.list.dispatchRawDelta(-pan.y)
                        }
                        if (dragging) event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (!dragging) return@awaitEachGesture
                    state.moves++
                    state.held = false
                    if (fingers == 1) {
                        val v = speed.calculateVelocity()
                        state.moving = scope.launch(start = CoroutineStart.UNDISPATCHED) {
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
            LaunchedEffect(pages, i) { state.measure(pages, i) }
            val shape = state.shape(i)
            // quella che si guarda è fitta quanto lo schermo, le vicine meno; si disegna quando se ne sa la forma
            val sharp = PdfTiles.sharp(shape, state.width)
            val picture by rememberPage(pages, i, if (i !in state.shapes) 0 else if (state.page == i && !state.list.isScrollInProgress) sharp else minOf(sharp, PdfTiles.NEAR))
            val bitmap = picture?.bitmap
            LaunchedEffect(details, i) { details.follow(i, { state.spot(i) }) { picture?.bitmap?.let { maxOf(it.width, it.height) } ?: 0 } }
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
                        val room = IntSize(size.width.roundToInt(), size.height.roundToInt())
                        // grande giusta si mette punto su punto: stirarla anche di uno sfoca
                        val exact = bitmap.width - room.width in 0..1 && bitmap.height - room.height in 0..1
                        drawImage(bitmap, dstSize = if (exact) IntSize(bitmap.width, bitmap.height) else room, filterQuality = FilterQuality.Medium)
                        with(details) { draw(i) }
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
