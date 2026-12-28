package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.flow.drop
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.SpaceScan
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.Refreshable
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.apps.AppSort
import net.maxeo.casadoc.ui.apps.AppsViewModel
import net.maxeo.casadoc.ui.apps.unusedText
import net.maxeo.casadoc.ui.sizeText

/** «Pulizia»: tutto quello che forse si può eliminare, ognuno col suo elenco da cui scegliere. Da sola non toglie niente. */
@Composable
fun CleanupScreen(files: FilesViewModel, apps: AppsViewModel, onUnused: () -> Unit, onApps: (AppSort) -> Unit) = Column(Modifier.fillMaxSize()) {
    LifecycleResumeEffect(Unit) {
        apps.load()
        onPauseOrDispose { }
    }
    DisposableEffect(Unit) { onDispose(apps::forgetCleared) }
    FilesTop(stringResource(R.string.files_cleanup), files::back)
    // rifacendo il conto i numeri di prima ci sono già: la barra sposterebbe la pagina per niente
    if (files.space == null) Looking(files)
    val home = files.cleanup
    if (home == null) Loading() else Refreshable(files.refreshing, files::reload) {
        val state = rememberPlaceState(files, Place.Cleanup)
        // quanto si è liberato si legge in cima: più in giù nella pagina non si vedrebbe
        LaunchedEffect(state) { snapshotFlow { files.freed }.drop(1).collect { if (it != null) state.animateScrollToItem(0) } }
        LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxSize(), state, PaddingValues(16.dp, 4.dp, 16.dp, 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (files.heap != null || files.freed != null) item { HeapCard(files) }
            item { SectionTitle(stringResource(R.string.files_cleanup_section), Modifier.padding(start = 4.dp, top = 4.dp)) }
            item { Text(stringResource(R.string.files_cleanup_hint), Modifier.padding(4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
            item {
                val unused = apps.unused()
                Line(Icons.App, stringResource(R.string.apps_unused_title), when {
                    !apps.seesUsage -> stringResource(R.string.files_cleanup_needs_access)
                    apps.all == null -> stringResource(R.string.files_checking)
                    unused.isEmpty() -> stringResource(R.string.files_cleanup_no_apps)
                    else -> unusedText(unused, apps.unusedDays)
                }, onUnused)
            }
            item { Line(Icons.Trash, stringResource(R.string.common_trash), if (home.bin.count == 0) stringResource(R.string.files_trash_empty_short) else amountText(home.bin)) { files.clean(Place.Bin) } }
            // quanto pesano si dice quando si sa: intanto la riga dice che cosa sono
            item {
                val top = files.space?.largest?.takeIf { it.size == SpaceScan.TOP }
                Line(Icons.Weight, stringResource(R.string.files_largest), if (top == null) stringResource(R.string.files_largest_detail) else stringResource(R.string.files_largest_three, sizeText(top.sum()))) { files.clean(Place.Largest) }
            }
            item {
                val waste = files.waste
                Line(Icons.Copy, stringResource(R.string.files_duplicates), when {
                    waste == null -> stringResource(R.string.files_duplicates_detail)
                    waste.copies == 0 -> stringResource(R.string.files_no_duplicates)
                    else -> pluralStringResource(R.plurals.files_copies_size, waste.copies, waste.copies, sizeText(waste.size))
                }) { files.clean(Place.Same) }
            }
            item {
                val waste = files.similarWaste?.takeIf { it > 0 }
                Line(Icons.Gallery, stringResource(R.string.similar_title), if (waste == null) stringResource(R.string.similar_detail) else stringResource(R.string.similar_waste, sizeText(waste))) { files.clean(Place.Similar) }
            }
            for (kind in OldFiles.entries) item {
                val a = home.old.getValue(kind)
                val icon = when (kind) {
                    OldFiles.DOWNLOADS -> Icons.Save
                    OldFiles.SCREENSHOTS -> Icons.Gallery
                    OldFiles.INSTALLERS -> Icons.Archive
                }
                Line(icon, stringResource(kind.label), stringResource(R.string.files_old_detail, stringResource(kind.detail), if (a.count == 0) stringResource(R.string.files_old_none) else amountText(a))) { files.clean(Place.Old(kind)) }
            }
            item { CacheCard(apps, onApps) }
            item { SpacePanel(files, apps, home, onApps) }
            files.space?.folders?.takeIf { it.isNotEmpty() }?.let { folders ->
                item { SectionTitle(stringResource(R.string.files_heaviest_folders), Modifier.padding(start = 4.dp, top = 12.dp)) }
                for ((folder, size) in folders) item(folder.path) {
                    val top = files.volumeOf(folder)
                    // i file sciolti nella radice: la sua cartella si chiama «0»
                    if (folder == top) Line(Icons.Folder, files.volumeName(top), sizeText(size)) { files.clean(Place.Folder(folder)) }
                    else Line(Icons.Folder, folder.name, sizeText(size) + " · " + folder.path.removePrefix(top.path).trim('/')) { files.clean(Place.Folder(folder)) }
                }
            }
        }
    }
}

internal fun elements(count: Int) = trCount(R.plurals.files_items, count, count)

private fun amountText(a: Amount) = tr(R.string.files_count_and_size, sizeText(a.size), elements(a.count))
