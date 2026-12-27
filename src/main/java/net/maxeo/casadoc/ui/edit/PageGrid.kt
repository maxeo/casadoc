package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.pages.PageRender
import net.maxeo.casadoc.pages.SheetSetup
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.tools.SheetKind
import net.maxeo.casadoc.pdf.PhotoPlace
import net.maxeo.casadoc.ui.Icons

/** Le pagine in fila: si tocca per aprirle, si trascinano per spostarle, e tenendole premute senza muoverle si comincia a sceglierle. */
@Composable
internal fun PageGrid(model: AppViewModel, grid: LazyGridState, selected: Set<String>, onOpen: (String) -> Unit, onSelect: (String) -> Unit, onAdd: () -> Unit, onDrop: (ids: Set<String>, held: String, target: String) -> Unit) {
    val making = model.photoPdf
    val bounds = remember { mutableStateMapOf<String, Rect>() }
    var gridBox by remember { mutableStateOf(Rect.Zero) }
    val hold = remember { PageHold() }
    val slop = LocalViewConfiguration.current.touchSlop
    val touch = LocalHapticFeedback.current
    // si rilegge tutto a ogni gesto: può essere cominciato in una composizione di prima
    val chosen by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val dropOn by rememberUpdatedState(onDrop)
    fun carried(): Set<String> = hold.page?.takeIf { hold.moved }?.let { if (it in chosen) chosen else setOf(it) }.orEmpty()
    fun target(ids: Set<String>) = if (ids.isEmpty()) null else bounds.entries.firstOrNull { it.key !in ids && it.value.contains(hold.finger) }?.key
    val carried = carried()
    val over = target(carried)
    LaunchedEffect(hold.page, hold.moved) {
        // vicino ai bordi la griglia scorre da sola
        while (hold.page != null && hold.moved) {
            val edge = 120f
            val by = when {
                hold.finger.y < gridBox.top + edge -> -18f
                hold.finger.y > gridBox.bottom - edge -> 18f
                else -> 0f
            }
            if (by != 0f) grid.scrollBy(by)
            delay(16)
        }
    }
    fun end() {
        val held = hold.page ?: return
        val ids = carried()
        val target = target(ids)
        val moved = hold.moved
        hold.page = null
        if (!moved) select(held) else if (target != null) dropOn(ids, held, target)
    }
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.fillMaxSize().onGloballyPositioned { gridBox = it.boundsInRoot() }, grid,
        PaddingValues(14.dp, 6.dp, 14.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(14.dp), horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        itemsIndexed(making.photos, { _, p -> p.id }) { i, page ->
            val id = page.id
            val drag = Dragging({ at, now ->
                hold.start(id, at, now)
                if (!now) touch.performHapticFeedback(HapticFeedbackType.LongPress)
            }, { hold.move(it, slop) }, ::end) { hold.page = null }
            PageTile(
                model, page, i, making.photos.size, if (selected.isEmpty()) null else id in selected, id in carried, over == id,
                Modifier.animateItem().onGloballyPositioned { bounds[id] = it.boundsInRoot() }, drag, { if (chosen.isEmpty()) onOpen(id) else select(id) }, { select(id) },
            )
            DisposableEffect(id) { onDispose { bounds.remove(id) } }
        }
        if (selected.isEmpty()) item(key = "add") {
            Box(
                Modifier.fillMaxWidth().aspectRatio(210f / 297f).clip(RoundedCornerShape(8.dp)).border(BorderStroke(2.dp, MaterialTheme.colorScheme.outlineVariant), RoundedCornerShape(8.dp))
                    .clickable(role = Role.Button, onClick = onAdd),
                Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Icon(Icons.Add, null, tint = MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.pages_add), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

/** La pagina sotto il dito: finché non si muove, tenerla premuta vuol dire sceglierla. I punti sono dello schermo intero. */
private class PageHold {
    var page by mutableStateOf<String?>(null)
    var finger by mutableStateOf(Offset.Zero)
    var moved by mutableStateOf(false)
    private var origin = Offset.Zero

    fun start(id: String, at: Offset, now: Boolean) {
        page = id
        finger = at
        origin = at
        moved = now
    }

    fun move(at: Offset, slop: Float) {
        finger = at
        if ((at - origin).getDistance() > slop) moved = true
    }
}

/** Cosa fare tenendo premuta o trascinando una pagina; i punti sono dello schermo intero. */
private class Dragging(val start: (Offset, Boolean) -> Unit, val move: (Offset) -> Unit, val end: () -> Unit, val cancel: () -> Unit)

/** Trascina subito ([now]) o dopo aver tenuto premuto; i punti si portano sullo schermo intero con le coordinate dell'elemento stesso. */
@Composable
private fun Modifier.dragging(key: Any, d: Dragging, now: Boolean): Modifier {
    var here by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // scorrendo lontano la pagina uscirebbe dalla griglia, e il gesto con lei
    val container = LocalPinnableContainer.current
    var pin by remember { mutableStateOf<PinnableContainer.PinnedHandle?>(null) }
    fun release() {
        pin?.release()
        pin = null
    }
    fun begin(at: Offset) {
        release()
        pin = container?.pin()
        d.start(here?.localToRoot(at) ?: Offset.Zero, now)
    }
    fun move(at: Offset) = d.move(here?.localToRoot(at) ?: Offset.Zero)
    fun end() {
        release()
        d.end()
    }
    fun cancel() {
        release()
        d.cancel()
    }
    return onGloballyPositioned { here = it }.pointerInput(key, now) {
        if (now) detectDragGestures(::begin, ::end, ::cancel) { change, _ -> move(change.position) }
        else detectDragGesturesAfterLongPress(::begin, ::end, ::cancel) { change, _ -> move(change.position) }
    }
}

/** Una pagina della griglia; [selected] è null se non se ne stanno scegliendo. */
@Composable
private fun PageTile(model: AppViewModel, page: PhotoPage, index: Int, count: Int, selected: Boolean?, dragged: Boolean, over: Boolean, modifier: Modifier, drag: Dragging, onTap: () -> Unit, onSelect: () -> Unit) {
    val making = model.photoPdf
    val shown by rememberPage(page, PagePreviews.SMALL)
    val adjusted = !page.look.plain
    val label = stringResource(if (selected != null) R.string.edit_page else if (adjusted) R.string.pages_open_adjusted else if (!page.picture && making.kind(page).let { it == null || it == SheetKind.TEXT }) R.string.pages_open_pdf else R.string.pages_open, index + 1)
    val earlier = stringResource(R.string.edit_page_earlier, index + 1)
    val later = stringResource(R.string.edit_page_later, index + 1)
    val turn = stringResource(R.string.scan_turn, index + 1)
    val select = stringResource(R.string.common_select)
    val grip = stringResource(R.string.pages_move, index + 1)
    val steps = buildList {
        if (index > 0) add(CustomAccessibilityAction(earlier) { making.move(page.id, -1); true })
        if (index < count - 1) add(CustomAccessibilityAction(later) { making.move(page.id, 1); true })
    }
    Column(modifier.alpha(if (dragged) 0.45f else 1f)) {
        Box(Modifier.fillMaxWidth().aspectRatio(210f / 297f)) {
            Box(
                Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp))
                    .then(if (over || selected == true) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(6.dp)) else Modifier)
                    // il trascinamento sta dentro: chi tiene premuto e lascia andare sceglie, e il tocco non deve aprire la pagina
                    .clickable(onClick = onTap).dragging(page.id, drag, now = false)
                    .semantics {
                        contentDescription = label
                        if (selected == null) {
                            role = Role.Button
                            onLongClick(select) { onSelect(); true }
                        } else {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(selected)
                        }
                        customActions = steps + CustomAccessibilityAction(turn) { making.turn(setOf(page.id)); true }
                    },
            ) {
                val s = shown
                if (s == null) Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceContainerHigh))
                else PagePaper(s, making.sheet, page.result, Modifier.fillMaxSize().then(if (selected == true) Modifier.padding(3.dp) else Modifier))
                if (selected != null) Box(
                    Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).background(if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.8f), CircleShape)
                        .border(2.dp, if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.outline, CircleShape), Alignment.Center,
                ) { if (selected) Icon(Icons.Check, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimary) }
            }
            if (selected == null) IconButton({ making.turn(setOf(page.id)) }, Modifier.align(Alignment.BottomEnd).size(48.dp)) {
                Box(Modifier.size(34.dp).background(Color.Black.copy(alpha = 0.6f), CircleShape), Alignment.Center) { Icon(Icons.Rotate, turn, Modifier.size(20.dp), Color.White) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (adjusted) stringResource(R.string.pages_number_adjusted, index + 1) else "${index + 1}", Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Box(
                Modifier.size(48.dp).dragging(page.id, drag, now = true).semantics(mergeDescendants = true) {
                    contentDescription = grip
                    customActions = steps
                },
                Alignment.Center,
            ) { Icon(PageIcons.Grip, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}

/** Dove sta la pagina nel riquadro e dove sta l'immagine sulla pagina, in punti dello schermo. */
internal class PaperLayout(val paper: Rect, val image: Rect)

/** La pagina nel riquadro [box]: il foglio con le sue proporzioni e l'immagine al suo posto, coi margini, come nel PDF. */
internal fun placeOf(shown: PagePreviews.Shown, setup: SheetSetup, page: PhotoPage): PhotoPlace {
    // la pagina di un altro PDF è già un foglio
    if (!page.picture) return PhotoPlace(shown.width.toFloat(), shown.height.toFloat(), 0f, 0f, shown.width.toFloat(), shown.height.toFloat())
    val scan = page.scan
    val photo = shown.photo
    if (photo != null) return PageRender.size(photo[0], photo[1], shown.turn, shown.look, setup.side(scan)).let { (w, h) -> setup.place(scan, w, h) }
    // misure che non si sanno: si suppone che la foto arrivi al lato della qualità
    val grow = setup.side(scan).toFloat() / maxOf(shown.width, shown.height)
    return setup.place(scan, (shown.width * grow).roundToInt().coerceAtLeast(1), (shown.height * grow).roundToInt().coerceAtLeast(1))
}

internal fun paperLayout(shown: PagePreviews.Shown, setup: SheetSetup, page: PhotoPage, box: Size): PaperLayout {
    val at = placeOf(shown, setup, page)
    val scale = minOf(box.width / at.pageWidth, box.height / at.pageHeight)
    val pw = at.pageWidth * scale
    val ph = at.pageHeight * scale
    val left = (box.width - pw) / 2
    val top = (box.height - ph) / 2
    // nel PDF y va dal basso
    val image = Rect(left + at.x * scale, top + (at.pageHeight - at.y - at.height) * scale, left + (at.x + at.width) * scale, top + (at.pageHeight - at.y) * scale)
    return PaperLayout(Rect(left, top, left + pw, top + ph), image)
}

internal fun DrawScope.drawPaper(shown: PagePreviews.Shown, layout: PaperLayout) {
    drawRect(Color.White, layout.paper.topLeft, layout.paper.size)
    drawImage(
        shown.image, IntOffset.Zero, IntSize(shown.image.width, shown.image.height), IntOffset(layout.image.left.roundToInt(), layout.image.top.roundToInt()),
        IntSize(layout.image.width.roundToInt().coerceAtLeast(1), layout.image.height.roundToInt().coerceAtLeast(1)), filterQuality = FilterQuality.Medium,
    )
}

@Composable
internal fun PagePaper(shown: PagePreviews.Shown, setup: SheetSetup, page: PhotoPage, modifier: Modifier) = Canvas(modifier) { drawPaper(shown, paperLayout(shown, setup, page, size)) }
