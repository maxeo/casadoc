package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.pages.Corners
import net.maxeo.casadoc.pages.PageLook
import net.maxeo.casadoc.pages.Spot
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.tools.SheetKind
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.ZoomBox
import net.maxeo.casadoc.ui.ZoomState
import net.maxeo.casadoc.ui.hyphenated

private enum class Tool { NONE, LOOK, LIGHT, CROP }

/** Una pagina grande, com'è nel PDF: si ingrandisce, si passa alle vicine, si regola coi comandi in basso. */
@Composable
internal fun PageScreen(model: AppViewModel, index: Int, onIndex: (Int) -> Unit, onClose: () -> Unit, offer: Offer) {
    val making = model.photoPdf
    val context = LocalContext.current
    var tool by rememberSaveable { mutableStateOf(Tool.LOOK) }
    val count = making.photos.size
    val pager = rememberPagerState(index) { making.photos.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(index) { if (pager.currentPage != index) pager.scrollToPage(index) }
    LaunchedEffect(pager.settledPage) { if (pager.settledPage != index) onIndex(pager.settledPage) }
    val page = making.photos[index]
    // di una pagina di un PDF si può regolare l'immagine, che si fa quando serve
    val ready = page.picture || page.cut != null
    val kind = making.kind(page)
    var asking by rememberSaveable { mutableStateOf<Tool?>(null) }
    var flattening by remember { mutableStateOf(false) }
    fun flatten(next: Tool) {
        flattening = true
        scope.launch {
            if (making.flatten(page.id)) tool = next else offer(context.getString(R.string.pages_flat_failed), null)
            flattening = false
        }
    }
    fun choose(next: Tool) = when {
        ready -> tool = if (tool == next) Tool.NONE else next
        flattening -> Unit
        kind == SheetKind.PHOTO -> flatten(next)
        else -> asking = next
    }
    if (tool == Tool.CROP && ready) {
        CropScreen(model, page.flat, offer) { tool = Tool.LOOK }
        return
    }
    asking?.let { next -> ConfirmDialog(stringResource(R.string.pages_flat_title), stringResource(R.string.pages_flat_text), stringResource(R.string.pdftools_continue), danger = false, { asking = null }) { flatten(next) } }
    var zoomed by remember { mutableStateOf(false) }
    var comparing by remember { mutableStateOf(false) }
    var sliding by remember { mutableStateOf(false) }
    val states = remember { mutableMapOf<String, ZoomState>() }
    val zoom = states.getOrPut(page.id) { ZoomState() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 4.dp, top = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_back), onClick = onClose)
                Text(stringResource(R.string.pages_of, index + 1, count), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                IconAction(Icons.PreviousPage, stringResource(R.string.pages_previous), enabled = index > 0) { scope.launch { pager.animateScrollToPage(index - 1) } }
                IconAction(Icons.NextPage, stringResource(R.string.pages_next), enabled = index < count - 1) { scope.launch { pager.animateScrollToPage(index + 1) } }
            }
            @Composable
            fun pageArea(modifier: Modifier) {
                Box(modifier.clipToBounds()) {
                    HorizontalPager(pager, Modifier.fillMaxSize(), userScrollEnabled = !zoomed, key = { making.photos.getOrNull(it)?.id ?: it }) { i ->
                        val p = making.photos.getOrNull(i) ?: return@HorizontalPager
                        PageZoom(model, p, states.getOrPut(p.id) { ZoomState() }, i == pager.currentPage, comparing && i == index, sliding) { zoomed = it }
                    }
                    val showOriginal = stringResource(R.string.pages_show_original)
                    val showResult = stringResource(R.string.pages_show_result)
                    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(10.dp), Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally)) {
                        if (ready) Pill(stringResource(R.string.pages_hold_original), Modifier.pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown()
                                comparing = true
                                waitForUpOrCancellation()
                                comparing = false
                            }
                        }.semantics {
                            role = Role.Button
                            stateDescription = if (comparing) showOriginal else ""
                            onClick(if (comparing) showResult else showOriginal) { comparing = !comparing; true }
                        })
                        Pill(stringResource(if (zoomed) R.string.pages_whole_view else R.string.pages_zoom), Modifier.clickable(role = Role.Button) {
                            if (zoomed) zoom.reset() else zoom.toggle(Offset(zoom.size.width / 2f, zoom.size.height / 2f), scope)
                        })
                    }
                }
            }
            @Composable
            fun toolArea(modifier: Modifier, side: Boolean) {
                Surface(modifier, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.navigationBarsPadding().then(if (side) Modifier.verticalScroll(rememberScrollState()) else Modifier)) {
                        if (flattening) LinearProgressIndicator(Modifier.fillMaxWidth())
                        if (ready) when (tool) {
                            Tool.LOOK -> LookPanel(model, page.flat)
                            Tool.LIGHT -> LightPanel(model, page.flat) { sliding = it }
                            else -> {}
                        }
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
                            // su una pagina di solo testo non c'è niente da raddrizzare: si gira o si toglie
                            if (ready || kind == SheetKind.PHOTO || kind == SheetKind.MIXED) {
                                ToolButton(PageIcons.Crop, stringResource(R.string.pages_crop), false) { choose(Tool.CROP) }
                                ToolButton(PageIcons.Look, stringResource(R.string.pages_look), ready && tool == Tool.LOOK) { choose(Tool.LOOK) }
                                ToolButton(PageIcons.Light, stringResource(R.string.pages_light), ready && tool == Tool.LIGHT) { choose(Tool.LIGHT) }
                            }
                            ToolButton(Icons.Rotate, stringResource(R.string.pages_turn), false) { making.turn(setOf(page.id)) }
                            ToolButton(Icons.Trash, stringResource(R.string.pages_remove), false, MaterialTheme.colorScheme.error) {
                                val undo = making.remove(setOf(page.id))
                                if (making.photos.isEmpty()) onClose() else onIndex(index.coerceAtMost(making.photos.size - 1))
                                offer(context.getString(R.string.pages_removed), undo)
                            }
                        }
                    }
                }
            }
            // con poco spazio in altezza (telefono coricato) i comandi vanno di lato: la pagina resta grande
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val panel = minOf(420.dp, maxWidth / 2)
                if (maxWidth > maxHeight && maxHeight < 560.dp) Row(Modifier.fillMaxSize()) {
                    pageArea(Modifier.weight(1f).fillMaxHeight())
                    toolArea(Modifier.width(panel).fillMaxHeight(), true)
                } else Column(Modifier.fillMaxSize()) {
                    pageArea(Modifier.weight(1f).fillMaxWidth())
                    toolArea(Modifier.fillMaxWidth(), false)
                }
            }
        }
    }
}

