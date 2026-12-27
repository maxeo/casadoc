package net.maxeo.casadoc.ui.photoedit

import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.gl.Sight

/** Da dove si guarda l'immagine: tutta, finché con due dita non la si ingrandisce. */
@Stable
internal class Looking {
    /** Quanto spazio c'è. Se cambia mentre si è ingranditi, al centro resta quello che c'era. */
    var area: Size
        get() = room
        set(value) {
            if (room != Size.Zero) own = own?.let { it.copy(x = it.x + (value.width - room.width) / 2, y = it.y + (value.height - room.height) / 2) }
            room = value
        }
    private var room by mutableStateOf(Size.Zero)
    private var own by mutableStateOf<Sight?>(null)
    private var size by mutableStateOf(0 to 0)
    var margin = 0f

    fun fit(w: Int, h: Int): Sight {
        val zoom = minOf((area.width - 2 * margin) / w, (area.height - 2 * margin) / h).coerceAtLeast(0.001f)
        return Sight(zoom, (area.width - w * zoom) / 2, (area.height - h * zoom) / 2)
    }

    /** Se l'immagine cambia misura si torna a vederla tutta. */
    fun of(p: PhotoProject): Sight = own?.takeIf { size == p.width to p.height } ?: fit(p.width, p.height)

    fun whole() {
        own = null
    }

    /** Ingrandisce di [by] volte intorno a [center], che poi si sposta di [pan]. */
    fun zoom(p: PhotoProject, by: Float, center: Offset, pan: Offset) {
        val s = of(p)
        val least = fit(p.width, p.height).zoom
        val zoom = (s.zoom * by).coerceIn(minOf(least, 1f) * 0.8f, 32f.coerceAtLeast(least))
        val k = zoom / s.zoom
        size = p.width to p.height
        own = held(p, Sight(zoom, center.x + (s.x - center.x) * k + pan.x, center.y + (s.y - center.y) * k + pan.y))
    }

    /** Alzate le dita, un'immagine più piccola dello schermo torna tutta in vista. */
    fun rest(p: PhotoProject) {
        val s = own ?: return
        if (s.zoom <= fit(p.width, p.height).zoom * 1.02f) own = null
    }

    // almeno un pezzo resta sempre sullo schermo
    private fun held(p: PhotoProject, s: Sight): Sight {
        fun along(at: Float, long: Float, room: Float) = if (long <= room) at.coerceIn(minOf(0f, room - long), maxOf(0f, room - long)) else at.coerceIn(room / 2 - long, room / 2)
        return s.copy(x = along(s.x, p.width * s.zoom, area.width), y = along(s.y, p.height * s.zoom, area.height))
    }

    /** Dallo schermo ai punti dell'immagine. */
    fun point(p: PhotoProject, at: Offset) = of(p).let { Offset((at.x - it.x) / it.zoom, (at.y - it.y) / it.zoom) }
}

/** Quello che fa un dito solo, secondo lo strumento in mano. */
internal interface Touching {
    /** Anche un tocco fa qualcosa: allora due di fila non ingrandiscono. */
    val taps get() = false

    /** Tenendo il dito fermo si vede com'era, invece di fare qualcosa. */
    val holds get() = false

    /** Segue la strada del dito: gli servono anche i punti passati fra un fotogramma e l'altro. */
    val strokes get() = false

    /** Il dito si è appoggiato in [at] (dello schermo): falso se non interessa, e allora sposta la vista. */
    fun start(at: Offset): Boolean
    fun move(at: Offset, by: Offset)

    /** [moved] falso: era solo un tocco. */
    fun end(moved: Boolean)

    /** Si è aggiunto un altro dito: quello che si stava facendo non vale. */
    fun cancel()
}

