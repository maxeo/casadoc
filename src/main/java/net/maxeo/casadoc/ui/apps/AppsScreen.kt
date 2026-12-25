package net.maxeo.casadoc.ui.apps

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.apps.AppSpace
import net.maxeo.casadoc.apps.InstalledApp
import net.maxeo.casadoc.apps.InstalledApps
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.l10n.trCount
import net.maxeo.casadoc.ui.BarButton
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.Refreshable
import net.maxeo.casadoc.ui.FastScroller
import net.maxeo.casadoc.ui.ScrollMarks
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.SelectablePanel
import net.maxeo.casadoc.ui.SelectionBar
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.SortChoice
import net.maxeo.casadoc.ui.SortMenu
import net.maxeo.casadoc.ui.SettingsButton
import net.maxeo.casadoc.ui.settingsAction
import net.maxeo.casadoc.ui.sizeText

/** «Applicazioni»: quelle installate, da controllare, salvare o togliere. */
@Composable
fun AppsScreen(model: AppViewModel, apps: AppsViewModel, onTrash: () -> Unit) {
    LifecycleResumeEffect(Unit) {
        apps.load()
        onPauseOrDispose { }
    }
    val uninstaller = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { apps.answered(it.resultCode == Activity.RESULT_OK) }
    LaunchedEffect(apps.leaving) {
        @Suppress("DEPRECATION")   // è l'unica che dice com'è andata
        apps.leaving.firstOrNull()?.let { id ->
            runCatching { uninstaller.launch(Intent(Intent.ACTION_UNINSTALL_PACKAGE, Uri.fromParts("package", id, null)).putExtra(Intent.EXTRA_RETURN_RESULT, true)) }.onFailure { apps.refused() }
        }
    }
    // qui fuori: tornando dalla pagina di un'app i filtri restano scorsi dov'erano
    val filters = rememberScrollState()
    LaunchedEffect(apps.filter) { if (apps.filter == AppFilter.MINE) filters.animateScrollTo(0) }
    val opened = apps.open?.let { id -> (apps.all.orEmpty() + apps.archived).firstOrNull { it.id == id } }
    if (opened != null) {
        BackHandler { apps.show(null) }
        return AppDetailScreen(model, apps, opened, onTrash)
    }
    val shown = apps.shown() ?: return Loading()
    val selecting = apps.selected.isNotEmpty()
    if (selecting) BackHandler { apps.select(emptySet()) }
    Column(Modifier.fillMaxSize()) {
        if (selecting) SelectionBar(apps.selected.size, shown.size, { apps.select(emptySet()) }, { apps.select(shown.map { it.id }) }) { }
        Box(Modifier.weight(1f)) {
            Refreshable(apps.refreshing, apps::reload, if (selecting) Modifier else Modifier.statusBarsPadding()) { AppGrid(model, apps, shown, selecting, filters) }
        }
        if (selecting) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
            val chosen = (apps.all.orEmpty() + apps.archived).filter { it.id in apps.selected }
            Row(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))) {
                if (chosen.all { it.archived != null }) BarButton(Icons.Restore, stringResource(R.string.files_restore)) { apps.restore(chosen) }
                else {
                    BarButton(Icons.Save, stringResource(R.string.apps_extract_short)) { apps.extract(chosen) }
                    BarButton(Icons.Share, stringResource(R.string.common_share)) { shareApps(model, apps, chosen) }
                    if (chosen.all { it.archivable }) BarButton(Icons.Archive, stringResource(R.string.apps_archive)) { apps.archive(chosen) }
                }
                BarButton(Icons.Trash, stringResource(R.string.apps_uninstall), chosen.none { it.system }, MaterialTheme.colorScheme.error) { apps.uninstall(chosen.map { it.id }) }
            }
        }
    }
}

