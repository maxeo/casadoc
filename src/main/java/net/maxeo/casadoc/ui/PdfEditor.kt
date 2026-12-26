package net.maxeo.casadoc.ui

import android.graphics.Paint
import android.graphics.Typeface
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.CheckShape
import net.maxeo.casadoc.pdf.Content
import net.maxeo.casadoc.pdf.Leaf
import net.maxeo.casadoc.pdf.Mark
import net.maxeo.casadoc.pdf.PdfEditing
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.PhoneLetters
import net.maxeo.casadoc.pdf.TextShape
import java.time.LocalDate

/** Le modifiche in corso al PDF dell'allegato [item]: le pagine che restano e quello che ci si è messo sopra. */
class PdfEdit(val item: String, count: Int, page: Int) {
    val leaves = mutableStateListOf<Leaf>().apply { repeat(count) { add(Leaf(it)) } }
    val marks = mutableStateListOf<Mark>()

    /** Il posto della pagina che si guarda in [leaves]. */
    var at by mutableIntStateOf(page)
    var selected by mutableStateOf<Int?>(null)
    var changed by mutableStateOf(false)
        private set

    /** Si è entrati per firmare: il riquadro si mette da sé. */
    var signFirst = false

    /** Si è entrati per scrivere: il testo si chiede subito. */
    var writeFirst = false
    private var next = 0

    val leaf get() = leaves[at]

    fun add(left: Float, top: Float, width: Float, height: Float, content: Content) {
        val w = width.coerceAtMost(1f)
        val h = height.coerceAtMost(1f)
        marks += Mark(next, leaf.index, left.coerceIn(0f, 1 - w), top.coerceIn(0f, 1 - h), w, h, content)
        selected = next++
        // un riquadro vuoto non è ancora una modifica
        if (content !is Content.Ink) changed = true
    }

    private fun update(id: Int, change: (Mark) -> Mark) {
        val i = marks.indexOfFirst { it.id == id }
        if (i < 0) return
        marks[i] = change(marks[i])
        if ((marks[i].content as? Content.Ink)?.signature != null || marks[i].content !is Content.Ink) changed = true
    }

    fun move(id: Int, dx: Float, dy: Float) = update(id) { it.copy(left = (it.left + dx).coerceIn(0f, 1 - it.width), top = (it.top + dy).coerceIn(0f, 1 - it.height)) }

    /** Allarga e allunga dall'angolo in basso a destra; solo l'evidenziatore cambia forma. */
    fun stretch(id: Int, dx: Float, dy: Float) = update(id) {
        if (it.content == Content.Highlight) it.copy(width = (it.width + dx).coerceIn(minOf(0.01f, 1 - it.left), 1 - it.left), height = (it.height + dy).coerceIn(minOf(0.006f, 1 - it.top), 1 - it.top))
        else scaled(it, (it.width + dx) / it.width)
    }

    fun scale(id: Int, by: Float) = update(id) { scaled(it, by) }

    private fun scaled(m: Mark, by: Float): Mark {
        val k = by.coerceAtMost(minOf((1 - m.left) / m.width, (1 - m.top) / m.height)).coerceAtLeast(minOf(1f, SMALLEST / maxOf(m.width, m.height)))
        return m.copy(width = m.width * k, height = m.height * k)
    }

    /** Cambia il contenuto; il riquadro tiene l'angolo in alto a sinistra. */
    fun replace(id: Int, content: Content, width: Float, height: Float) = update(id) {
        val k = minOf(1f, 1 / width, 1 / height)
        it.copy(left = it.left.coerceAtMost(1 - width * k), top = it.top.coerceAtMost(1 - height * k), width = width * k, height = height * k, content = content)
    }

    fun remove(id: Int) {
        marks.removeAll { it.id == id }
        selected = null
    }

    fun turn() {
        leaves[at] = leaf.copy(turn = (leaf.turn + 90) % 360)
        changed = true
    }

    fun shift(by: Int) {
        leaves.add(at + by, leaves.removeAt(at))
        at += by
        changed = true
    }

