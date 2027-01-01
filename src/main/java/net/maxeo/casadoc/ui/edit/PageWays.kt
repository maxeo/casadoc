package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PdfChoice
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.pdf.PhotoPage
import net.maxeo.casadoc.pdf.tools.PageRanges
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.PanelScreen
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.SheetTitle
import net.maxeo.casadoc.ui.pdf.PageCell
import net.maxeo.casadoc.ui.pdf.PagesField

/** Un modo di aggiungere pagine. */
internal class PageWay(val icon: ImageVector, val label: Int, val detail: Int? = null, val enabled: Boolean = true, val run: () -> Unit)

/** Senza ancora pagine: i modi di aggiungerne, grandi e spiegati. */
@Composable
internal fun NoPages(ways: List<PageWay>) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val columns = if (maxWidth >= 600.dp) 2 else 1
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).heightIn(min = maxHeight).navigationBarsPadding().padding(16.dp, 12.dp, 16.dp, 24.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 840.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.pages_from), Modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(stringResource(R.string.pages_from_mix), Modifier.fillMaxWidth().padding(bottom = 8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
            for (row in ways.chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(10.dp)) {
                for (w in row) WayCard(w, Modifier.weight(1f).fillMaxHeight())
            }
        }
    }
}

@Composable
private fun WayCard(way: PageWay, modifier: Modifier) = Surface(way.run, modifier.semantics { role = Role.Button }, way.enabled, RoundedCornerShape(20.dp), MaterialTheme.colorScheme.surfaceContainer) {
    val alpha = if (way.enabled) 1f else 0.38f
    Row(Modifier.heightIn(min = 88.dp).padding(16.dp).alpha(alpha), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Box(Modifier.size(48.dp).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.13f), RoundedCornerShape(14.dp)), Alignment.Center) { Icon(way.icon, null, Modifier.size(26.dp), MaterialTheme.colorScheme.primary) }
        Column(Modifier.weight(1f), Arrangement.spacedBy(2.dp)) {
            Text(stringResource(way.label), style = MaterialTheme.typography.titleMedium)
            if (way.detail != null) Text(stringResource(way.detail), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

/** Gli stessi modi in un foglio dal basso, quando le pagine ci sono già. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WaysSheet(title: String, ways: List<PageWay>, onDismiss: () -> Unit) =
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 16.dp)) {
            SheetTitle(title)
            for (w in ways) SheetRow(w.icon, stringResource(w.label), w.detail?.let { stringResource(it) }) {
                onDismiss()
                w.run()
            }
        }
    }

/** Dove spostare le pagine scelte: [onMove] riceve il posto, da 0, della pagina davanti a cui vanno, o [count] per la fine. */
@Composable
internal fun MovePagesDialog(count: Int, onDismiss: () -> Unit, onMove: (Int) -> Unit) {
    var place by rememberSaveable { mutableIntStateOf(0) }
    var number by rememberSaveable { mutableStateOf("") }
    val before = when (place) { 0 -> 0; 1 -> count; else -> number.toIntOrNull()?.takeIf { it in 1..count }?.minus(1) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.files_move), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Column(Modifier.selectableGroup()) {
                    Choice(stringResource(R.string.pages_move_first), null, place == 0) { place = 0 }
                    Choice(stringResource(R.string.pages_move_last), null, place == 1) { place = 1 }
                    Choice(stringResource(R.string.pages_move_before), null, place == 2) { place = 2 }
                }
                if (place == 2) OutlinedTextField(number, { number = it.filter(Char::isDigit).take(6) }, Modifier.fillMaxWidth().padding(top = 4.dp), label = { Text(stringResource(R.string.pages_move_number, count)) },
                    singleLine = true, shape = MaterialTheme.shapes.small, isError = number.isNotEmpty() && before == null, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                before?.let(onMove)
            }, enabled = before != null) { Text(stringResource(R.string.files_move)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

/** Le pagine da prendere da un PDF: all'inizio tutte. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PdfPagesScreen(model: AppViewModel, choice: PdfChoice) {
    val making = model.photoPdf
    val from = making.fromPdf
    val count = choice.count ?: return
    val chosen = remember(choice.pages, count) { choice.chosen() }
    val all = chosen?.size == count
    TopBackHandler(model, from::close)
    PanelScreen(choice.name, from::close, stringResource(R.string.common_close), {
        Button(from::take, Modifier.heightIn(min = 48.dp).padding(end = 8.dp), enabled = !chosen.isNullOrEmpty()) { Text(stringResource(R.string.library_add_count, chosen?.size ?: 0)) }
    }) {
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            item("top", { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    PagesField(choice.pages, stringResource(R.string.pdftools_pages_field), if (chosen == null) stringResource(R.string.pdftools_pages_bad, count) else null, KeyboardType.Text) { choice.pages = it }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.Center) {
                        FilterChip(all, { choice.pages = if (all) "" else PageRanges.format((0 until count).toList()) }, { Text(stringResource(R.string.pages_every)) }, Modifier.heightIn(min = 48.dp))
                        Text(if (chosen.isNullOrEmpty()) stringResource(R.string.pdftools_pick_pages) else pluralStringResource(R.plurals.pages_chosen, chosen.size, chosen.size), Modifier.align(Alignment.CenterVertically), style = MaterialTheme.typography.titleMedium)
                    }
                    if (choice.freed && making.goal !is PagesGoal.Append) Text(stringResource(R.string.pdftools_merge_open), style = MaterialTheme.typography.bodyMedium)
                    if (choice.signed) Banner(Icons.Warning, stringResource(R.string.pdftools_signed))
                }
            }
            items(count, { it }) { i ->
                val on = chosen?.let { it.binarySearch(i) >= 0 } == true
                PageCell(rememberPage(remember(choice, i) { PhotoPage(choice.file, index = i) }, PagePreviews.SMALL).value?.image, i, on) {
                    val before = chosen.orEmpty()
                    choice.pages = PageRanges.format((if (on) before - i else before + i).sorted())
                }
            }
        }
    }
}