/** L'immagine a livelli sullo schermo. Due dita la ingrandiscono sempre; tenendone uno fermo si vede com'era. */
@Composable
internal fun PhotoCanvas(session: PhotoSession, shown: PhotoProject, looking: Looking, touching: Touching?, description: String, onBefore: (Boolean) -> Unit, onFailed: () -> Unit, modifier: Modifier, onView: (SurfaceView?) -> Unit = {}, overlay: DrawScope.() -> Unit) {
    val failed by rememberUpdatedState(onFailed)
    val before by rememberUpdatedState(onBefore)
    val hand by rememberUpdatedState(touching)
    val screen = session.screen
    LaunchedEffect(session.broken) {
        if (session.broken) {
            session.broken = false
            failed()
        }
    }
    var slow by remember(session) { mutableStateOf(false) }
    LaunchedEffect(session) {
        delay(300)
        slow = true
    }
    looking.margin = with(LocalDensity.current) { 14.dp.toPx() }
    val sight = looking.of(shown)
    val ready = looking.area.width > 0
    LaunchedEffect(shown, sight, ready) { if (ready) screen.show(shown, sight) }
    Box(modifier.onSizeChanged { looking.area = Size(it.width.toFloat(), it.height.toFloat()) }) {
        AndroidView({ context ->
            SurfaceView(context).apply {
                onView(this)
                holder.addCallback(object : SurfaceHolder.Callback {
                    override fun surfaceCreated(h: SurfaceHolder) = Unit
                    override fun surfaceChanged(h: SurfaceHolder, format: Int, w: Int, height: Int) = screen.surface(h.surface, w, height)
                    override fun surfaceDestroyed(h: SurfaceHolder) = screen.leave(h.surface)
                })
            }
        }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize().clipToBounds().systemGestureExclusion().semantics { contentDescription = description }.fingers(session, looking, { session.project }, { hand }) { before(it) }) { overlay() }
        if (slow && !session.drawn) CircularProgressIndicator(Modifier.align(Alignment.Center))
    }
}

private fun List<Offset>.center() = fold(Offset.Zero, Offset::plus) / size.toFloat()
private fun List<Offset>.spread(c: Offset) = map { (it - c).getDistance() }.average().toFloat()

/** I gesti sull'immagine: un dito fa quello che dice [hand], o sposta la vista; due la ingrandiscono sempre; uno fermo mostra com'era. */
internal fun Modifier.fingers(key: Any, looking: Looking, project: () -> PhotoProject, hand: () -> Touching?, before: (Boolean) -> Unit) = pointerInput(key) {
    var tapped = 0L
    var where = Offset.Zero
    awaitEachGesture {
        val down = awaitFirstDown()
        down.consume()
        val slop = viewConfiguration.touchSlop
        val tool = hand()?.takeIf { it.start(down.position) }
        var moved = false
        var pair = false
        var held = false
        var last = listOf(down.position)
        try {
            while (true) {
                val event = if (moved || pair || held || tool != null && !tool.holds) awaitPointerEvent() else try {
                    withTimeout(viewConfiguration.longPressTimeoutMillis) { awaitPointerEvent() }
                } catch (e: PointerEventTimeoutCancellationException) {
                    held = true
                    tool?.cancel()
                    before(true)
                    continue
                }
                val pressed = event.changes.filter { it.pressed }
                event.changes.forEach { it.consume() }
                if (pressed.isEmpty()) {
                    // il telefono lento può accorgersi solo adesso di dove è arrivato il dito
                    val at = event.changes[0].position
                    if (tool != null && !pair && !held && at != last[0] && (moved || (at - down.position).getDistance() > slop)) {
                        moved = true
                        if (tool.strokes) event.changes[0].historical.forEach { tool.move(it.position, it.position - down.position) }
                        tool.move(at, at - down.position)
                    }
                    break
                }
                if (pressed.size > 1) {
                    if (!pair) {
                        tool?.cancel()
                        pair = true
                        last = pressed.map { it.position }
                        continue
                    }
                    val now = pressed.map { it.position }
                    if (now.size == last.size) {
                        val (c0, c1) = last.center() to now.center()
                        val (d0, d1) = last.spread(c0) to now.spread(c1)
                        looking.zoom(project(), if (d0 > 0) d1 / d0 else 1f, c0, c1 - c0)
                    }
                    last = now
                    continue
                }
                val at = pressed[0].position
                // tolto un dito, l'altro non fa più niente: si è appena alzata la mano
                if (pair || held) {
                    last = listOf(at)
                    continue
                }
                if (!moved && (at - down.position).getDistance() > slop) {
                    moved = true
                    last = listOf(at)
                }
                if (!moved) continue
                if (tool?.strokes == true) pressed[0].historical.forEach { tool.move(it.position, it.position - down.position) }
                if (tool != null) tool.move(at, at - down.position) else looking.zoom(project(), 1f, at, at - last[0])
                last = listOf(at)
            }
            if (!pair && !held) tool?.end(moved)
            val now = System.currentTimeMillis()
            if (!moved && !pair && !held && tool?.taps != true) {
                // due tocchi: vicino, e poi di nuovo tutta
                if (now - tapped < 300 && (where - down.position).getDistance() < slop * 4) {
                    val p = project()
                    if (looking.of(p) != looking.fit(p.width, p.height)) looking.whole() else looking.zoom(p, maxOf(2f, 1f / looking.of(p).zoom), down.position, Offset.Zero)
                    tapped = 0
                } else tapped = now
                where = down.position
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            tool?.cancel()
            throw e
        } finally {
            if (held) before(false)
            if (pair) looking.rest(project())
        }
    }
}
