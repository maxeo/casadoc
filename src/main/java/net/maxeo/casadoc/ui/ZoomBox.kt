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
import kotlin.math.abs
import kotlin.math.exp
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
    private var moving: Job? = null

    private val turned get() = if (quarters % 2 == 0) shape else Size(shape.height, shape.width)

    /** Quanti punti dello schermo fa un punto dell'immagine, senza ingrandimento. */
    val fit get() = turned.let { if (it.minDimension <= 0 || size.width == 0 || size.height == 0) 1f else minOf(size.width / it.width, size.height / it.height) }

    // fin dove si vede ogni punto dell'immagine grande quanto quattro dello schermo
    private val top get() = maxOf(6f, 4 / fit)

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
            state.size = it
            state.reset()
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
                    } while (event.changes.any { it.pressed })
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
fun ZoomablePicture(picture: Picture?, title: String, failed: String, current: Boolean, onZoomed: (Boolean) -> Unit, overlay: (DrawScope.(Size) -> Unit)? = null, onHold: ((Offset?) -> Unit)? = null, onTap: (Offset?) -> Unit) {
    val state = remember { ZoomState() }
    val bitmap = picture?.bitmap
    if (bitmap != null) state.shape = Size(bitmap.width.toFloat(), bitmap.height.toFloat())
    ZoomBox(state, title, current, onZoomed, onTap, {
        if (bitmap != null) {
            drawImage(bitmap, filterQuality = androidx.compose.ui.graphics.FilterQuality.Medium)
            if (overlay != null) withTransform({ scale(1 / state.fit, 1 / state.fit, Offset.Zero) }) { overlay(state.shape * state.fit) }
        }
    }, onHold) {
        if (picture == null) CircularProgressIndicator(color = Color.White) else if (bitmap == null) Text(failed, color = Color.White)
    }
}
