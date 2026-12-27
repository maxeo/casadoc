package net.maxeo.casadoc.ui.pdf

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PdfToolUse
import net.maxeo.casadoc.R
import net.maxeo.casadoc.SplitMode
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.pdf.PdfPages
import net.maxeo.casadoc.pdf.tools.PageRanges
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.PanelScreen
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.rememberPage
import net.maxeo.casadoc.ui.guides.HowToButton

/** Come dividere un PDF, con quanti file ne usciranno. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PdfSplitScreen(model: AppViewModel, u: PdfToolUse) {
    val tools = model.pdfTools
    val count = u.count ?: return
    val groups = u.groups()
    LightSystemIcons(false)
    TopBackHandler(model, tools::close)
    // Android disegna solo i PDF che si aprono senza password: degli altri si vedono i numeri
    val pages by produceState<PdfPages?>(null, u.file) { value = if (u.locked == true) null else withContext(Dispatchers.IO) { runCatching { PdfPages(u.file) }.getOrNull() } }
    DisposableEffect(pages) {
        // si chiude quello di adesso: letto alla fine sarebbe già quello nuovo
        val open = pages
        onDispose { open?.close() }
    }
    PanelScreen(stringResource(R.string.pdftools_split), tools::close, stringResource(R.string.common_close), {
        HowToButton(model, "split")
        Button({ tools.run(u) }, Modifier.heightIn(min = 48.dp).padding(end = 8.dp), enabled = groups != null) { Text(stringResource(R.string.pdftools_split)) }
    }) {
        val chosen = remember(u.pages, count) { PageRanges.parse(u.pages, count)?.toSet() }
        LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            // la testata scorre con la griglia: di traverso, o col testo grande, non resterebbe posto
            item("top", { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (m in SplitMode.entries) FilterChip(u.mode == m, { u.mode = m }, {
                            Text(stringResource(when (m) { SplitMode.CHOSEN -> R.string.pdftools_mode_chosen; SplitMode.EVERY -> R.string.pdftools_mode_every; SplitMode.SINGLE -> R.string.pdftools_mode_single }))
                        })
                    }
                    when (u.mode) {
                        SplitMode.CHOSEN -> PagesField(u.pages, stringResource(R.string.pdftools_pages_field), if (chosen == null) stringResource(R.string.pdftools_pages_bad, count) else null, KeyboardType.Text) { u.pages = it }
                        SplitMode.EVERY -> PagesField(u.every, stringResource(R.string.pdftools_every_field), if (groups == null) stringResource(R.string.pdftools_every_bad, count) else null, KeyboardType.Number) { u.every = it.filter(Char::isDigit).take(6) }
                        SplitMode.SINGLE -> {}
                    }
                    Text(if (groups == null) stringResource(R.string.pdftools_pick_pages).takeIf { u.mode == SplitMode.CHOSEN }.orEmpty() else pluralStringResource(R.plurals.pdftools_files, groups.size, groups.size) +
                        if (u.mode == SplitMode.CHOSEN) " · " + groups[0].size.let { pluralStringResource(R.plurals.pdftools_pages, it, it) } else "", style = MaterialTheme.typography.titleMedium)
                    if (u.locked == true) Text(stringResource(R.string.pdftools_same_password), style = MaterialTheme.typography.bodyMedium)
                    if (u.signed) Banner(Icons.Warning, stringResource(R.string.pdftools_signed))
                }
            }
            if (u.mode == SplitMode.CHOSEN) items(count, { it }) { i ->
                PageCell(pages?.let { rememberPage(it, i, 420).value?.bitmap }, i, chosen?.contains(i) == true) { on ->
                    val before = chosen.orEmpty()
                    u.pages = PageRanges.format((if (on) before + i else before - i).sorted())
                }
            }
        }
    }
}

@Composable
internal fun PagesField(value: String, label: String, problem: String?, keyboard: KeyboardType, onChange: (String) -> Unit) =
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, shape = MaterialTheme.shapes.small, isError = problem != null,
        supportingText = problem?.let { { Text(it) } }, keyboardOptions = KeyboardOptions(keyboardType = keyboard))

/** Una pagina di un PDF con la spunta; [picture] è null finché non è disegnata. */
@Composable
internal fun PageCell(picture: ImageBitmap?, index: Int, chosen: Boolean, onChange: (Boolean) -> Unit) = Column(
    Modifier.toggleable(chosen, role = Role.Checkbox, onValueChange = onChange).semantics(mergeDescendants = true) { contentDescription = tr(R.string.edit_page, index + 1) },
    Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
) {
    val line = if (chosen) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant)
    Box(Modifier.fillMaxWidth().aspectRatio(0.707f).background(MaterialTheme.colorScheme.surfaceContainerHigh).then(line), Alignment.Center) {
        picture?.let { Image(it, null, Modifier.fillMaxSize().padding(3.dp), contentScale = ContentScale.Fit) }
        if (chosen) Box(Modifier.align(Alignment.TopEnd).padding(6.dp).size(28.dp).background(MaterialTheme.colorScheme.primary, CircleShape), Alignment.Center) {
            Icon(Icons.Check, null, Modifier.size(18.dp), MaterialTheme.colorScheme.onPrimary)
        }
    }
    Text("${index + 1}", style = MaterialTheme.typography.labelLarge)
}
