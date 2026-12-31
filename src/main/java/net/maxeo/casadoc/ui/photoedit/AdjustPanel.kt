package net.maxeo.casadoc.ui.photoedit

import net.maxeo.casadoc.photoedit.PhotoCommands.show
import net.maxeo.casadoc.photoedit.PhotoCommands.remove
import net.maxeo.casadoc.photoedit.PhotoCommands.opacity
import net.maxeo.casadoc.photoedit.PhotoCommands.adjust
import net.maxeo.casadoc.photoedit.PhotoCommands.addAdjustment
import net.maxeo.casadoc.photoedit.PhotoCommands.VALUE
import net.maxeo.casadoc.photoedit.PhotoCommands.ON
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYERS
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.ADJUSTMENT
import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Adjustment
import net.maxeo.casadoc.photoedit.Balance
import net.maxeo.casadoc.photoedit.BlackWhite
import net.maxeo.casadoc.photoedit.Blur
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.photoedit.Exposure
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Grain
import net.maxeo.casadoc.photoedit.HueSaturation
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.Levels
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.photoedit.Mixer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Range
import net.maxeo.casadoc.photoedit.Sharpen
import net.maxeo.casadoc.photoedit.Shift
import net.maxeo.casadoc.photoedit.Spline
import net.maxeo.casadoc.photoedit.Style
import net.maxeo.casadoc.photoedit.Vignette
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.retouch.SwitchRow
import kotlin.math.abs
import kotlin.math.roundToInt

internal val ImproveIcon = Icons.stroke("Improve", "M4 20 14 10M12.500 8.500l3 3M17 3v5M14.500 5.500h5M7 4v3M5.500 5.500h3M19 13v4M17 15h4")

/** Le regolazioni da aggiungere, o i cursori di quella scelta. */
@Composable
internal fun AdjustPanel(session: PhotoSession, room: Dp, improve: (Layer?) -> Unit) {
    val layer = session.layer
    val a = layer?.adjustment
    if (layer == null || a == null) KindList(session, improve) else Settings(session, layer, a, room)
}

@Composable
private fun KindList(session: PhotoSession, improve: (Layer?) -> Unit) {
    val under = session.layer
    var alone by rememberSaveable { mutableStateOf(false) }
    Hint(stringResource(R.string.photoedit_adjust_detail))
    if (session.project.selection != null) Hint(stringResource(R.string.photoedit_adjust_selection), SelectIcon)
    if (under != null && session.project.layers.size > 1) Chips(listOf(false, true), alone, { if (it) stringResource(R.string.photoedit_only_on, under.name.ifBlank { stringResource(R.string.common_unnamed) }) else stringResource(R.string.photoedit_on_everything) }) { alone = it }
    KindRow(ImproveIcon, R.string.improve, R.string.improve_detail) { improve(under.takeIf { alone }) }
    for (k in ADJUSTMENTS) KindRow(k.icon, k.label, k.detail) { addAdjustment(session, k, under.takeIf { alone }) }
}

