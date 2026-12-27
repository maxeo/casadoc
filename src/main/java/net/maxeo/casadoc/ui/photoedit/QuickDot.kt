package net.maxeo.casadoc.ui.photoedit

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventTimeoutCancellationException
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Icons
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Una voce del cerchio. Con [more] ha delle varianti: la prima è quella che si prende senza aspettare. */
internal class QuickItem(val icon: ImageVector, val label: String, val on: Boolean = false, val more: List<QuickItem> = emptyList(), val run: () -> Unit = {})

/** Quale delle [n] voci sta nella direzione ([x], [y]) dal centro: la prima è a [first] gradi, le altre seguono in senso orario. */
internal fun sector(x: Float, y: Float, n: Int, first: Float): Int {
    val turn = Math.toDegrees(atan2(y, x).toDouble()) - first + 180.0 / n
    return ((turn % 360 + 360) % 360 / (360.0 / n)).toInt().coerceIn(0, n - 1)
}

/**
 * Il pallino degli strumenti. Si trascina dove si vuole. Tenendolo premuto si apre il cerchio: si lascia il dito sulla voce, o ci si ferma sopra per
 * vederne le varianti. Toccandolo il cerchio resta aperto, e si sceglie a tocchi. La voce «Sposta il pallino» lo attacca al dito.
 */
@Composable
internal fun QuickDot(items: List<QuickItem>, place: Offset, onPlace: (Offset) -> Unit, modifier: Modifier = Modifier) = BoxWithConstraints(modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    fun px(v: Int) = with(density) { v.dp.toPx() }
    val area = Offset(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
    val half = px(DOT) / 2
    fun inside(o: Offset, edge: Float) = Offset(if (area.x < 2 * edge) area.x / 2 else o.x.coerceIn(edge, area.x - edge), if (area.y < 2 * edge) area.y / 2 else o.y.coerceIn(edge, area.y - edge))
    val home = inside(Offset(place.x * area.x, place.y * area.y), half + px(4))
    var dragged by remember { mutableStateOf<Offset?>(null) }
    val dot = dragged ?: home
    val move = QuickItem(DotMoveIcon, stringResource(R.string.photoedit_dot_move))
    val all = items + move

    // che cosa mostra il cerchio; null: chiuso
    var ring by remember { mutableStateOf<List<QuickItem>?>(null) }
    var first by remember { mutableStateOf(-90f) }
    var pinned by remember { mutableStateOf(false) }
    // dopo «Sposta il pallino» scelto con un tocco: il prossimo trascinamento, da qualunque parte, lo porta con sé
    var loose by remember { mutableStateOf(false) }
    var over by remember { mutableStateOf(-1) }
    val current by rememberUpdatedState(all)
    val put by rememberUpdatedState(onPlace)
    val spot by rememberUpdatedState(home)
    // su uno schermo basso il cerchio si stringe
    val radius = minOf(px(RING), minOf(area.x, area.y) / 2 - px(ITEM) / 2 - px(2)).coerceAtLeast(px(60))
    val center = inside(home, radius + px(ITEM) / 2)

    fun close() {
        ring = null
        over = -1
        pinned = false
    }

    fun open() {
        first = -90f
        over = -1
        ring = current
    }

    fun deeper(i: Int) {
        val r = ring ?: return
        // la prima variante sta dove c'è già il dito
        first += 360f / r.size * i
        ring = r[i].more
        over = 0
    }

    fun drop() {
        dragged?.let { put(Offset(it.x / area.x, it.y / area.y)) }
        dragged = null
    }

    val shown = ring
    // fermi su una voce con le varianti si va dentro
    LaunchedEffect(over, shown) {
        val i = over
        if (shown == null || pinned || i < 0 || shown.getOrNull(i)?.more.isNullOrEmpty()) return@LaunchedEffect
        delay(DWELL)
        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        deeper(i)
    }
    if (pinned && shown != null) {
        BackHandler(onBack = ::close)
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).pointerInput(Unit) { detectTapGestures { close() } })
    }
    if (loose) Box(Modifier.fillMaxSize().pointerInput(area) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            dragged = inside(down.position, half)
            while (true) {
                val p = awaitPointerEvent().changes.first()
                p.consume()
                if (!p.pressed) break
                dragged = inside(p.position, half)
            }
            drop()
            loose = false
        }
    })
    if (shown != null) Ring(shown, first, center, radius, over, pinned, shown.lastOrNull()?.icon !== DotMoveIcon, {
        if (it.icon === DotMoveIcon) {
            close()
            loose = true
        } else if (it.more.isNotEmpty()) deeper(shown.indexOf(it)) else {
            close()
            it.run()
        }
    }) { open() }
    val label = stringResource(R.string.photoedit_dot)
    val grown by animateFloatAsState(if (dragged != null || loose) 1.15f else 1f, label = "pallino")
    if (!(pinned && shown != null)) Box(
        Modifier.offset { IntOffset((dot.x - half).roundToInt(), (dot.y - half).roundToInt()) }.size(DOT.dp)
            // sotto il cerchio aperto non si vede, ma il dito che lo tiene premuto resta suo
            .alpha(if (shown != null) 0f else 1f).scale(grown).clip(CircleShape)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.92f)).border(2.dp, Color.White.copy(alpha = 0.85f), CircleShape)
            .semantics {
                contentDescription = label
                role = Role.Button
                onClick { open(); pinned = true; true }
            }
            .pointerInput(area) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    val start = spot
                    val corner = start - Offset(half, half)
                    // le posizioni arrivano rispetto al pallino, che però si muove col dito: contano gli spostamenti
                    var at = corner + down.position
                    val from = at
                    var held = false
                    var moving = false
                    var ready = false
                    try {
                        while (true) {
                            val event = if (held || moving) awaitPointerEvent() else try {
                                withTimeout(HOLD) { awaitPointerEvent() }
                            } catch (e: PointerEventTimeoutCancellationException) {
                                held = true
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                open()
                                continue
                            }
                            val p = event.changes.firstOrNull { it.id == down.id } ?: break
                            at += p.position - p.previousPosition
                            p.consume()
                            if (!p.pressed) break
                            if (!held && !moving && (at - from).getDistance() > viewConfiguration.touchSlop) moving = true
                            if (moving) {
                                dragged = inside(start + at - from, half)
                                continue
                            }
                            if (!held) continue
                            // finché il dito non si muove davvero non si sceglie niente: vicino a un bordo è già sopra una voce
                            if ((at - from).getDistance() > viewConfiguration.touchSlop * 1.5f) ready = true
                            val way = at - center
                            val r = ring ?: break
                            over = if (!ready || way.getDistance() < radius * 0.42f) -1 else sector(way.x, way.y, r.size, first)
                            if (r.getOrNull(over)?.icon === DotMoveIcon) {
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                close()
                                held = false
                                moving = true
                                dragged = inside(at, half)
                            }
                        }
                        if (moving) drop() else if (held) {
                            val chosen = ring?.getOrNull(over)
                            close()
                            // con le varianti vale la prima
                            chosen?.let { (it.more.firstOrNull() ?: it).run() }
                        } else {
                            open()
                            pinned = true
                        }
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        close()
                        dragged = null
                        throw e
                    }
                }
            },
        Alignment.Center,
    ) { Icon(QuickIcon, null, tint = MaterialTheme.colorScheme.onPrimary) }
}