    fun dropPage() {
        val gone = leaf.index
        marks.removeAll { it.page == gone }
        if (at == leaves.lastIndex) {
            at--
            leaves.removeAt(at + 1)
        } else leaves.removeAt(at)
        selected = null
        changed = true
    }

    /** Quello che finisce nel PDF: i riquadri della firma rimasti vuoti no. */
    fun finished() = marks.filter { (it.content as? Content.Ink)?.let { c -> c.signature != null } ?: true }

    private companion object {
        const val SMALLEST = 0.012f
    }
}

private class TextRequest(val mark: Mark?)

/** Le modifiche a un PDF: si aggiunge un elemento, lo si trascina al suo posto, e toccandolo escono i suoi pulsanti. */
@Composable
fun PdfEditor(pages: PdfPages, edit: PdfEdit, copied: MutableState<CopiedSignature?>, say: (UiText) -> Unit, onClose: () -> Unit, onSave: () -> Unit) {
    val context = LocalContext.current
    val density = LocalDensity.current
    var drawing by rememberSaveable { mutableStateOf<Int?>(null) }
    var typing by remember { mutableStateOf<TextRequest?>(null) }
    var held by remember { mutableStateOf<Mark?>(null) }
    var dropping by remember { mutableStateOf<Mark?>(null) }
    var droppingPage by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    // le misure dei caratteri si leggono da un file: meglio prima che servano
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            PDFBoxResourceLoader.init(context.applicationContext)
            TextShape.width("a")
        }
    }
    val ink = edit.marks.firstOrNull { it.id == drawing }
    LightSystemIcons(false)
    fun close() = if (edit.changed) leaving = true else onClose()

    val leaf = edit.leaf
    val picture by rememberPage(pages, leaf.index, 2800, leaf.turn)
    val bitmap = picture?.bitmap
    val aspect = if (bitmap == null) 0.707f else bitmap.width.toFloat() / bitmap.height
    var scale by remember(leaf.index, leaf.turn) { mutableFloatStateOf(1f) }
    var offset by remember(leaf.index, leaf.turn) { mutableStateOf(Offset.Zero) }
    var shown by remember { mutableStateOf(Size(1f, 1f)) }
    // un carattere da 11 punti su un foglio A4
    val em = 11f / 842 * maxOf(1f, aspect)

    // al centro di quello che si vede
    fun put(width: Float, height: Float, content: Content, down: Float = 0f) =
        edit.add(0.5f - offset.x / (shown.width * scale) - width / 2, 0.5f + down - offset.y / (shown.height * scale) - height / 2, width, height, content)
    fun putSignature() = (0.4f / scale).let { put(it, it * aspect / 3, Content.Ink(emptyList(), null), 0.1f / scale) }

    LaunchedEffect(bitmap) {
        if (bitmap != null && edit.signFirst) {
            edit.signFirst = false
            putSignature()
        }
        if (bitmap != null && edit.writeFirst) {
            edit.writeFirst = false
            typing = TextRequest(null)
        }
    }

    if (drawing != null && ink != null) {
        SignaturePad((ink.content as Content.Ink).raw, { drawing = null }) { c ->
            c.signature?.let { edit.replace(ink.id, c, ink.width, ink.width * aspect / it.aspect) }
            drawing = null
        }
        return
    }
    BackHandler { if (edit.selected != null) edit.selected = null else close() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 4.dp, bottom = 4.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.pdf_leave_editing), onClick = ::close)
                Text(stringResource(R.string.common_edit), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                Button(onSave, Modifier.heightIn(min = 48.dp), enabled = edit.changed) { Text(stringResource(R.string.common_save), style = MaterialTheme.typography.titleMedium) }
            }
            if (edit.leaves.size > 1) Row(Modifier.fillMaxWidth(), Arrangement.Center, Alignment.CenterVertically) {
                fun go(by: Int) {
                    edit.selected = null
                    edit.at += by
                }
                IconAction(Icons.Left, stringResource(R.string.audio_page_previous), enabled = edit.at > 0) { go(-1) }
                Text(stringResource(R.string.audio_page_of, edit.at + 1, edit.leaves.size), style = MaterialTheme.typography.labelLarge)
                IconAction(Icons.Right, stringResource(R.string.audio_page_next), enabled = edit.at < edit.leaves.lastIndex) { go(1) }
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().clipToBounds().background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .pointerInput(Unit) { detectTapGestures { edit.selected = null } }
                .pointerInput(leaf.index, leaf.turn) {
                    fun move(zoom: Float, pan: Offset, around: Offset) {
                        val s = (scale * zoom).coerceIn(1f, 6f)
                        val c = around - Offset(size.width / 2f, size.height / 2f)
                        val o = (offset - c) * (s / scale) + c + pan
                        val x = maxOf(0f, (shown.width * s - size.width) / 2 + 40.dp.toPx()).takeIf { s > 1f } ?: 0f
                        val y = maxOf(0f, (shown.height * s - size.height) / 2 + 40.dp.toPx()).takeIf { s > 1f } ?: 0f
                        scale = s
                        offset = Offset(o.x.coerceIn(-x, x), o.y.coerceIn(-y, y))
                    }
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        var gone = Offset.Zero
                        do {
                            // con due dita si ingrandisce la pagina, anche partendo da un elemento
                            var event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } > 1) {
                                val around = event.calculateCentroid(useCurrent = false)
                                if (around != Offset.Unspecified) move(event.calculateZoom(), event.calculatePan(), around)
                                event.changes.forEach { it.consume() }
                            } else {
                                event = awaitPointerEvent(PointerEventPass.Main)
                                // con uno si sposta l'elemento scelto, da qualunque punto: così il dito non lo copre
                                val chosen = edit.selected
                                if ((scale > 1f || chosen != null) && event.changes.none { it.isConsumed }) {
                                    val pan = event.calculatePan()
                                    gone += pan
                                    if (gone.getDistance() > viewConfiguration.touchSlop) {
                                        if (chosen == null) move(1f, pan, Offset.Zero)
                                        else edit.move(chosen, pan.x / (shown.width * scale), pan.y / (shown.height * scale))
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            }
                        } while (event.changes.any { it.pressed })
                    }
                }, Alignment.Center) {
                val areaWidth = maxWidth - 24.dp
                val areaHeight = maxHeight - 24.dp
                val base = if (areaWidth / areaHeight > aspect) areaHeight * aspect to areaHeight else areaWidth to areaWidth / aspect
                shown = with(density) { Size(base.first.toPx(), base.second.toPx()) }
                if (bitmap == null) {
                    if (picture == null) CircularProgressIndicator() else Text(stringResource(R.string.pdf_page_unreadable))
                } else {
                    val w = base.first * scale
                    val h = base.second * scale
                    Box(Modifier.offset { androidx.compose.ui.unit.IntOffset(offset.x.toInt(), offset.y.toInt()) }.requiredSize(w, h)) {
                        val here = edit.marks.filter { it.page == leaf.index }
                        Image(bitmap, stringResource(R.string.audio_page_number, edit.at + 1), Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                        Canvas(Modifier.fillMaxSize()) { for (m in here) drawMark(m, size) }
                        for (m in here) key(m.id) { MarkBox(edit, m, w, h) { if ((m.content as? Content.Ink)?.signature != null || m.content is Content.Ink && copied.value != null) held = m } }
                    }
                }
            }
            val mark = edit.marks.firstOrNull { it.id == edit.selected }
            // strumenti e pulsanti dell'elemento stanno nello stesso posto, così la pagina non si sposta
            Row(Modifier.fillMaxWidth().heightIn(min = 72.dp).padding(horizontal = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                if (mark == null) {
                    val ready = bitmap != null
                    BarButton(Icons.Sign, stringResource(R.string.pdf_signature), ready) { putSignature() }
                    BarButton(Icons.Letter, stringResource(R.string.common_text), ready) { typing = TextRequest(null) }
                    BarButton(Icons.Check, stringResource(R.string.pdf_check), ready) { (em * 1.3f).let { put(it / aspect, it, Content.Check(false)) } }
                    BarButton(Icons.Marker, stringResource(R.string.pdf_highlight), ready) { put(0.35f / scale, em * 1.4f, Content.Highlight) }
                    Box(Modifier.weight(1f)) {
                        var open by remember { mutableStateOf(false) }
                        Row { BarButton(Icons.Document, stringResource(R.string.audio_page), ready) { open = true } }
                        PageMenu(edit, open, say, { droppingPage = true }) { open = false }
                    }
                } else MarkOptions(edit, mark, { drawing = mark.id }, { typing = TextRequest(mark) }) {
                    // un riquadro vuoto non ha niente da perdere
                    if ((mark.content as? Content.Ink)?.let { it.signature == null } == true) edit.remove(mark.id) else dropping = mark
                }
            }
        }
    }

    dropping?.let { m ->
        ConfirmDialog(when (m.content) {
            is Content.Ink -> stringResource(R.string.pdf_remove_signature)
            is Content.Text -> stringResource(R.string.pdf_remove_text)
            is Content.Check -> if (m.content.cross) stringResource(R.string.pdf_remove_cross) else stringResource(R.string.pdf_remove_check)
            Content.Highlight -> stringResource(R.string.pdf_remove_highlight)
        }, stringResource(R.string.pdf_remove_text_detail), stringResource(R.string.pdf_remove), danger = true, { dropping = null }) { edit.remove(m.id) }
    }
    if (droppingPage) ConfirmDialog(stringResource(R.string.pdf_delete_page_title, edit.at + 1), stringResource(R.string.pdf_delete_page_text), stringResource(R.string.common_delete), danger = true, { droppingPage = false }) { edit.dropPage() }
    held?.let { m ->
        val ink = m.content as Content.Ink
        val clip = copied.value
        SignatureSheet(if (ink.signature == null) null else { { copied.value = CopiedSignature(ink, m.width) } }, clip?.ink?.signature?.let { signature -> {
            val width = clip.width ?: m.width
            edit.replace(m.id, clip.ink, width, width * aspect / signature.aspect)
        } }) { held = null }
    }
    typing?.let { request ->
        val before = request.mark?.content as? Content.Text
        TextDialog(stringResource(R.string.common_text), before?.text.orEmpty(), { typing = null }) { text ->
            val content = Content.Text(text, TextShape.measure(text))
            if (request.mark == null || before == null) put(content.em.x * em / aspect, content.em.y * em, content)
            else {
                val size = request.mark.height / before.em.y
                edit.replace(request.mark.id, content, content.em.x * size / aspect, content.em.y * size)
            }
            typing = null
        }
    }
    if (leaving) ConfirmDialog(stringResource(R.string.common_leave_title), stringResource(R.string.pdf_leave_edit), stringResource(R.string.common_leave), danger = true, { leaving = false }, onClose)
}