@Composable
private fun KindRow(icon: ImageVector, label: Int, detail: Int, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 20.dp, vertical = 6.dp),
    Arrangement.spacedBy(16.dp), Alignment.CenterVertically,
) {
    Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
    Column(Modifier.weight(1f)) {
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
        Text(stringResource(detail), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Una regolazione nuova: su tutto va in cima, su un livello solo ([only]) si aggancia a quello. Con una selezione vale solo lì. */
internal fun addAdjustment(session: PhotoSession, k: AdjustKind, only: Layer? = null) {
    session.run(addAdjustment(ADJUSTMENT of k.start, LAYER of only?.id))
    session.tool = PhotoTool.ADJUST
}

@Composable
private fun Settings(session: PhotoSession, layer: Layer, a: Adjustment, room: Dp) {
    val kind = kindOf(a)
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(kind.icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(stringResource(kind.label), Modifier.weight(1f).padding(horizontal = 12.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        IconAction(if (layer.visible) Icons.Eye else HiddenIcon, stringResource(if (layer.visible) R.string.photoedit_hide else R.string.photoedit_show)) { session.run(show(LAYERS of listOf(layer.id), ON of !layer.visible)) }
        IconAction(Icons.Restore, stringResource(R.string.photoedit_start_again), enabled = a != kind.start) { session.run(adjust(LAYER of layer.id, ADJUSTMENT of kind.start)) }
        IconAction(Icons.Trash, stringResource(R.string.common_delete)) {
            val below = Edits.siblings(session.project, layer.id).let { all -> all.getOrNull(all.indexOfFirst { it.id == layer.id } - 1) }
            session.run(remove(LAYERS of listOf(layer.id)))
            session.selected = below?.id ?: session.project.layers.lastOrNull()?.id
        }
        TextButton({ session.selected = session.project.layers.firstOrNull { it.adjustment == null }?.id }) { Text(stringResource(R.string.common_done)) }
    }
    val live: (Adjustment) -> Unit = { x: Adjustment -> session.run(adjust(LAYER of layer.id, ADJUSTMENT of x), live = true) }
    val step: (Adjustment) -> Unit = { x: Adjustment -> session.run(adjust(LAYER of layer.id, ADJUSTMENT of x)) }
    val done = session::settle
    AdjustControls(a, { histogram(session, layer) }, room, live, step, done)
    PartSlider(stringResource(R.string.photoedit_strength), layer.opacity, done, 0f, 1f) { v -> session.run(opacity(LAYER of layer.id, VALUE of v), live = true) }
}

/**
 * I cursori di una regolazione, senza sapere da dove viene: li usano l'editor di foto e il colore dei video. [bars] è l'istogramma di quello che sta
 * sotto, contato solo dove serve; [live] prova, [step] fa un passo intero, [done] chiude quello provato.
 */
@Composable
internal fun AdjustControls(a: Adjustment, bars: @Composable () -> List<IntArray>?, room: Dp, live: (Adjustment) -> Unit, step: (Adjustment) -> Unit, done: () -> Unit) {
    when (a) {
        is Light -> {
            PartSlider(stringResource(R.string.retouch_light), a.light, done) { live(a.copy(light = it)) }
            PartSlider(stringResource(R.string.retouch_contrast), a.contrast, done) { live(a.copy(contrast = it)) }
            PartSlider(stringResource(R.string.photoedit_shadows), a.shadows, done) { live(a.copy(shadows = it)) }
            PartSlider(stringResource(R.string.photoedit_highlights), a.highlights, done) { live(a.copy(highlights = it)) }
            PartSlider(stringResource(R.string.retouch_saturation), a.saturation, done) { live(a.copy(saturation = it)) }
            PartSlider(stringResource(R.string.retouch_warmth), a.warmth, done) { live(a.copy(warmth = it)) }
        }
        is Levels -> LevelsPanel(a, bars(), live, done)
        is Curves -> CurvesPanel(a, bars(), room, live, step, done)
        is HueSaturation -> HuePanel(a, live, step, done)
        is Balance -> BalancePanel(a, live, step, done)
        is BlackWhite -> GrayPanel(a, live, step, done)
        is Exposure -> {
            ValueSlider(stringResource(R.string.photoedit_exposure), a.exposure, -4f..4f, 0f, { Formats.number(it.toDouble(), 2) }, done) { live(a.copy(exposure = (it * 100).roundToInt() / 100f)) }
            ValueSlider(stringResource(R.string.photoedit_offset), a.offset, -0.3f..0.3f, 0f, { Formats.number(it.toDouble(), 3) }, done) { live(a.copy(offset = (it * 1000).roundToInt() / 1000f)) }
            ValueSlider(stringResource(R.string.photoedit_gamma), a.gamma, 0.2f..3f, 1f, { Formats.number(it.toDouble(), 2) }, done) { live(a.copy(gamma = (it * 100).roundToInt() / 100f)) }
        }
        is Mixer -> MixerPanel(a, live, done)
        is Sharpen -> {
            PartSlider(stringResource(R.string.photoedit_amount), a.amount, done, 0f, 0.5f) { live(a.copy(amount = it)) }
            PartSlider(stringResource(R.string.photoedit_radius), a.radius, done, 0f, 0.3f) { live(a.copy(radius = it)) }
        }
        is Blur -> PartSlider(stringResource(R.string.photoedit_amount), a.radius, done, 0f, 0.3f) { live(a.copy(radius = it)) }
        is Grain -> {
            PartSlider(stringResource(R.string.photoedit_amount), a.amount, done, 0f, 0.4f) { live(a.copy(amount = it)) }
            PartSlider(stringResource(R.string.photoedit_grain_size), a.size, done, 0f, 0.3f) { live(a.copy(size = it)) }
        }
        is Vignette -> {
            PartSlider(stringResource(R.string.photoedit_amount), a.amount, done) { live(a.copy(amount = it)) }
            PartSlider(stringResource(R.string.photoedit_softness), a.size, done, 0f, 0.5f) { live(a.copy(size = it)) }
        }
        is Filter -> Hint(stringResource(R.string.photoedit_filters_detail))
        is Style -> {
            PartSlider(stringResource(R.string.photoedit_amount), a.amount, done, 0f, 1f) { live(a.copy(amount = it)) }
            PartSlider(stringResource(R.string.photoedit_effect_size), a.size, done, 0f, 0.3f) { live(a.copy(size = it)) }
        }
        Invert -> Hint(stringResource(R.string.photoedit_invert_detail))
    }
}

@Composable
private fun channel(i: Int) = stringResource(when (i) { 0 -> R.string.photoedit_channel_all; 1 -> R.string.photoedit_red; 2 -> R.string.photoedit_green; else -> R.string.photoedit_blue })
private val TINTS = listOf(Color.White, Color(0xffff6b6b), Color(0xff6bd66b), Color(0xff7aa2ff))

/** Quanti punti ci sono per ogni valore, in quello che sta sotto la regolazione [layer]: rosso, verde e blu, e prima la loro somma. */
@Composable
private fun histogram(session: PhotoSession, layer: Layer): List<IntArray>? {
    val under = below(session.base, layer.id)
    return produceState<List<IntArray>?>(null, under) {
        value = withContext(Dispatchers.Default) {
            runCatching {
                val b: Bitmap = Painter(session.store).use { it.small(under, 400) }
                val pixels = IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
                counts(pixels)
            }.getOrNull()
        }
    }.value
}

/** Quanti punti di [pixels] ci sono per ogni valore, contando solo quelli che si vedono. */
internal fun counts(pixels: IntArray): List<IntArray> = List(4) { IntArray(256) }.also { all ->
    for (p in pixels) if (p ushr 24 > 127) for (c in 0..2) (p ushr 16 - c * 8 and 255).let { v ->
        all[c + 1][v]++
        all[0][v]++
    }
}

/** [p] fino a quello che sta sotto il livello [id]. */
private fun below(p: PhotoProject, id: String): PhotoProject {
    val at = p.layers.indexOfFirst { l -> l.all.any { it.id == id } }
    return if (at <= 0) p else p.copy(layers = p.layers.take(at))
}

@Composable
private fun LevelsPanel(a: Levels, bars: List<IntArray>?, live: (Adjustment) -> Unit, done: () -> Unit) {
    var c by rememberSaveable { mutableStateOf(0) }
    Chips(List(4) { it }, c, { channel(it) }) { c = it }
    val r = listOf(a.all, a.red, a.green, a.blue)[c]
    fun with(x: Range) = when (c) { 0 -> a.copy(all = x); 1 -> a.copy(red = x); 2 -> a.copy(green = x); else -> a.copy(blue = x) }
    val label = stringResource(R.string.photoedit_histogram)
    val back = MaterialTheme.colorScheme.surfaceContainerLowest
    Canvas(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).height(72.dp).clip(MaterialTheme.shapes.small).background(back).semantics { contentDescription = label }) {
        val v = bars?.get(c) ?: return@Canvas
        // i bianchi o i neri bruciati non devono schiacciare tutto il resto
        val top = v.sortedDescending()[3].coerceAtLeast(1)
        val step = size.width / 256
        for (i in 0..255) (v[i].toFloat() / top).coerceAtMost(1f).let { h -> drawRect(TINTS[c].copy(alpha = 0.8f), Offset(i * step, size.height * (1 - h)), Size(step + 0.5f, size.height * h)) }
        for (x in listOf(r.black, r.white)) drawLine(Color(0xffffb300), Offset((x + 0.5f) * step, 0f), Offset((x + 0.5f) * step, size.height), 1.5.dp.toPx())
    }
    ValueSlider(stringResource(R.string.photoedit_black), r.black.toFloat(), 0f..253f, 0f, onDone = done) { live(with(r.copy(black = it.roundToInt().coerceAtMost(r.white - 2)))) }
    ValueSlider(stringResource(R.string.photoedit_midtones), kotlin.math.log2(r.gamma), -3f..3f, 0f, { Formats.number(Math.pow(2.0, it.toDouble()), 2) }, done) { live(with(r.copy(gamma = (Math.pow(2.0, it.toDouble()) * 100).roundToInt() / 100f))) }
    ValueSlider(stringResource(R.string.photoedit_white), r.white.toFloat(), 2f..255f, 255f, onDone = done) { live(with(r.copy(white = it.roundToInt().coerceAtLeast(r.black + 2)))) }
    ValueSlider(stringResource(R.string.photoedit_out_black), r.outBlack.toFloat(), 0f..255f, 0f, onDone = done) { live(with(r.copy(outBlack = it.roundToInt()))) }
    ValueSlider(stringResource(R.string.photoedit_out_white), r.outWhite.toFloat(), 0f..255f, 255f, onDone = done) { live(with(r.copy(outWhite = it.roundToInt()))) }
}

@Composable
private fun CurvesPanel(a: Curves, bars: List<IntArray>?, room: Dp, live: (Adjustment) -> Unit, step: (Adjustment) -> Unit, done: () -> Unit) {
    var c by rememberSaveable { mutableStateOf(0) }
    var chosen by remember(c) { mutableStateOf(-1) }
    val now by rememberUpdatedState(a)
    fun knots(x: Curves) = listOf(x.all, x.red, x.green, x.blue)[c]
    fun with(x: Curves, k: List<Knot>) = when (c) { 0 -> x.copy(all = k); 1 -> x.copy(red = k); 2 -> x.copy(green = k); else -> x.copy(blue = k) }
    val change by rememberUpdatedState(live)
    val finished by rememberUpdatedState(done)
    val points = knots(a)
    val grid = MaterialTheme.colorScheme.outlineVariant
    val label = stringResource(R.string.photoedit_curves)
    // tutto nel pannello, sotto il titolo: se si dovesse scorrere, il dito piegherebbe la linea
    val high = (room - 72.dp).coerceIn(96.dp, 300.dp)
    Box(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 8.dp), Alignment.Center) {
        Canvas(Modifier.widthIn(max = maxOf(300.dp, high)).fillMaxWidth().height(high).background(MaterialTheme.colorScheme.surfaceContainerLowest).semantics { contentDescription = label }.pointerInput(c) {
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                fun at(o: Offset) = Offset(o.x / size.width * 255, (1 - o.y / size.height) * 255)
                val from = at(down.position)
                val near = 26.dp.toPx()
                var k = knots(now)
                // il riquadro non è quadrato: la distanza si misura sullo schermo
                fun far(q: Knot) = (Offset(q.x / 255f * size.width, (1 - q.y / 255f) * size.height) - down.position).getDistance()
                var i = k.indices.minByOrNull { far(k[it]) }?.takeIf { far(k[it]) < near } ?: -1
                if (i < 0) {
                    // un punto nuovo, sulla curva dove si tocca
                    if (k.size >= Curves.MOST) return@awaitEachGesture
                    val x = from.x.roundToInt().coerceIn(0, 255)
                    if (k.any { abs(it.x - x) < 4 }) return@awaitEachGesture
                    k = (k + Knot(x, (Spline.of(k).at(x / 255f) * 255).roundToInt().coerceIn(0, 255))).sortedBy { it.x }
                    i = k.indexOfFirst { it.x == x }
                }
                chosen = i
                val start = Offset(k[i].x.toFloat(), k[i].y.toFloat())
                var moved = false
                while (true) {
                    val e = awaitPointerEvent()
                    val p = e.changes.firstOrNull { it.id == down.id } ?: break
                    p.consume()
                    if (!p.pressed) break
                    if (!moved && (p.position - down.position).getDistance() < viewConfiguration.touchSlop / 2) continue
                    moved = true
                    val to = start + at(p.position) - from
                    val low = if (i == 0) 0 else k[i - 1].x + 4
                    val high = if (i == k.lastIndex) 255 else k[i + 1].x - 4
                    change(with(now, k.mapIndexed { n, q -> if (n == i) Knot(to.x.roundToInt().coerceIn(low, high), to.y.roundToInt().coerceIn(0, 255)) else q }))
                }
                if (!moved && k.size > knots(now).size) change(with(now, k))
                finished()
            }
        }) {
            bars?.get(c)?.let { v ->
                val top = v.sortedDescending()[3].coerceAtLeast(1)
                for (i in 0..255) (v[i].toFloat() / top).coerceAtMost(1f).let { h -> drawRect(Color.White.copy(alpha = 0.13f), Offset(i * size.width / 256, size.height * (1 - h)), Size(size.width / 256 + 0.5f, size.height * h)) }
            }
            for (i in 1..3) {
                drawLine(grid, Offset(size.width * i / 4, 0f), Offset(size.width * i / 4, size.height))
                drawLine(grid, Offset(0f, size.height * i / 4), Offset(size.width, size.height * i / 4))
            }
            val s = Spline.of(points)
            val path = Path()
            for (i in 0..128) Offset(size.width * i / 128, size.height * (1 - s.at(i / 128f))).let { if (i == 0) path.moveTo(it.x, it.y) else path.lineTo(it.x, it.y) }
            drawPath(path, TINTS[c], style = Stroke(2.5.dp.toPx()))
            points.forEachIndexed { i, p ->
                val o = Offset(p.x / 255f * size.width, (1 - p.y / 255f) * size.height)
                drawCircle(Color.Black, 8.dp.toPx(), o)
                drawCircle(if (i == chosen) Color(0xffffb300) else TINTS[c], 6.dp.toPx(), o)
            }
        }
    }
    Chips(List(4) { it }, c, { channel(it) }) { c = it }
    Hint(stringResource(R.string.photoedit_curves_hint))
    val p = points.getOrNull(chosen) ?: points.first().also { chosen = 0 }
    // coi cursori la curva si fa anche senza trascinare
    ValueSlider(stringResource(R.string.photoedit_point, chosen + 1, points.size), p.y.toFloat(), 0f..255f, p.x.toFloat(), { "${p.x} → ${it.roundToInt()}" }, done) { v -> live(with(a, points.mapIndexed { i, q -> if (i == chosen) q.copy(y = v.roundToInt()) else q })) }
    ChipRow {
        TextButton({ chosen = (chosen + 1) % points.size }) { Text(stringResource(R.string.photoedit_next_point)) }
        TextButton({
            val gap = points.zipWithNext().withIndex().maxBy { (_, q) -> q.second.x - q.first.x }
            val x = (gap.value.first.x + gap.value.second.x) / 2
            step(with(a, points.toMutableList().apply { add(gap.index + 1, Knot(x, (Spline.of(points).at(x / 255f) * 255).roundToInt())) }))
            chosen = gap.index + 1
        }, enabled = points.size < Curves.MOST) { Text(stringResource(R.string.photoedit_add_point)) }
        TextButton({
            step(with(a, points.filterIndexed { i, _ -> i != chosen }))
            chosen = 0
        }, enabled = chosen in 1 until points.lastIndex) { Text(stringResource(R.string.photoedit_remove_point)) }
    }
}

@Composable
private fun hueName(i: Int) = stringResource(listOf(R.string.photoedit_reds, R.string.photoedit_yellows, R.string.photoedit_greens, R.string.photoedit_cyans, R.string.photoedit_blues, R.string.photoedit_magentas)[i])

@Composable
private fun HuePanel(a: HueSaturation, live: (Adjustment) -> Unit, step: (Adjustment) -> Unit, done: () -> Unit) {
    var c by rememberSaveable { mutableStateOf(-1) }
    if (!a.colorize) Chips(listOf(-1) + List(6) { it }, c, { if (it < 0) stringResource(R.string.photoedit_all_colors) else hueName(it) }) { c = it }
    val i = if (a.colorize) -1 else c
    val s = if (i < 0) a.all else a.each[i]
    fun with(x: Shift) = if (i < 0) a.copy(all = x) else a.copy(each = a.each.mapIndexed { n, y -> if (n == i) x else y })
    ValueSlider(stringResource(R.string.photoedit_hue_value), s.hue.toFloat(), if (a.colorize) 0f..360f else -180f..180f, if (a.colorize) 210f else 0f, { tr(R.string.retouch_degrees, Formats.number(it.roundToInt().toLong())) }, done) { live(with(s.copy(hue = it.roundToInt()))) }
    ValueSlider(stringResource(R.string.retouch_saturation), s.saturation.toFloat(), if (a.colorize) 0f..100f else -100f..100f, if (a.colorize) 25f else 0f, onDone = done) { live(with(s.copy(saturation = it.roundToInt()))) }
    ValueSlider(stringResource(R.string.photoedit_lightness), s.lightness.toFloat(), -100f..100f, 0f, onDone = done) { live(with(s.copy(lightness = it.roundToInt()))) }
    SwitchRow(stringResource(R.string.photoedit_colorize), stringResource(R.string.photoedit_colorize_detail), a.colorize, Modifier.padding(horizontal = 20.dp)) { on -> step(a.copy(colorize = on, all = if (on) Shift(210, 25, 0) else Shift())) }
}

@Composable
private fun BalancePanel(a: Balance, live: (Adjustment) -> Unit, step: (Adjustment) -> Unit, done: () -> Unit) {
    var t by rememberSaveable { mutableStateOf(1) }
    Chips(listOf(0, 1, 2), t, { stringResource(listOf(R.string.photoedit_shadows, R.string.photoedit_midtones, R.string.photoedit_highlights)[it]) }) { t = it }
    val v = listOf(a.shadows, a.midtones, a.highlights)[t]
    for ((i, label) in listOf(R.string.photoedit_cyan_red, R.string.photoedit_magenta_green, R.string.photoedit_yellow_blue).withIndex()) ValueSlider(stringResource(label), v[i].toFloat(), -100f..100f, 0f, onDone = done) { x ->
        val next = v.mapIndexed { n, y -> if (n == i) x.roundToInt() else y }
        live(when (t) { 0 -> a.copy(shadows = next); 1 -> a.copy(midtones = next); else -> a.copy(highlights = next) })
    }
    SwitchRow(stringResource(R.string.photoedit_keep_light), null, a.keepLight, Modifier.padding(horizontal = 20.dp)) { step(a.copy(keepLight = it)) }
}

private val GRAY_TINTS = listOf(null to R.string.photoedit_tint_none, 0xe1d3b3 to R.string.photoedit_tint_sepia, 0xb3c9e1 to R.string.photoedit_tint_blue, 0xbfe1c4 to R.string.photoedit_tint_green, 0xe1b9c6 to R.string.photoedit_tint_pink)

@Composable
private fun GrayPanel(a: BlackWhite, live: (Adjustment) -> Unit, step: (Adjustment) -> Unit, done: () -> Unit) {
    for (i in 0..5) ValueSlider(hueName(i), a.each[i].toFloat(), -100f..200f, BlackWhite().each[i].toFloat(), onDone = done) { v -> live(a.copy(each = a.each.mapIndexed { n, y -> if (n == i) v.roundToInt() else y })) }
    ChipRow {
        for ((color, name) in GRAY_TINTS) {
            val label = stringResource(name)
            Box(Modifier.size(48.dp).clip(CircleShape).selectable(a.tint == color, role = Role.RadioButton) { step(a.copy(tint = color)) }.semantics { contentDescription = label }, Alignment.Center) {
                Box(Modifier.size(34.dp).background(Color(0xff000000.toInt() or (color ?: 0x8a8a8a)), CircleShape), Alignment.Center) { if (a.tint == color) Icon(Icons.Check, null, tint = Color.Black) }
            }
        }
    }
}

@Composable
private fun MixerPanel(a: Mixer, live: (Adjustment) -> Unit, done: () -> Unit) {
    var r by rememberSaveable { mutableStateOf(0) }
    Chips(listOf(0, 1, 2), r, { stringResource(R.string.photoedit_output, channel(it + 1)) }) { r = it }
    for (c in 0..3) ValueSlider(if (c == 3) stringResource(R.string.photoedit_constant) else channel(c + 1), a.rows[r][c].toFloat(), -200f..200f, if (c == r) 100f else 0f, onDone = done) { v ->
        live(a.copy(rows = a.rows.mapIndexed { n, row -> if (n == r) row.mapIndexed { m, y -> if (m == c) v.roundToInt() else y } else row }))
    }
}
