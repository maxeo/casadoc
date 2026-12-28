package net.maxeo.casadoc.ui.files

import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.photo.similar.PhotoReader
import net.maxeo.casadoc.photo.similar.SimilarGroup
import net.maxeo.casadoc.photo.similar.SimilarKind
import net.maxeo.casadoc.photo.similar.SimilarPhoto
import net.maxeo.casadoc.photo.similar.SimilarSearch
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SelectablePanel
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.sizeText
import java.io.File
import java.util.TimeZone

/** Il giro delle foto simili su questo telefono: impronte nella cache privata, un thread ogni due processori. */
internal fun similarSearch(context: Context): SimilarSearch {
    val small = (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).isLowRamDevice
    val threads = if (small) 1 else (Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 4)
    return SimilarSearch(File(context.cacheDir, "similar/prints"), threads, PhotoReader::quick, PhotoReader::full)
}

/** «Foto simili»: tre elenchi. Niente è già scelto, e in ogni gruppo è segnata la foto che conviene tenere. */
@Composable
fun SimilarScreen(model: AppViewModel, files: FilesViewModel, selecting: Boolean) = Column(Modifier.fillMaxSize()) {
    val found = files.similar
    val kind = files.similarKind
    if (!selecting) FilesTop(stringResource(R.string.similar_title), files::back)
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        for (k in SimilarKind.entries) {
            val count = if (found == null) 0 else if (k == SimilarKind.BLURRED) found.blurred.size else found.groups(k).size
            FilterChip(k == kind, { files.showSimilar(k) }, { Text(stringResource(k.label) + if (count > 0) " · $count" else "") })
        }
    }
    if (!selecting) HeapCard(files, above = true, Modifier.padding(start = 12.dp, top = 4.dp, end = 12.dp, bottom = 8.dp))
    Looking(files)
    if (found == null) return@Column if (files.looking == null) Loading() else Unit
    val groups = found.groups(kind)
    val blurred = if (kind == SimilarKind.BLURRED) found.blurred else emptyList()
    if (groups.isEmpty() && blurred.isEmpty()) return@Column if (files.looking == null) Note(stringResource(kind.none)) else Unit
    // ogni elenco riparte dall'alto
    key(kind) {
        LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.fillMaxSize(), rememberPlaceState(files, Place.Similar), PaddingValues(12.dp, 4.dp, 12.dp, 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            whole("total") {
                Column(Modifier.padding(horizontal = 4.dp, vertical = 6.dp), Arrangement.spacedBy(4.dp)) {
                    Text(if (kind == SimilarKind.BLURRED) stringResource(R.string.similar_blurred_total, sizeText(blurred.sumOf { it.entry.size })) else stringResource(R.string.similar_total, sizeText(groups.sumOf { it.waste })), style = MaterialTheme.typography.bodyLarge)
                    Text(stringResource(R.string.similar_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
            for (g in groups) {
                whole("group ${g.id}") { GroupTitle(files, g) }
                items(g.photos, { it.entry.path }, contentType = { "photo" }) { PhotoTile(files, it, it === g.photos.first(), selecting) { open(model, files, it.entry, g.photos.map { p -> p.entry }) } }
            }
            items(blurred, { it.entry.path }, contentType = { "photo" }) { PhotoTile(files, it, false, selecting) { open(model, files, it.entry, blurred.map { p -> p.entry }) } }
        }
    }
}

private val SimilarKind.label get() = when (this) {
    SimilarKind.SHOTS -> R.string.similar_shots
    SimilarKind.COPIES -> R.string.similar_copies
    SimilarKind.BLURRED -> R.string.similar_blurred
}

private val SimilarKind.none get() = when (this) {
    SimilarKind.SHOTS -> R.string.similar_none_shots
    SimilarKind.COPIES -> R.string.similar_none_copies
    SimilarKind.BLURRED -> R.string.similar_none_blurred
}

private fun LazyGridScope.whole(key: String, content: @Composable () -> Unit) = item(key, { GridItemSpan(maxLineSpan) }, "wide") { content() }

@Composable
private fun GroupTitle(files: FilesViewModel, g: SimilarGroup) =
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 14.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        SectionTitle(pluralStringResource(R.plurals.similar_photos_count, g.photos.size, g.photos.size), Modifier.weight(1f), sizeText(g.photos.sumOf { it.entry.size }))
        // quella da tenere, se era scelta, non lo è più
        TextButton({ files.select(files.selected - g.id + g.photos.drop(1).map { it.entry.path }) }) { Text(stringResource(R.string.similar_others)) }
    }

@Composable
private fun PhotoTile(files: FilesViewModel, p: SimilarPhoto, keep: Boolean, selecting: Boolean, onOpen: () -> Unit) {
    val e = p.entry
    val selected = if (selecting) e.path in files.selected else null
    SelectablePanel(Modifier.fillMaxWidth(), selected, onOpen, { files.toggle(e.path) }) {
        Column(Modifier.padding(6.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
                Thumbnail(e, Modifier.fillMaxSize(), 40.dp)
                if (keep) Mark(Icons.Star, Modifier.align(Alignment.TopStart), false)
                if (selected == true) Mark(Icons.Check, Modifier.align(Alignment.TopEnd), true)
            }
            if (keep) Text(stringResource(R.string.similar_keep), Modifier.padding(start = 2.dp, top = 6.dp, end = 2.dp), MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            Text(e.name, Modifier.padding(start = 2.dp, top = 6.dp, end = 2.dp), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            for (line in listOf(stringResource(R.string.similar_pixels, p.print.width, p.print.height) + " · " + sizeText(e.size), relativeDay(shown(p)), files.pathText(e)))
                Text(line, Modifier.padding(horizontal = 2.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.StartEllipsis)
        }
    }
}

// l'ora dello scatto è scritta senza fuso: si mostra com'è
private fun shown(p: SimilarPhoto) = p.print.taken.let { if (it == 0L) p.entry.modified else it - TimeZone.getDefault().getOffset(it) }

@Composable
private fun Mark(icon: ImageVector, modifier: Modifier, strong: Boolean) = with(MaterialTheme.colorScheme) {
    Icon(icon, null, modifier.padding(6.dp).background(if (strong) primary else primaryContainer, CircleShape).padding(5.dp).size(18.dp), if (strong) onPrimary else onPrimaryContainer)
}
