package net.maxeo.casadoc.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateDecay
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import net.maxeo.casadoc.pdf.Area
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln

/** Quanto e dove si è ingrandita un'immagine larga [shape] punti, che a ingrandimento 1 sta tutta nel riquadro [size]. */
class ZoomState {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var size by mutableStateOf(IntSize.Zero)
    var shape by mutableStateOf(Size.Zero)

    /** Quarti di giro in senso orario: gira la vista, non il file. */
    var quarters by mutableIntStateOf(0)
        private set
    private var moving by mutableStateOf<Job?>(null)

    /** Quante volte l'ha mossa chi guarda, e se la sta muovendo adesso. */
    var drags by mutableIntStateOf(0)
    var busy by mutableStateOf(false)

    private val turned get() = if (quarters % 2 == 0) shape else Size(shape.height, shape.width)

    /** Quanti punti dello schermo fa un punto dell'immagine, senza ingrandimento. */
    val fit get() = turned.let { if (it.minDimension <= 0 || size.width == 0 || size.height == 0) 1f else minOf(size.width / it.width, size.height / it.height) }

    /** Se l'immagine si può avere più fitta a pezzi, quante volte: di tanto ci si può avvicinare di più. */
    var finest = 1f

    // fin dove si vede ogni punto dell'immagine grande quanto quattro dello schermo
    private val top get() = maxOf(6f, 4 * finest / fit)

    // dove cade sullo schermo un punto dell'immagine, da 0 a 1 per lato
    private fun onScreen(x: Float, y: Float) = Offset(size.width / 2f, size.height / 2f) + offset + Offset((x - 0.5f) * shape.width, (y - 0.5f) * shape.height) * (fit * scale)

    /** Se [area] si vede; di una più larga dello schermo basta l'inizio. Vale per le immagini non girate. */
    fun sees(area: Area): Boolean {
        if (scale < 1.01f) return true
        val from = onScreen(area.left, area.top)
        val to = onScreen(area.right, area.bottom)
        return from.y >= -1 && to.y <= size.height + 1 && from.x >= -1 && (to.x <= size.width + 1 || to.x - from.x > size.width)
    }

    /** Porta [area] in alto sullo schermo, senza cambiare l'ingrandimento. */
    suspend fun show(area: Area) {
        if (sees(area)) return
        val from = onScreen(area.left, area.top)
        val to = onScreen(area.right, area.bottom)
        val x = if (from.x < 0 || to.x > size.width) size.width * 0.1f - from.x else 0f
        var last = 0f
        Animatable(0f).animateTo(1f) {
            move(scale, Offset(x, size.height * 0.2f - from.y) * (value - last), Offset.Zero)
            last = value
        }
    }

    /** Ingrandisce quanto basta a riempire la larghezza, e porta in vista [area]: in un riquadro basso la pagina intera sarebbe minuscola. */
    suspend fun approach(area: Area) {
        if (shape.minDimension <= 0 || size.width == 0 || size.height == 0) return
        val wide = size.width / (turned.width * fit)
        if (scale < wide) move(wide, Offset.Zero, Offset(size.width / 2f, size.height / 2f))
        show(area)
    }

    /** Il riquadro ha cambiato altezza: se è largo uguale l'ingrandimento resta. */
    fun resize(next: IntSize) {
        val same = size.width == next.width && scale > 1.01f
        size = next
        if (same) move(scale, Offset.Zero, Offset(next.width / 2f, next.height / 2f)) else reset()
    }

    fun reset() {
        stop()
        scale = 1f
        offset = Offset.Zero
    }

    fun rotate() {
        reset()
        quarters = (quarters + 1) % 4
    }

    fun stop() {
        moving?.cancel()
        moving = null
    }

    fun move(next: Float, pan: Offset, around: Offset) {
        val s = next.coerceIn(1f, top)
        // il punto sotto le dita resta lì
        val from = around - Offset(size.width / 2f, size.height / 2f)
        val o = (offset - from) * (s / scale) + from + pan
        val limitX = maxOf(0f, turned.width * fit * s - size.width) / 2
        val limitY = maxOf(0f, turned.height * fit * s - size.height) / 2
        scale = s
        offset = Offset(o.x.coerceIn(-limitX, limitX), o.y.coerceIn(-limitY, limitY))
    }

    /** Il doppio tocco: da tutta intera a vicina e ritorno. */
    fun toggle(at: Offset, scope: CoroutineScope) {
        // almeno quanto basta a riempire lo schermo
        val fill = if (shape == Size.Zero || size == IntSize.Zero) 1f else maxOf(size.width / (turned.width * fit), size.height / (turned.height * fit))
        val target = if (scale > 1.01f) 1f else maxOf(2.5f, fill).coerceAtMost(top)
        val from = scale
        stop()
        moving = scope.launch { Animatable(0f).animateTo(1f) { move(exp(ln(from) + (ln(target) - ln(from)) * value), Offset.Zero, at) } }
    }

    /** Lasciata andare di corsa, l'immagine continua e rallenta. */
    fun fling(speed: Offset, scope: CoroutineScope) {
        stop()
        moving = scope.launch {
            var last = Offset.Zero
            val length = speed.getDistance()
            if (length < 100) return@launch
            AnimationState(0f, length).animateDecay(exponentialDecay(1.6f)) {
                val now = speed * (value / length)
                move(scale, now - last, Offset.Zero)
                last = now
            }
        }
    }