@Composable
private fun AppGrid(model: AppViewModel, apps: AppsViewModel, shown: List<InstalledApp>, selecting: Boolean, filters: ScrollState) = Box {
    val grid = rememberLazyGridState()
    val unused = !selecting && apps.query.isEmpty() && (apps.filter == AppFilter.MINE || apps.filter == AppFilter.UNUSED && !apps.seesUsage)
    LazyVerticalGrid(GridCells.Adaptive(330.dp), Modifier.fillMaxSize(), grid, PaddingValues(12.dp, 0.dp, 12.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        item("head", { GridItemSpan(maxLineSpan) }) {
            val scope = rememberCoroutineScope()
            val sorting = remember { mutableStateOf(false) }
            Column(Modifier.padding(top = 8.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
                if (!selecting) Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.common_apps), Modifier.weight(1f).padding(start = 8.dp).semantics { heading() }, style = MaterialTheme.typography.headlineLarge)
                    val orders = AppSort.entries.filter { !it.part && (!it.needsUsage || apps.seesUsage) }
                    SortMenu(orders.map { SortChoice(it.label, it.up, it.down) { apps.sort(it) } }, orders.indexOf(apps.order), apps.descending, shown = sorting)
                    SettingsButton(model)
                    OverflowMenu(stringResource(R.string.common_more), buildList {
                        add(MenuAction(Icons.Sort, stringResource(R.string.common_sort)) { sorting.value = true })
                        if (!apps.seesUsage) add(MenuAction(Icons.Weight, stringResource(R.string.apps_show_usage), run = apps::askUsage))
                        add(settingsAction(model))
                    })
                }
                SearchField(apps.query, { apps.query = it }, stringResource(R.string.apps_search_hint))
                Row(Modifier.horizontalScroll(filters), Arrangement.spacedBy(8.dp)) {
                    for (f in AppFilter.available(InstalledApps.ARCHIVES)) {
                        val view = remember { BringIntoViewRequester() }
                        FilterChip(f == apps.filter, {
                            apps.filter = f
                            // l'ultimo può essere mezzo nascosto
                            scope.launch { view.bringIntoView() }
                        }, { Text(stringResource(f.label)) }, Modifier.bringIntoViewRequester(view))
                    }
                }
                if (apps.seesUsage && shown.isNotEmpty() && apps.filter != AppFilter.ARCHIVED) SpaceSummary(apps, shown)
            }
        }
        if (unused) item("unused", { GridItemSpan(maxLineSpan) }) { UnusedCard(apps) }
        val by = apps.order
        // le barre si confrontano con la più grande; negli altri ordini non servono
        val most = if ((by == AppSort.SIZE || by.part) && !apps.measuring && apps.filter != AppFilter.ARCHIVED) shown.maxOfOrNull(by::sizeOf) ?: 0 else 0
        items(shown, { it.id }) { a -> AppRow(a, by, apps.filter == AppFilter.UNUSED, apps.measuring, most, if (selecting) a.id in apps.selected else null, { apps.show(a.id) }) { apps.toggle(a.id) } }
        item("count", { GridItemSpan(maxLineSpan) }) {
            Text(if (shown.isEmpty()) stringResource(if (apps.filter == AppFilter.ARCHIVED && apps.query.isBlank()) R.string.apps_none_archived else R.string.apps_none) else pluralStringResource(R.plurals.apps_count_and_size, shown.size, shown.size, sizeText(shown.sumOf { it.size })),
                Modifier.fillMaxWidth().padding(12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center)
        }
    }

    val marks = remember(shown, apps.order) { ScrollMarks() }
    FastScroller(grid, Modifier.padding(top = 8.dp, bottom = 24.dp), if (unused) 2 else 1) { i ->
        shown.getOrNull(i)?.let { a ->
            when (apps.order) {
                AppSort.NAME -> marks.name(a.name)
                AppSort.UPDATED -> marks.date(a.updated)
                AppSort.INSTALLED -> marks.date(a.installed)
                AppSort.UNUSED -> marks.date(a.usage?.opened ?: 0)
                AppSort.SIZE, AppSort.CODE, AppSort.DATA, AppSort.CACHE -> marks.size(apps.order.sizeOf(a))
            }
        }
    }
}