@Composable
private fun RowScope.Pill(text: String, modifier: Modifier) = Box(
    Modifier.weight(1f, fill = false).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(Color.Black.copy(alpha = 0.72f)).then(modifier).padding(horizontal = 16.dp, vertical = 8.dp),
    Alignment.Center,
) { Text(text, color = Color.White, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) }

/** Un comando della barra in basso; acceso se il suo pannello è aperto. */
@Composable
private fun RowScope.ToolButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, on: Boolean, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    val shade = if (on) MaterialTheme.colorScheme.onSecondaryContainer else color
    Column(
        Modifier.weight(1f).padding(vertical = 6.dp).clip(RoundedCornerShape(14.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
            .clickable(role = Role.Button, onClick = onClick).semantics { if (on) stateDescription = "✓" }.heightIn(min = 60.dp).padding(horizontal = 2.dp, vertical = 6.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), shade)
        Text(label, style = MaterialTheme.typography.labelMedium.hyphenated(), color = shade, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis)
    }
}

/** La pagina sul foglio, da ingrandire. Ingrandita mostra il JPEG vero che andrà nel PDF; [comparing] mostra la foto senza regolazioni. */
@Composable
private fun PageZoom(model: AppViewModel, page: PhotoPage, state: ZoomState, current: Boolean, comparing: Boolean, sliding: Boolean, onZoomed: (Boolean) -> Unit) {
    val making = model.photoPdf
    // trascinando un cursore si lavora su una copia più piccola, così risponde subito
    val shown by rememberPage(page, if (sliding) PagePreviews.SMALL else PagePreviews.LARGE)
    val original by rememberPage(page, PagePreviews.LARGE, PageLook(), page.turn)
    val exact by rememberExactPage(page, making.sheet, current && state.scale > 1.01f && !sliding)
    val s = shown
    Box(Modifier.fillMaxSize().padding(16.dp)) {
        if (s == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
            return@Box
        }
        val at = placeOf(s, making.sheet, page.result)
        state.shape = Size(at.pageWidth, at.pageHeight)
        val o = original
        ZoomBox(state, stringResource(R.string.pages_page_preview, making.photos.indexOf(page) + 1), current, onZoomed, {}, {
            // qui si disegna nelle misure della pagina, non in quelle dello schermo
            val box = state.shape
            if (comparing && o != null) {
                val scale = minOf(box.width / o.width, box.height / o.height)
                val w = o.width * scale
                val h = o.height * scale
                drawImage(o.image, IntOffset.Zero, IntSize(o.image.width, o.image.height), IntOffset(((box.width - w) / 2).roundToInt(), ((box.height - h) / 2).roundToInt()), IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium)
            } else {
                val layout = paperLayout(s, making.sheet, page.result, box)
                val e = exact
                if (e != null) {
                    drawRect(Color.White, layout.paper.topLeft, layout.paper.size)
                    drawImage(e, IntOffset.Zero, IntSize(e.width, e.height), IntOffset(layout.image.left.roundToInt(), layout.image.top.roundToInt()), IntSize(layout.image.width.roundToInt(), layout.image.height.roundToInt()), filterQuality = FilterQuality.Low)
                } else drawPaper(s, layout)
            }
        }) {}
    }
}