@Composable
private fun Ring(items: List<QuickItem>, first: Float, center: Offset, radius: Float, over: Int, pinned: Boolean, back: Boolean, onChoose: (QuickItem) -> Unit, onBack: () -> Unit) {
    val density = LocalDensity.current
    val half = with(density) { ITEM.dp.toPx() } / 2
    val names = density.fontScale <= 1.3f
    val middle = with(density) { (radius * 0.42f).toDp() }
    Box(Modifier.offset { IntOffset((center.x - radius - half).roundToInt(), (center.y - radius - half).roundToInt()) }.size(with(density) { ((radius + half) * 2).toDp() }).background(Color.Black.copy(alpha = 0.82f), CircleShape))
    // al centro il nome della voce sotto il dito, o il ritorno al primo cerchio
    Box(Modifier.offset { IntOffset((center.x - radius * 0.5f).roundToInt(), (center.y - middle.toPx()).roundToInt()) }.size(with(density) { radius.toDp() }, middle * 2), Alignment.Center) {
        if (pinned && back) Icon(Icons.Back, stringResource(R.string.photoedit_dot_back), Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onBack).padding(12.dp), Color.White)
        else Text(items.getOrNull(over)?.label ?: stringResource(R.string.photoedit_dot_hint), color = Color.White, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 4, overflow = TextOverflow.Ellipsis)
    }
    for ((i, item) in items.withIndex()) {
        val angle = (first + 360f / items.size * i) * PI / 180
        val chosen = i == over
        Column(
            Modifier.offset { IntOffset((center.x + cos(angle) * radius - half).roundToInt(), (center.y + sin(angle) * radius - half).roundToInt()) }.width(ITEM.dp).scale(if (chosen) 1.14f else 1f)
                .then(if (pinned) Modifier.clickable(role = Role.Button) { onChoose(item) }.semantics { contentDescription = item.label } else Modifier),
            Arrangement.spacedBy(2.dp), Alignment.CenterHorizontally,
        ) {
            Box(Modifier.size(46.dp).background(if (chosen || item.on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), Alignment.Center) {
                Icon(item.icon, null, tint = if (chosen || item.on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface)
                // tre puntini: dentro c'è altro
                if (item.more.isNotEmpty()) Box(Modifier.align(Alignment.BottomEnd).size(13.dp).background(MaterialTheme.colorScheme.tertiary, CircleShape).border(1.5.dp, Color.Black, CircleShape))
            }
            if (names) Text(item.label, color = Color.White, style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center, lineHeight = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

internal val QuickIcon = Icons.stroke("QuickTools", "M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0M12 3v2M12 19v2M3 12h2M19 12h2M5.600 5.600l1.400 1.400M17 17l1.400 1.400M5.600 18.400 7 17M17 7l1.400-1.400")

private val DotMoveIcon = Icons.stroke("MoveDot", "M15 12a3 3 0 1 1-6 0 3 3 0 1 1 6 0M12 6V2M10 4l2-2 2 2M12 18v4M10 20l2 2 2-2M6 12H2M4 10l-2 2 2 2M18 12h4M20 10l2 2-2 2")

private const val DOT = 56
private const val ITEM = 74
private const val RING = 116
private const val HOLD = 280L
private const val DWELL = 480L