/** Quanto occupano in tutto le app dell'elenco, diviso in parti: toccandone una l'elenco mostra quella, dalla più grande. */
@Composable
private fun SpaceSummary(apps: AppsViewModel, shown: List<InstalledApp>) = Panel(Modifier.fillMaxWidth()) {
    val space = remember(shown) { AppSpace.of(shown) }
    val parts = space?.takeIf { !apps.measuring }?.let { spaceParts(it) }
    Column(Modifier.padding(10.dp), Arrangement.spacedBy(8.dp)) {
        if (parts != null) SpaceBar(parts.map { it.size to it.color }, 10.dp, Modifier.padding(horizontal = 4.dp))
        if (parts == null) Text(stringResource(R.string.apps_measuring), Modifier.padding(8.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        else BoxWithConstraints {
            // coi caratteri grandi o su uno schermo stretto quattro numeri in fila non ci stanno
            val across = if (maxWidth / LocalDensity.current.fontScale < 340.dp) 2 else 4
            Column(Modifier.selectableGroup(), Arrangement.spacedBy(4.dp)) {
                for (row in (listOf(null) + parts).chunked(across)) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (p in row) Measure(apps, p?.sort ?: AppSort.SIZE, p?.label ?: stringResource(R.string.apps_total), p?.size ?: parts.sumOf { it.size }, p?.color)
                }
            }
        }
    }
}

@Composable
private fun RowScope.Measure(apps: AppsViewModel, sort: AppSort, label: String, size: Long, color: Color?) {
    val on = apps.order == sort
    Column(Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(if (on) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
        .selectable(on, role = Role.RadioButton) { apps.arrange(sort, true) }.padding(horizontal = 6.dp, vertical = 8.dp)) {
        val ink = if (on) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (color != null) Box(Modifier.size(9.dp).background(color, CircleShape))
            Text(label, color = ink, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
        }
        Text(sizeText(size), color = ink, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Quanto si libera togliendo le app che non si usano; senza l'accesso ai dati di utilizzo, come darlo. */
@Composable
private fun UnusedCard(apps: AppsViewModel) {
    val unused = remember(apps.all, apps.unusedDays) { apps.unused() }
    if (apps.seesUsage && unused.isEmpty()) return
    Panel(Modifier.fillMaxWidth().padding(bottom = 4.dp)) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(10.dp)) {
            if (unused.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { for (a in unused.take(5)) AppIcon(a, 46.dp) }
            Text(stringResource(R.string.apps_unused_title), style = MaterialTheme.typography.titleLarge)
            Text(if (apps.seesUsage) unusedText(unused, apps.unusedDays) else stringResource(R.string.apps_unused_why),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton({ if (apps.seesUsage) apps.showUnused() else apps.askUsage() }, Modifier.align(Alignment.End)) { Text(if (apps.seesUsage) stringResource(R.string.apps_choose_unused) else stringResource(R.string.common_give_access)) }
        }
    }
}

/** «21,97 GB, 82 app non aperte da più di 30 giorni». */
internal fun unusedText(all: List<InstalledApp>, days: Int) = tr(R.string.apps_unused_summary, sizeText(all.sumOf { it.size }), trCount(R.plurals.apps_unused_count, all.size, all.size, days))

@Composable
private fun AppRow(a: InstalledApp, sort: AppSort, unused: Boolean, measuring: Boolean, most: Long, selected: Boolean?, onOpen: () -> Unit, onSelect: () -> Unit) = SelectablePanel(Modifier.fillMaxWidth(), selected, onOpen, onSelect) {
    Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        if (selected == true) IconTile(Icons.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary, 46.dp) else AppIcon(a, 46.dp)
        Column(Modifier.weight(1f)) {
            Text(a.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val last = when (if (unused) AppSort.UNUSED else sort) {
                AppSort.INSTALLED -> stringResource(R.string.apps_installed_when, relativeDay(a.installed))
                AppSort.UPDATED -> stringResource(R.string.apps_updated_when, relativeDay(a.updated))
                AppSort.UNUSED -> a.usage?.let { u -> u.opened?.let { stringResource(R.string.apps_used_when, relativeDay(it)) } ?: stringResource(R.string.apps_unused_for_a_year) }
                else -> a.version
            }
            Text(if (a.archived != null) stringResource(R.string.apps_archived_when, relativeDay(a.archived)) else listOfNotNull(last, if (a.enabled) null else stringResource(R.string.apps_disabled)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (most > 0) AppSpace.of(listOf(a))?.let { s ->
                val parts = spaceParts(s)
                SpaceBar((if (sort.part) parts.filter { it.sort == sort } else parts).map { it.size to it.color }, 5.dp, Modifier.padding(top = 6.dp), most)
            }
        }
        // di un'archiviata si sa solo quanto occupano i dati, con l'accesso ai dati di utilizzo
        if (a.archived == null || a.usage != null) Text(if (measuring && sort.part) "…" else sizeText(sort.sizeOf(a)), style = MaterialTheme.typography.bodyLarge)
    }
}

private val icons = LruCache<String, ImageBitmap>(300)

private fun iconOf(manager: PackageManager, a: InstalledApp): Drawable =
    // di un'archiviata Android tiene l'icona, ma bisogna dirgli che la si cerca fra quelle
    if (InstalledApps.ARCHIVES && a.archived != null) manager.getApplicationInfo(a.id, PackageManager.ApplicationInfoFlags.of(PackageManager.MATCH_ARCHIVED_PACKAGES)).loadIcon(manager)
    else manager.getApplicationIcon(a.id)

private fun loadIcon(context: Context, a: InstalledApp): ImageBitmap? {
    // aggiornandosi un'app può cambiare icona
    val key = "${a.id} ${a.updated}"
    return icons[key] ?: runCatching { iconOf(context.packageManager, a).toBitmap(144, 144).asImageBitmap() }.getOrNull()?.also { icons.put(key, it) }
}

@Composable
internal fun AppIcon(a: InstalledApp, size: Dp) {
    val context = LocalContext.current
    val icon by produceState(icons["${a.id} ${a.updated}"], a.id, a.updated) { value = withContext(Dispatchers.IO) { loadIcon(context, a) } }
    icon?.let { Image(it, null, Modifier.size(size)) } ?: IconTile(Icons.App, MaterialTheme.colorScheme.secondaryContainer, MaterialTheme.colorScheme.onSecondaryContainer, size)
}

internal fun shareApps(model: AppViewModel, apps: AppsViewModel, chosen: List<InstalledApp>) = model.runWork(if (chosen.size == 1) UiText(R.string.apps_preparing_one, chosen[0].name) else UiText.plural(R.plurals.apps_preparing_many, chosen.size, chosen.size)) { progress ->
    val files = chosen.map { apps.copy(it, progress) }
    withContext(Dispatchers.Main) {
        apps.select(emptySet())
        model.shareFiles(files)
    }
    null
}