    /** Il punto dell'immagine sotto [tap], da 0 a 1 per lato; null se è fuori. */
    fun pointOf(tap: Offset): Offset? {
        if (shape.minDimension <= 0) return null
        val p = (tap - Offset(size.width / 2f, size.height / 2f) - offset) / (scale * fit)
        val q = when (quarters) { 1 -> Offset(p.y, -p.x); 2 -> -p; 3 -> Offset(-p.y, p.x); else -> p }
        return Offset(q.x / shape.width + 0.5f, q.y / shape.height + 0.5f).takeIf { it.x in 0f..1f && it.y in 0f..1f }
    }
}

/** Un riquadro da ingrandire con due dita o con un doppio tocco; [draw] disegna in coordinate dell'immagine, larga [ZoomState.shape]. */
@Composable
fun ZoomBox(state: ZoomState, title: String, current: Boolean, onZoomed: (Boolean) -> Unit, onTap: (Offset?) -> Unit, draw: DrawScope.() -> Unit, onHold: ((Offset?) -> Unit)? = null, content: @Composable BoxScope.() -> Unit) {
    val scope = rememberCoroutineScope()
    val tapped by rememberUpdatedState(onTap)
    val held by rememberUpdatedState(onHold)
    LaunchedEffect(current) { if (!current) state.reset() }
    val zoomed = state.scale > 1.01f
    LaunchedEffect(zoomed, current) { if (current) onZoomed(zoomed) }
    Box(
        Modifier.fillMaxSize().semantics {
            contentDescription = title
            role = Role.Image
        }.onSizeChanged {
            state.resize(it)
        }.pointerInput(state, onHold == null) { detectTapGestures(onDoubleTap = { state.toggle(it, scope) }, onLongPress = if (onHold == null) null else { { held?.invoke(state.pointOf(it)) } }, onTap = { tapped(state.pointOf(it)) }) }
            .pointerInput(state) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    state.stop()
                    val speed = VelocityTracker()
                    var travelled = 0f
                    var fingers = 1
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        // tolto un dito si riparte da capo: la velocità di due dita non vuol dire niente
                        if (pressed != fingers) speed.resetTracking()
                        if (pressed > 0) fingers = pressed
                        if (pressed == 1) event.changes.first { it.pressed }.let(speed::addPointerInputChange)
                        // con un dito e senza ingrandimento scorre il pager
                        if (pressed > 1 || state.scale > 1.01f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            travelled += pan.getDistance()
                            if ((zoom != 1f || pan != Offset.Zero) && (travelled > viewConfiguration.touchSlop || abs(zoom - 1) > 0.001f)) {
                                state.move(state.scale * zoom, pan, event.calculateCentroid(useCurrent = false).takeIf { it != Offset.Unspecified } ?: Offset.Zero)
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                        state.busy = travelled > viewConfiguration.touchSlop
                    } while (event.changes.any { it.pressed })
                    if (state.busy) state.drags++
                    state.busy = false
                    if (fingers == 1 && travelled > viewConfiguration.touchSlop && state.scale > 1.01f) speed.calculateVelocity().let { state.fling(Offset(it.x, it.y), scope) }
                }
            }
            .drawBehind {
                if (state.shape.minDimension > 0) withTransform({
                    translate(size.width / 2 + state.offset.x, size.height / 2 + state.offset.y)
                    rotate(state.quarters * 90f, Offset.Zero)
                    scale(state.scale * state.fit, state.scale * state.fit, Offset.Zero)
                    translate(-state.shape.width / 2, -state.shape.height / 2)
                }) { draw() }
            },
        Alignment.Center, content = content,
    )
}

/** Un'immagine da ingrandire; [failed] si scrive se non si riesce a leggere. [overlay] disegna sopra l'immagine, nelle misure che ha sullo
 *  schermo senza ingrandimento; [onTap] e [onHold] (tenendo premuto) ricevono il punto toccato in parti dell'immagine, null se era fuori. */
@Composable
fun ZoomablePicture(picture: Picture?, title: String, failed: String, current: Boolean, onZoomed: (Boolean) -> Unit, overlay: (DrawScope.(Size) -> Unit)? = null, onHold: ((Offset?) -> Unit)? = null, state: ZoomState = remember { ZoomState() }, onTap: (Offset?) -> Unit) {
    val bitmap = picture?.bitmap
    if (bitmap != null) state.shape = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    ZoomBox(state, title, current, onZoomed, onTap, {
        if (bitmap != null) {
            // a grandezza naturale si appoggia sui punti dello schermo: centrata a mezzo punto verrebbe sfocata
            var nudge = Offset.Zero
            if (abs(state.fit * state.scale - 1) < 0.001f && state.quarters == 0) {
                val x = state.size.width / 2f + state.offset.x - bitmap.width / 2f
                val y = state.size.height / 2f + state.offset.y - bitmap.height / 2f
                nudge = Offset(floor(x + 0.5f) - x, floor(y + 0.5f) - y)
            }
            translate(nudge.x, nudge.y) { drawImage(bitmap, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium) }
            if (overlay != null) withTransform({ scale(1 / state.fit, 1 / state.fit, Offset.Zero) }) { overlay(state.shape * state.fit) }
        }
    }, onHold) {
        if (picture == null) CircularProgressIndicator(color = Color.White) else if (bitmap == null) Text(failed, color = Color.White)
    }
}
