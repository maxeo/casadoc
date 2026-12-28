package net.maxeo.casadoc.ui

import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RecentFile
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.FileEntry
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.Thumbnail
import net.maxeo.casadoc.ui.files.colorsOf
import net.maxeo.casadoc.ui.files.iconOf

/** «Aperti di recente», in cima a Documenti: si riaprono con un tocco. */
@Composable
internal fun RecentStrip(model: AppViewModel, modifier: Modifier, onAll: () -> Unit) = Column(modifier.fillMaxWidth()) {
    val recents = model.recents.take(STRIP)
    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(stringResource(R.string.library_recent), Modifier.weight(1f).padding(start = 4.dp))
        TextButton(onAll) { Text(stringResource(R.string.files_see_all)) }
    }
    val row = rememberLazyListState()
    // l'ultimo aperto entra a sinistra: senza, resterebbe nascosto lì
    LaunchedEffect(recents.firstOrNull()?.opened?.key) { row.scrollToItem(0) }
    val width = 124.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.6f)
    LazyRow(state = row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(recents, { it.opened.key }) { r ->
            Panel(Modifier.width(width), { model.openRecent(r) }) {
                Column(Modifier.padding(6.dp), Arrangement.spacedBy(3.dp)) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1.3f)) {
                        RecentPicture(r, Modifier.fillMaxSize(), 36.dp)
                        RowMenu(stringResource(R.string.common_more_for, r.name), Modifier.align(Alignment.TopEnd), over = true) { recentActions(model, r) }
                    }
                    Text(r.name, Modifier.padding(start = 4.dp, end = 4.dp, top = 3.dp), style = MaterialTheme.typography.labelLarge, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(where(model, r), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Tutto l'elenco. Tolto l'ultimo non c'è più niente da vedere. */
@Composable
internal fun RecentScreen(model: AppViewModel, onBack: () -> Unit) {
    val recents = model.recents
    BackHandler(onBack = onBack)
    LaunchedEffect(recents.isEmpty()) { if (recents.isEmpty()) onBack() }
    Column(Modifier.fillMaxSize()) {
        FilesTop(stringResource(R.string.library_recent), onBack, lines = 2)
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            items(recents, { it.opened.key }) { r ->
                Panel(Modifier.fillMaxWidth().animateItem(), { model.openRecent(r) }) {
                    Row(Modifier.heightIn(min = 64.dp).padding(start = 12.dp, end = 2.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        RecentPicture(r, Modifier.size(46.dp), 25.dp)
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(r.name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(where(model, r), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        RowMenu(stringResource(R.string.common_more_for, r.name)) { recentActions(model, r) }
                    }
                }
            }
        }
    }
}

private fun recentActions(model: AppViewModel, r: RecentFile) = listOf(MenuAction(Icons.Close, model.app.getString(R.string.library_recent_remove)) { model.forgetRecent(r) })

/** In che cartella sta: quella del telefono, quella di Documenti, o se è di un'altra app. */
@Composable
private fun where(model: AppViewModel, r: RecentFile): String {
    val folder = r.entry?.file?.parentFile
    return when {
        folder != null -> if (folder == Environment.getExternalStorageDirectory()) stringResource(R.string.files_internal_storage) else folder.name
        r.document != null -> model.folders[r.document.folder]?.name ?: stringResource(R.string.common_documents)
        else -> stringResource(R.string.library_recent_other_app)
    }
}

@Composable
private fun RecentPicture(r: RecentFile, modifier: Modifier, icon: Dp) {
    val d = r.document
    val entry = r.entry ?: d?.file?.let { FileEntry(it, false, d.size, d.changed) }
    if (entry != null) return Thumbnail(entry, modifier, icon)
    val cover = d?.cover?.let { rememberPicture(it, 160).value?.bitmap }
    if (cover != null) return Image(cover, null, modifier.clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
    // di un file di un'altra app si sa solo il nome: per la miniatura bisognerebbe rileggerlo
    val category = Category.of(r.name)
    val (container, content) = if (d != null) kindColors(d.kind) else colorsOf(category)
    Surface(modifier, MaterialTheme.shapes.small, container) {
        Box(contentAlignment = Alignment.Center) { Icon(if (d != null) kindIcon(d.kind) else iconOf(category), null, Modifier.size(icon), content) }
    }
}

// di più non serve: si scorrerebbe più di quanto si cerca
private const val STRIP = 10