@Composable
private fun SameLookRow(model: AppViewModel, page: PhotoPage) {
    val making = model.photoPdf
    Row(
        Modifier.fillMaxWidth().toggleable(making.sameLook, role = Role.Switch) { making.shareLook(it, page) }.heightIn(min = 52.dp),
        Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.pages_all), Modifier.weight(1f))
        Switch(making.sameLook, null)
    }
}

/** Gli aspetti, ognuno con la sua miniatura vera della pagina. */
@Composable
private fun LookPanel(model: AppViewModel, page: PhotoPage) {
    val making = model.photoPdf
    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).selectableGroup(), Arrangement.spacedBy(10.dp)) {
            for (a in Appearance.entries) {
                val on = page.look.appearance == a
                val thumb by rememberPage(page, PagePreviews.SMALL, page.look.copy(appearance = a), page.turn, 200)
                Column(
                    Modifier.width(84.dp).clip(RoundedCornerShape(10.dp)).selectable(on, role = Role.RadioButton) { making.adjust(page, page.look.copy(appearance = a)) }.padding(bottom = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(Modifier.size(76.dp, 84.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(3.dp, if (on) MaterialTheme.colorScheme.primary else Color.Transparent, RoundedCornerShape(10.dp))) {
                        thumb?.let { t -> Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                            val scale = maxOf(size.width / t.width, size.height / t.height)
                            val w = t.width * scale
                            val h = t.height * scale
                            drawImage(t.image, IntOffset.Zero, IntSize(t.image.width, t.image.height), IntOffset(((size.width - w) / 2).roundToInt(), 0), IntSize(w.roundToInt(), h.roundToInt()), filterQuality = FilterQuality.Medium)
                        } }
                    }
                    Text(stringResource(appearanceName(a)), Modifier.padding(top = 4.dp), style = MaterialTheme.typography.labelMedium.hyphenated(), textAlign = TextAlign.Center, color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        SameLookRow(model, page)
    }
}

internal fun appearanceName(a: Appearance) = when (a) {
    Appearance.ORIGINAL -> R.string.pages_look_original
    Appearance.DOCUMENT -> R.string.pages_look_document
    Appearance.GREY -> R.string.pages_look_grey
    Appearance.BLACK_WHITE -> R.string.pages_look_black_white
    Appearance.VIVID -> R.string.pages_look_vivid
}

/** Luce e contrasto, coi conti del ritocco delle foto. */
@Composable
private fun LightPanel(model: AppViewModel, page: PhotoPage, onSliding: (Boolean) -> Unit) {
    val making = model.photoPdf
    Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp)) {
        @Composable
        fun slider(label: Int, value: Float, set: (Float) -> PageLook) = Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val name = stringResource(label)
            Text(name, Modifier.widthIn(min = 84.dp, max = 120.dp))
            Slider(value, {
                onSliding(true)
                making.adjust(page, set((it * 50).roundToInt() / 50f))
            }, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = -1f..1f, onValueChangeFinished = { onSliding(false) })
            Text("${(value * 50).roundToInt()}", Modifier.width(40.dp), textAlign = TextAlign.End, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        slider(R.string.pages_light, page.look.light) { page.look.copy(light = it) }
        slider(R.string.pages_contrast, page.look.contrast) { page.look.copy(contrast = it) }
        SameLookRow(model, page)
    }
}

/** Da un punto della foto non girata a dove si vede sulla foto girata di [quarters] quarti, e indietro. */
private fun shown(s: Spot, quarters: Int) = when (quarters) { 1 -> Spot(1 - s.y, s.x); 2 -> Spot(1 - s.x, 1 - s.y); 3 -> Spot(s.y, 1 - s.x); else -> s }
private fun unshown(s: Spot, quarters: Int) = when (quarters) { 1 -> Spot(s.y, 1 - s.x); 2 -> Spot(1 - s.x, 1 - s.y); 3 -> Spot(1 - s.y, s.x); else -> s }

/** Il ritaglio: quattro angoli da mettere sui bordi del foglio, con la lente sotto il dito. */
@Composable
private fun CropScreen(model: AppViewModel, page: PhotoPage, offer: Offer, onClose: () -> Unit) {
    val making = model.photoPdf
    val context = LocalContext.current
    val quarters = (page.turn / 90) % 4
    var saved by rememberSaveable(page.id) { mutableStateOf((page.look.corners ?: Corners.WHOLE).points.map { shown(it, quarters) }.let { Corners(it).encoded() }) }
    val points = Corners.decode(saved)?.points ?: Corners.WHOLE.points
    fun set(p: List<Spot>) { saved = Corners(p).encoded() }
    val photo by rememberPage(page, PagePreviews.LARGE, PageLook(), page.turn)
    var box by remember { mutableStateOf(Size.Zero) }
    var active by remember { mutableStateOf<Int?>(null) }
    var finding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val pad = with(density) { 30.dp.toPx() }
    val p = photo
    val area = if (p == null || box.width <= 0) Rect.Zero else {
        val scale = minOf((box.width - 2 * pad) / p.width, (box.height - 2 * pad) / p.height)
        val w = p.width * scale
        val h = p.height * scale
        Rect((box.width - w) / 2, (box.height - h) / 2, (box.width + w) / 2, (box.height + h) / 2)
    }
    fun screen(s: Spot) = Offset(area.left + s.x.toFloat() * area.width, area.top + s.y.toFloat() * area.height)
    val names = listOf(R.string.pages_corner_top_left, R.string.pages_corner_top_right, R.string.pages_corner_bottom_right, R.string.pages_corner_bottom_left).map { stringResource(it) }
    val moves = listOf(R.string.pages_corner_left, R.string.pages_corner_right, R.string.pages_corner_up, R.string.pages_corner_down).map { stringResource(it) }
    val primary = MaterialTheme.colorScheme.primary

    TopBackHandler(model, onClose)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 4.dp, end = 8.dp, top = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Close, stringResource(R.string.pages_crop_cancel), onClick = onClose)
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.pages_crop), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.pages_crop_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Button({
                    // prima si controlla com'è, incrociato o no; poi si rimette in ordine, l'alto a sinistra per primo
                    val chosen = Corners(points.map { unshown(it, quarters) })
                    val (w, h) = if (quarters % 2 == 0) (p?.width ?: 1) to (p?.height ?: 1) else (p?.height ?: 1) to (p?.width ?: 1)
                    when {
                        chosen.whole -> { making.adjust(page, page.look.copy(corners = null)); onClose() }
                        chosen.usable(w, h) -> { making.adjust(page, page.look.copy(corners = chosen.ordered())); onClose() }
                        else -> offer(context.getString(R.string.pages_bad_corners), null)
                    }
                }, Modifier.heightIn(min = 48.dp), enabled = p != null) { Text(stringResource(R.string.common_done)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth().onSizeChanged { box = Size(it.width.toFloat(), it.height.toFloat()) }) {
                if (p == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
                else {
                    Canvas(Modifier.fillMaxSize()) {
                        drawImage(p.image, IntOffset.Zero, IntSize(p.image.width, p.image.height), IntOffset(area.left.roundToInt(), area.top.roundToInt()), IntSize(area.width.roundToInt(), area.height.roundToInt()), filterQuality = FilterQuality.Medium)
                        val corners = points.map(::screen)
                        val quad = Path().apply { moveTo(corners[0].x, corners[0].y); corners.drop(1).forEach { lineTo(it.x, it.y) }; close() }
                        val outside = Path().apply { fillType = PathFillType.EvenOdd; addRect(Rect(Offset.Zero, size)); addPath(quad) }
                        drawPath(outside, Color.Black.copy(alpha = 0.6f))
                        drawPath(quad, primary, style = Stroke(2.5.dp.toPx()))
                        // la lente: il punto sotto il dito, ingrandito, un po' più in alto perché il dito non lo copra
                        active?.let { i ->
                            val at = corners[i]
                            val r = 56.dp.toPx()
                            val center = Offset(at.x.coerceIn(r, size.width - r), (at.y - r - 40.dp.toPx()).let { if (it < r) at.y + r + 40.dp.toPx() else it })
                            val zoom = 2.5f
                            val circle = Path().apply { addOval(Rect(center, r)) }
                            clipPath(circle) {
                                drawRect(Color.Black, center - Offset(r, r), Size(2 * r, 2 * r))
                                val scale = area.width / p.image.width * zoom
                                val srcX = (at.x - area.left) / area.width * p.image.width
                                val srcY = (at.y - area.top) / area.height * p.image.height
                                drawImage(p.image, IntOffset.Zero, IntSize(p.image.width, p.image.height), IntOffset((center.x - srcX * scale).roundToInt(), (center.y - srcY * scale).roundToInt()),
                                    IntSize((p.image.width * scale).roundToInt(), (p.image.height * scale).roundToInt()), filterQuality = FilterQuality.Medium)
                                drawLine(primary, center - Offset(12.dp.toPx(), 0f), center + Offset(12.dp.toPx(), 0f), 2.dp.toPx())
                                drawLine(primary, center - Offset(0f, 12.dp.toPx()), center + Offset(0f, 12.dp.toPx()), 2.dp.toPx())
                            }
                            drawCircle(Color.White, r, center, style = Stroke(3.dp.toPx()))
                        }
                    }
                    points.forEachIndexed { i, s ->
                        val at = screen(s)
                        val half = with(density) { 24.dp.toPx() }
                        val nudge = { dx: Double, dy: Double -> set(points.toMutableList().also { it[i] = Spot((s.x + dx).coerceIn(0.0, 1.0), (s.y + dy).coerceIn(0.0, 1.0)) }); true }
                        Box(
                            Modifier.offset { IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt()) }.size(48.dp)
                                .pointerInput(i, area) {
                                    detectDragGestures(onDragStart = { active = i }, onDragEnd = { active = null }, onDragCancel = { active = null }) { change, drag ->
                                        change.consume()
                                        val now = Corners.decode(saved)?.points ?: return@detectDragGestures
                                        val c = now[i]
                                        set(now.toMutableList().also { it[i] = Spot((c.x + drag.x / area.width).coerceIn(0.0, 1.0), (c.y + drag.y / area.height).coerceIn(0.0, 1.0)) })
                                    }
                                }
                                .semantics {
                                    contentDescription = names[i]
                                    customActions = listOf(
                                        CustomAccessibilityAction(moves[0]) { nudge(-0.01, 0.0) }, CustomAccessibilityAction(moves[1]) { nudge(0.01, 0.0) },
                                        CustomAccessibilityAction(moves[2]) { nudge(0.0, -0.01) }, CustomAccessibilityAction(moves[3]) { nudge(0.0, 0.01) },
                                    )
                                },
                            Alignment.Center,
                        ) { Box(Modifier.size(24.dp).clip(CircleShape).background(primary).border(3.dp, Color.White, CircleShape)) }
                    }
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 4.dp)) {
                    ToolButton(PageIcons.Look, stringResource(if (finding) R.string.pages_finding_one else R.string.pages_find), false) {
                        if (finding) return@ToolButton
                        finding = true
                        scope.launch {
                            val found = withContext(Dispatchers.Default) { making.findSheet(page) }
                            finding = false
                            if (found == null) {
                                set(Corners.WHOLE.points.map { shown(it, quarters) })
                                offer(context.getString(R.string.pages_sheet_not_found), null)
                            } else {
                                set(found.points.map { shown(it, quarters) })
                                offer(context.getString(R.string.pages_sheet_found), null)
                            }
                        }
                    }
                    ToolButton(PageIcons.Whole, stringResource(R.string.pages_whole), false) { set(Corners.WHOLE.points.map { shown(it, quarters) }) }
                }
            }
        }
    }
}