/** Il riquadro di un elemento: si tocca per i suoi pulsanti e si trascina; da scelto ha un pallino per la grandezza. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarkBox(edit: PdfEdit, m: Mark, pageWidth: androidx.compose.ui.unit.Dp, pageHeight: androidx.compose.ui.unit.Dp, onHold: () -> Unit) {
    val page by rememberUpdatedState(with(LocalDensity.current) { Size(pageWidth.toPx(), pageHeight.toPx()) })
    val chosen = edit.selected == m.id
    val color = MaterialTheme.colorScheme.primary
    val empty = (m.content as? Content.Ink)?.let { it.signature == null } ?: false
    val name = when (val c = m.content) {
        is Content.Ink -> if (empty) stringResource(R.string.pdf_signature_empty) else stringResource(R.string.pdf_signature)
        is Content.Text -> stringResource(R.string.pdf_text_mark, c.text)
        is Content.Check -> if (c.cross) stringResource(R.string.pdf_cross) else stringResource(R.string.pdf_check)
        Content.Highlight -> stringResource(R.string.pdf_highlight_mark)
    }
    Box(Modifier.offset(pageWidth * m.left, pageHeight * m.top).size(pageWidth * m.width, pageHeight * m.height)
        .then(if (empty) Modifier.background(color.copy(alpha = 0.12f)) else Modifier)
        .drawBehind {
            // il bordo sta un po' fuori, per non coprire le scritte piccole
            val out = 3.dp.toPx()
            if (chosen || empty) drawRect(color, Offset(-out, -out), Size(size.width + 2 * out, size.height + 2 * out), style = Stroke((if (chosen) 2.dp else 1.dp).toPx()))
        }
        .combinedClickable(onClickLabel = stringResource(R.string.pdf_show_options), onLongClickLabel = if (m.content is Content.Ink) stringResource(R.string.pdf_copy_or_paste) else null,
            onLongClick = if (m.content is Content.Ink) onHold else null) { edit.selected = if (chosen) null else m.id }
        .pointerInput(m.id) {
            detectDragGestures { change, by ->
                change.consume()
                edit.move(m.id, by.x / page.width, by.y / page.height)
            }
        }
        .semantics { contentDescription = name }, Alignment.Center) {
        if (empty) Text(stringResource(R.string.pdf_signature), color = color, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
    if (chosen) Box(Modifier.offset(pageWidth * (m.left + m.width), pageHeight * (m.top + m.height)).size(36.dp)
        .pointerInput(m.id) {
            detectDragGestures { change, by ->
                change.consume()
                edit.stretch(m.id, by.x / page.width, by.y / page.height)
            }
        }.semantics { contentDescription = tr(R.string.pdf_drag_size) }) {
        Box(Modifier.offset(4.dp, 4.dp).size(16.dp).background(color, CircleShape).border(2.dp, Color.White, CircleShape))
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.MarkOptions(edit: PdfEdit, m: Mark, onDraw: () -> Unit, onType: () -> Unit, onDrop: () -> Unit) {
    @Composable
    fun main(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, run: () -> Unit) =
        FilledTonalButton(run, Modifier.weight(1f).heightIn(min = 52.dp)) {
            Icon(icon, null, Modifier.size(20.dp))
            Text(label, Modifier.padding(start = 8.dp), maxLines = 1)
        }
    when (val c = m.content) {
        is Content.Ink -> if (c.signature == null) main(Icons.Sign, stringResource(R.string.pdf_sign_with_finger), onDraw) else main(Icons.Edit, stringResource(R.string.common_edit), onDraw)
        is Content.Text -> main(Icons.Edit, stringResource(R.string.common_edit), onType)
        is Content.Check -> main(if (c.cross) Icons.Check else Icons.Close, if (c.cross) stringResource(R.string.pdf_make_check) else stringResource(R.string.pdf_make_cross)) { edit.replace(m.id, Content.Check(!c.cross), m.width, m.height) }
        Content.Highlight -> Text(stringResource(R.string.pdf_drag_highlight), Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.bodyMedium)
    }
    IconAction(Icons.Minus, stringResource(R.string.pdf_smaller)) { edit.scale(m.id, 1 / 1.15f) }
    IconAction(Icons.Add, stringResource(R.string.pdf_larger)) { edit.scale(m.id, 1.15f) }
    IconAction(Icons.Trash, stringResource(R.string.pdf_remove), onClick = onDrop)
    IconAction(Icons.Done, stringResource(R.string.common_done)) { edit.selected = null }
}

@Composable
private fun PageMenu(edit: PdfEdit, open: Boolean, say: (UiText) -> Unit, onDrop: () -> Unit, onClose: () -> Unit) =
    AppMenu(open, onClose) {
        @Composable
        fun entry(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, enabled: Boolean = true, run: () -> Unit) =
            DropdownMenuItem({ Text(label, style = MaterialTheme.typography.bodyLarge) }, {
                onClose()
                run()
            }, leadingIcon = { Icon(icon, null, Modifier.size(22.dp)) }, enabled = enabled)
        entry(Icons.Rotate, stringResource(R.string.pdf_rotate)) {
            // gli elementi sono messi per dritto sulla pagina com'è: girandola andrebbero di traverso
            if (edit.marks.any { it.page == edit.leaf.index }) say(UiText(R.string.pdf_rotate_first)) else edit.turn()
        }
        entry(Icons.Left, stringResource(R.string.pdf_move_before), edit.at > 0) { edit.shift(-1) }
        entry(Icons.Right, stringResource(R.string.pdf_move_after), edit.at < edit.leaves.lastIndex) { edit.shift(1) }
        entry(Icons.Trash, stringResource(R.string.pdf_delete_page), edit.leaves.size > 1, onDrop)
    }

/** Chiede un testo da scrivere nel PDF; un segno che nemmeno il telefono sa disegnare si rifiuta con un avviso. */
@Composable
fun TextDialog(title: String, initial: String, onDismiss: () -> Unit, multiline: Boolean = true, maxLength: Int? = null, blank: Boolean = false, onConfirm: (String) -> Unit) {
    val context = LocalContext.current
    var value by remember { mutableStateOf(TextFieldValue(initial, TextRange(initial.length))) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun confirm() {
        val text = value.text.trim().replace("\t", " ")
        if (text.isEmpty() && !blank) return
        val bad = TextShape.unwritable(text)
        if (bad == null) onConfirm(text) else Toast.makeText(context, tr(R.string.pdf_character_unsupported, bad), Toast.LENGTH_LONG).show()
    }
    AlertDialog(onDismiss,
        title = { Text(title, style = MaterialTheme.typography.headlineSmall, maxLines = 3, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                OutlinedTextField(value, { if (maxLength == null || it.text.length <= maxLength) value = it }, Modifier.fillMaxWidth().focusRequester(focus),
                    label = { Text(stringResource(R.string.pdf_what_to_write)) }, singleLine = !multiline, maxLines = if (multiline) 5 else 1,
                    supportingText = maxLength?.let { { Text(stringResource(R.string.pdf_characters_of, value.text.length, it)) } },
                    keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = if (multiline) ImeAction.Default else ImeAction.Done),
                    keyboardActions = KeyboardActions { confirm() })
                if (maxLength == null || maxLength >= 10) TextButton({
                    val date = Formats.numericDate(LocalDate.now())
                    val text = value.text.replaceRange(value.selection.min, value.selection.max, date)
                    if (maxLength == null || text.length <= maxLength) value = TextFieldValue(text, TextRange(value.selection.min + date.length))
                }) { Text(stringResource(R.string.pdf_today)) }
            }
        },
        confirmButton = { TextButton(::confirm, enabled = blank || value.text.isNotBlank()) { Text(stringResource(R.string.common_done)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.SANS_SERIF }

/** Disegna un elemento su una pagina grande [size]. */
fun DrawScope.drawMark(m: Mark, size: Size) {
    val at = Offset(m.left * size.width, m.top * size.height)
    val area = Size(m.width * size.width, m.height * size.height)
    when (val c = m.content) {
        is Content.Ink -> c.signature?.let { s -> for (p in s.strokes) inkStroke(p.map { Offset(at.x + it.x * area.width, at.y + it.y * area.height) }, s.pen * area.width) }
        is Content.Check -> for (p in if (c.cross) CheckShape.cross else CheckShape.check) p.zipWithNext { a, b ->
            drawLine(INK, Offset(at.x + a.x * area.width, at.y + a.y * area.height), Offset(at.x + b.x * area.width, at.y + b.y * area.height), CheckShape.PEN * area.width, StrokeCap.Round)
        }
        Content.Highlight -> drawRect(Color(PdfEditing.HIGHLIGHT[0], PdfEditing.HIGHLIGHT[1], PdfEditing.HIGHLIGHT[2]), at, area, blendMode = BlendMode.Multiply)
        is Content.Text -> {
            val em = area.height / c.em.y
            c.text.lines().forEachIndexed { i, line ->
                // il carattere del telefono si stringe quanto serve per occupare lo stesso posto che avrà nel PDF
                paint.textSize = em
                paint.textScaleX = 1f
                paint.textLocales = PhoneLetters.locales(TextShape.language(line))
                val real = paint.measureText(line)
                if (real > 0) paint.textScaleX = TextShape.width(line) * em / real
                drawContext.canvas.nativeCanvas.drawText(line, at.x, at.y + (i * TextShape.LINE + TextShape.BASELINE) * em, paint)
            }
        }
    }
}
