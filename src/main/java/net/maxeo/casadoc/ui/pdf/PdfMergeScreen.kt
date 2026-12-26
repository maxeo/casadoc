package net.maxeo.casadoc.ui.pdf

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PdfMerge
import net.maxeo.casadoc.PdfPiece
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.PanelScreen
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.guides.HowToButton

private const val EXTENSION = ".pdf"

/** I PDF da unire, da mettere in ordine trascinandoli per la maniglia. */
@Composable
fun PdfMergeScreen(model: AppViewModel, m: PdfMerge) {
    val tools = model.pdfTools
    LightSystemIcons(false)
    TopBackHandler(model, tools::close)
    var asking by remember { mutableStateOf<PdfPiece?>(null) }
    val list = rememberLazyListState()
    val drag = remember(m) { Drag(m, list) }
    PanelScreen(stringResource(R.string.pdftools_merge), tools::close, stringResource(R.string.common_close), {
        HowToButton(model, "merge")
        Button(tools::runMerge, Modifier.heightIn(min = 48.dp).padding(end = 8.dp), enabled = m.ready) { Text(stringResource(R.string.pdftools_merge_action)) }
    }) {
        LazyColumn(Modifier.fillMaxSize().imePadding(), list, PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            item("top") {
                Column(Modifier.padding(bottom = 6.dp), Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(m.name, { if (it.length <= CasadocFormat.MAX_TITLE) m.name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.pdftools_merge_name)) }, singleLine = true,
                        shape = MaterialTheme.shapes.small, suffix = { Text(EXTENSION) })
                    val total = m.pieces.sumOf { it.count ?: 0 }
                    Text(if (m.pieces.size < 2) stringResource(R.string.pdftools_merge_two) else pluralStringResource(R.plurals.pdftools_total, total, total), style = MaterialTheme.typography.titleMedium)
                    if (m.pieces.any { it.password.isNotEmpty() && it.count != null }) Text(stringResource(R.string.pdftools_merge_open), style = MaterialTheme.typography.bodyMedium)
                    if (m.pieces.any { it.signed }) Banner(Icons.Warning, stringResource(R.string.pdftools_signed_some))
                }
            }
            itemsIndexed(m.pieces, { _, p -> p.id }) { i, p ->
                val moving = drag.held === p
                PieceRow(p, i, m, drag, if (moving) Modifier.zIndex(1f).graphicsLayer { translationY = drag.offset } else Modifier.animateItem()) { asking = p }
            }
        }
    }
    asking?.let { p ->
        var password by remember(p) { mutableStateOf("") }
        PasswordDialog(p.file.name, password, { password = it }, p.problem.takeIf { p.password.isNotEmpty() }, false, { asking = null }) {
            asking = null
            tools.unlock(p, password)
        }
    }
}

/** La riga che si sta trascinando, e di quanto è lontana dal suo posto. */
private class Drag(private val m: PdfMerge, private val list: LazyListState) {
    var held by mutableStateOf<PdfPiece?>(null)
    var offset by mutableFloatStateOf(0f)

    fun by(amount: Float) {
        val piece = held ?: return
        offset += amount
        val rows = list.layoutInfo.visibleItemsInfo
        val own = rows.firstOrNull { it.key == piece.id } ?: return
        // l'elenco non si è ancora ridisegnato dopo l'ultimo scambio
        if (own.index != m.pieces.indexOf(piece) + 1) return
        val middle = own.offset + own.size / 2 + offset
        // passata la metà della vicina, prende il suo posto
        val next = rows.firstOrNull { r -> r.key is Int && r.key != piece.id && middle > r.offset && middle < r.offset + r.size && if (r.offset > own.offset) middle > r.offset + r.size / 2 else middle < r.offset + r.size / 2 } ?: return
        if (m.move(piece, next.index - own.index)) offset += own.offset - if (next.offset > own.offset) next.offset + next.size - own.size else next.offset
    }

    fun end() {
        held = null
        offset = 0f
    }
}

@Composable
private fun PieceRow(p: PdfPiece, index: Int, m: PdfMerge, drag: Drag, modifier: Modifier, onPassword: () -> Unit) = Panel(modifier.fillMaxWidth()) {
    val name = p.file.name
    Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).pointerInput(p) {
            detectDragGestures({ drag.held = p }, drag::end, drag::end) { change, amount ->
                change.consume()
                drag.by(amount.y)
            }
        }.semantics {
            contentDescription = tr(R.string.pdftools_drag, name)
            customActions = listOfNotNull(
                CustomAccessibilityAction(tr(R.string.pdftools_move_up)) { m.move(p, -1) }.takeIf { index > 0 },
                CustomAccessibilityAction(tr(R.string.pdftools_move_down)) { m.move(p, 1) }.takeIf { index < m.pieces.lastIndex },
            )
        }, Alignment.Center) { Icon(Icons.Handle, null, Modifier.size(24.dp), MaterialTheme.colorScheme.onSurfaceVariant) }
        Column(Modifier.weight(1f).padding(horizontal = 6.dp)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            val count = p.count
            Text(when {
                count != null -> pluralStringResource(R.plurals.pdftools_pages, count, count)
                p.problem != null -> p.problem.toString()
                else -> stringResource(R.string.pdftools_reading)
            }, style = MaterialTheme.typography.bodyMedium, color = if (p.problem != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
            if (p.locked) TextButton(onPassword) { Text(stringResource(R.string.pdftools_password)) }
        }
        IconAction(Icons.Close, stringResource(R.string.pdftools_take_out, name)) { m.pieces.remove(p) }
    }
}
