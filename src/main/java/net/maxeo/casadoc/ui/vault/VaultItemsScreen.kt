package net.maxeo.casadoc.ui.vault

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.graphics.Bitmap
import android.os.PersistableBundle
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.VaultAsk
import net.maxeo.casadoc.VaultItems
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.FolderAsk
import net.maxeo.casadoc.ui.FolderCard
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NothingFound
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SearchField
import net.maxeo.casadoc.ui.SelectablePanel
import net.maxeo.casadoc.ui.SelectionBar
import net.maxeo.casadoc.ui.folderActions
import net.maxeo.casadoc.ui.kindColors
import net.maxeo.casadoc.ui.kindIcon
import net.maxeo.casadoc.ui.kindName
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.shortDate
import net.maxeo.casadoc.ui.sizeText
import net.maxeo.casadoc.vault.VaultLevel
import net.maxeo.casadoc.vault.VaultSummary

/** Quello che si sta chiedendo sui documenti dell'elenco. */
sealed interface ItemAsk {
    data object New : ItemAsk
    class Rename(val item: VaultSummary) : ItemAsk
    class Trash(val items: List<String>, val folders: List<String> = emptyList()) : ItemAsk
    class Delete(val item: VaultSummary) : ItemAsk
}

/** La cassaforte aperta. [onSettings] e [onCode] portano alle sue impostazioni e alla creazione del codice, [onAdd] a scegliere file dal telefono. */
@Composable
fun Reserved.VaultItemsScreen(model: AppViewModel, onSettings: () -> Unit, onCode: () -> Unit, onAdd: () -> Unit) = Discreet {
    val items = model.vaultItems
    Surface(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { }, color = MaterialTheme.colorScheme.background) {
        when {
            items.documents == null -> Loading()
            items.trashOpen -> VaultTrash(model, items)
            else -> VaultList(model, items, onSettings, onCode, onAdd)
        }
        items.page?.let { VaultPageScreen(model, it) }
        VaultViewers(model)
        model.hiding.session?.takeIf { it.vault != null }?.let { net.maxeo.casadoc.ui.hide.HideScreen(model, it) }
        items.editor?.let { VaultEditorScreen(model, it) }
    }
}

/** Dove si scrive senza che la tastiera impari, e quello che si copia è segnato come delicato. */
@Composable
internal fun Reserved.Discreet(content: @Composable () -> Unit) {
    val context = LocalContext.current
    DisposableEffect(Unit) {
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        // anche quello che copiano le pagine e l'editor, che non passa da qui
        val listener = ClipboardManager.OnPrimaryClipChangedListener {
            runCatching {
                val clip: ClipData = clipboard.primaryClip ?: return@runCatching
                if (clip.description.extras?.getBoolean(SENSITIVE) == true) return@runCatching
                clip.description.extras = PersistableBundle().apply { putBoolean(SENSITIVE, true) }
                clipboard.setPrimaryClip(clip)
            }
        }
        clipboard.addPrimaryClipChangedListener(listener)
        onDispose { clipboard.removePrimaryClipChangedListener(listener) }
    }
    // quello che i visori e le finestre comuni ricordano (nomi, ricerche) resta in memoria: lo stato salvato di Android finisce sul disco
    val memory = remember { SaveableStateRegistry(null) { true } }
    CompositionLocalProvider(LocalSaveableStateRegistry provides memory) { PrivateKeyboard(content) }
}

// ClipDescription.EXTRA_IS_SENSITIVE: il nome vale anche prima di Android 13
private const val SENSITIVE = "android.content.extra.IS_SENSITIVE"

/** Si modifica qui, o si dice come fare: su un audio o un archivio non c'è niente da modificare. */
private fun editable(d: VaultSummary) = if (d.path == null) d.kind == CasadocFormat.KIND_NOTES else FileTypes.of(d.title)?.kind.let { it != FileKind.AUDIO && it != FileKind.ARCHIVE }

@Composable
private fun Reserved.VaultList(model: AppViewModel, items: VaultItems, onSettings: () -> Unit, onCode: () -> Unit, onAdd: () -> Unit) {
    val documents = items.documents.orEmpty().filter { it.trashed == null }
    val found = items.found
    val tree = items.folders
    val here = tree[items.folder]
    val shown = if (found != null) documents.filter { it.id in found } else documents.filter { it.folder == here?.id }
    val inside = if (found == null) tree.inside(here?.id) else emptyList()
    var ask by remember { mutableStateOf<ItemAsk?>(null) }
    var folderAsk by remember { mutableStateOf<FolderAsk?>(null) }
    // le scelte stanno solo in memoria: chiudendo la cassaforte se ne vanno con la schermata
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val chosen = shown.map { it.id }.filter { it in picked }
    val chosenFolders = inside.filter { it.id in picked }
    val count = chosen.size + chosenFolders.size
    val toggle = { id: String -> picked = if (id in picked) picked - id else picked + id }
    val grid = rememberLazyGridState()
    val returns = model.app.vault.returns
    // con poco posto o a caratteri grandi «Nuovo» sta nell'elenco: sopra coprirebbe gli avvisi
    val low = LocalConfiguration.current.screenHeightDp.dp < with(LocalDensity.current) { LOW.sp.toDp() }
    val top by remember(grid) { derivedStateOf { grid.firstVisibleItemIndex == 0 && grid.firstVisibleItemScrollOffset < 40 } }

    if (here != null) BackHandler { items.enter(here.parent) }
    if (items.query.isNotEmpty()) BackHandler { items.search("") }
    if (count > 0) BackHandler { picked = emptySet() }

    fun actionsOf(d: VaultSummary) = buildList {
        if (editable(d)) add(MenuAction(Icons.Edit, tr(R.string.common_edit)) { items.edit(d.id) })
        if (d.canRename) add(MenuAction(Icons.Letter, tr(R.string.common_rename)) { ask = ItemAsk.Rename(d) })
        if (d.kind.isNotEmpty()) add(MenuAction(Icons.Share, tr(R.string.common_share)) { items.give(d, open = false) })
        if (d.path != null) add(MenuAction(Icons.Open, tr(R.string.common_open_with_other_app)) { items.give(d, open = true) })
        add(MenuAction(Icons.Move, tr(R.string.library_move_to_folder)) { folderAsk = FolderAsk.Move(listOf(d.id)) })
        if (model.app.vault.covered) add(MenuAction(Icons.EyeOff, tr(R.string.vault_shots_file_mark)) { model.say(UiText(R.string.vault_shots_file_all)) })
        else add(MenuAction(if (d.covered) Icons.Eye else Icons.EyeOff, tr(if (d.covered) R.string.vault_shots_file_show else R.string.vault_shots_file_hide)) { items.cover(d, !d.covered) })
        add(MenuAction(Icons.Upload, tr(R.string.vault_items_take_out)) { items.ask = VaultAsk.TakeOut(listOf(d.id)) })
        add(MenuAction(Icons.Trash, tr(R.string.common_delete), danger = true) { ask = ItemAsk.Trash(listOf(d.id)) })
    }

    Box(Modifier.fillMaxSize()) {
        LazyVerticalGrid(
            GridCells.Adaptive(330.dp), Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)).imePadding(), grid,
            PaddingValues(16.dp, 0.dp, 16.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 96.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            wide {
                Column(Modifier.statusBarsPadding().padding(top = 8.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        if (here == null) IconAction(Icons.Back, stringResource(R.string.common_back)) { model.vault.leave() }
                        else IconAction(Icons.Back, stringResource(R.string.common_back)) { items.enter(here.parent) }
                        Text(here?.name ?: stringResource(R.string.vault_items_title), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                            style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        IconAction(Icons.Lock, stringResource(R.string.vault_items_close_now), tint = MaterialTheme.colorScheme.primary) { model.app.vault.close() }
                        IconAction(Icons.Settings, stringResource(R.string.vault_items_settings), onClick = onSettings)
                        OverflowMenu(stringResource(R.string.common_more), buildList {
                            add(MenuAction(Icons.NewFolder, stringResource(R.string.common_new_folder)) { folderAsk = FolderAsk.Create })
                            if (shown.isNotEmpty() || inside.isNotEmpty()) add(MenuAction(Icons.Todo, stringResource(R.string.common_select_all)) { picked = (shown.map { it.id } + inside.map { it.id }).toSet() })
                            if (here != null) addAll(folderActions(here) { folderAsk = it })
                            add(MenuAction(Icons.Trash, stringResource(R.string.vault_items_trash)) { items.trashOpen = true })
                        })
                    }
                    if (here == null) Text(stringResource(when (model.app.vault.state?.level) {
                        VaultLevel.EASY -> R.string.vault_items_open_easy
                        VaultLevel.MAXIMUM -> R.string.vault_items_open_maximum
                        else -> R.string.vault_items_open_recommended
                    }), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    else Text(tree.path(here.id).replace("/", " › "), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    SearchField(items.query, items::search, stringResource(R.string.vault_items_search))
                }
            }
            if (here == null && found == null) {
                if (model.app.vault.state?.hasCode == false && !items.codeLater) wide { Reminder(stringResource(R.string.vault_items_no_code), stringResource(R.string.vault_items_make_code), onCode, items::postponeCode) }
                returns.joining?.let { done -> wide { Joining(done, returns::cancel) } }
                if (returns.joining == null && !items.apartLater) returns.apart.firstOrNull()?.let { x ->
                    wide { Reminder(stringResource(R.string.vault_apart_notice), stringResource(R.string.common_open), { model.vault.apart.open(x) }) { items.apartLater = true } }
                }
                if (items.warns) wide { Report(items, returns.unread) }
            }
            if (low && count == 0 && found == null) wide { MainButton(stringResource(R.string.library_new_document), Icons.Add) { ask = ItemAsk.New } }
            items(inside, { "folder:${it.id}" }) { f ->
                FolderCard(f, documents.count { it.folder == f.id }, tree.inside(f.id).size, Modifier.animateItem(), if (count > 0) f.id in picked else null, { items.enter(f.id) }, { toggle(f.id) },
                    folderActions(f) { folderAsk = it }.toMutableList().apply { add(size - 1, MenuAction(Icons.Upload, tr(R.string.vault_items_take_out)) { items.ask = VaultAsk.TakeOut(emptyList(), listOf(f.id)) }) })
            }
            items(shown, { it.id }) { d ->
                VaultCard(items, d, tree.path(d.folder).takeIf { found != null && d.folder != null }, Modifier.animateItem(), if (count > 0) d.id in picked else null, { items.open(d, shown) }, { toggle(d.id) }, actionsOf(d))
            }
            if (shown.isEmpty() && inside.isEmpty()) wide {
                if (found != null) NothingFound(stringResource(R.string.library_no_results, items.query.trim()), null) { }
                else Text(stringResource(if (here != null) R.string.common_folder_empty else R.string.vault_items_empty), Modifier.fillMaxWidth().padding(vertical = 60.dp), MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
        }
        if (count > 0) SelectionBar(count, shown.size + inside.size, { picked = emptySet() }, { picked = (shown.map { it.id } + inside.map { it.id }).toSet() }) {
            IconAction(Icons.Move, stringResource(R.string.library_move_to_folder)) { folderAsk = FolderAsk.Move(chosen, chosenFolders) }
            IconAction(Icons.Upload, stringResource(R.string.vault_items_take_out)) { items.ask = VaultAsk.TakeOut(chosen, chosenFolders.map { it.id }) }
            IconAction(Icons.Trash, stringResource(R.string.common_delete), tint = MaterialTheme.colorScheme.error) { ask = ItemAsk.Trash(chosen, chosenFolders.map { it.id }) }
        } else if (!low) ExtendedFloatingActionButton(
            onClick = { ask = ItemAsk.New }, modifier = Modifier.align(Alignment.BottomEnd).windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), expanded = top,
            icon = { Icon(Icons.Add, stringResource(R.string.library_new_document), Modifier.size(24.dp)) },
            text = { Text(stringResource(R.string.library_new), style = MaterialTheme.typography.titleMedium) },
            containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary,
        )
    }
    ask?.let { ItemDialogs(model, it, { picked = emptySet() }, onAdd) { ask = null } }
    folderAsk?.let { VaultFolderDialogs(items, it, { a -> folderAsk = a }) { picked = emptySet() } }
}

// come VaultPage, più la barra della ricerca
private const val LOW = 640

private fun LazyGridScope.wide(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

/** Una cosa da fare, che si può rimandare alla prossima apertura: il codice, perché chi toglie il blocco schermo perderebbe tutto, o un'altra cassaforte da unire. */
@Composable
private fun Reserved.Reminder(text: String, action: String, onAction: () -> Unit, onLater: () -> Unit) = Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer) {
    Column(Modifier.padding(start = 14.dp, top = 14.dp, end = 14.dp, bottom = 4.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Warning, null, Modifier.size(22.dp))
            Text(text, style = MaterialTheme.typography.bodyLarge)
        }
        Row(Modifier.align(Alignment.End)) {
            TextButton(onLater) { Text(stringResource(R.string.vault_items_later)) }
            TextButton(onAction) { Text(action) }
        }
    }
}

/** I documenti di una copia stanno tornando: si può fare altro, o fermarli. */
@Composable
private fun Reserved.Joining(done: Float, onStop: () -> Unit) = Panel(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.vault_join_working), style = MaterialTheme.typography.bodyMedium)
        if (done < 0) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ done }, Modifier.fillMaxWidth())
        TextButton(onStop, Modifier.align(Alignment.End)) { Text(stringResource(R.string.common_cancel)) }
    }
}

/** Quello che aprendola non tornava. Non si elimina niente. */
@Composable
private fun Reserved.Report(items: VaultItems, unread: Int) {
    val r = items.report ?: return
    val lines = listOfNotNull(
        r.damaged.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.vault_items_damaged, it, it) },
        r.missing.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.vault_items_missing, it, it) },
        r.older.size.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.vault_items_older, it, it) },
        if (r.foldersLost) stringResource(R.string.vault_items_folders_lost) else null,
        if (unread > 0) pluralStringResource(R.plurals.vault_join_left, unread, unread) else null,
    )
    Banner(Icons.Warning, lines.joinToString("\n\n"))
}

@Composable
private fun Reserved.VaultCard(items: VaultItems, d: VaultSummary, where: String?, modifier: Modifier, selected: Boolean?, onOpen: () -> Unit, onSelect: (() -> Unit)?, actions: List<MenuAction>) {
    val picture by produceState<Bitmap?>(null, d.id, d.size, d.path, d.covered) { value = items.picture(d) }
    SelectablePanel(modifier.fillMaxWidth(), selected, onOpen, onSelect) {
        Row(Modifier.padding(start = 14.dp, top = 14.dp, bottom = 14.dp, end = 2.dp)) {
            val image = picture.takeIf { !d.covered }
            if (selected == true) IconTile(Icons.Check, MaterialTheme.colorScheme.primary, MaterialTheme.colorScheme.onPrimary)
            else if (image != null) Image(image.asImageBitmap(), null, Modifier.size(44.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
            else kindColors(d.kind).let { (container, content) -> IconTile(kindIcon(d.kind), container, content) }
            Column(Modifier.weight(1f).padding(start = 14.dp), Arrangement.spacedBy(3.dp)) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val type = if (d.path == null) kindName(d.kind) else d.title.substringAfterLast('.', "").uppercase().ifEmpty { tr(R.string.common_file) }
                Text(listOfNotNull(type, d.date?.let(::shortDate), sizeText(d.size)).joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (d.covered) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.EyeOff, null, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
                    Text(stringResource(R.string.vault_shots_file_mark), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
                }
                if (where != null) Text(where, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (d.preview.isNotEmpty()) Text(d.preview, Modifier.padding(top = 3.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                val moment = d.trashed?.let { stringResource(R.string.vault_items_deleted_when, relativeDay(it)) } ?: d.changed.takeIf { it > 0 }?.let { stringResource(R.string.library_edited_when, relativeDay(it)) }
                if (moment != null) Text(moment, Modifier.padding(top = 5.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelMedium)
            }
            if (selected == null) OverflowMenu(stringResource(R.string.common_more_for, d.title), actions) else Spacer(Modifier.size(12.dp))
        }
    }
}

@Composable
private fun Reserved.VaultTrash(model: AppViewModel, items: VaultItems) {
    BackHandler { items.trashOpen = false }
    LightSystemIcons(false)
    val gone = items.documents.orEmpty().filter { it.trashed != null }.sortedByDescending { it.trashed }
    var ask by remember { mutableStateOf<VaultSummary?>(null) }
    LazyVerticalGrid(GridCells.Adaptive(330.dp), Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing), contentPadding = PaddingValues(16.dp, 8.dp, 16.dp, 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        wide {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_back)) { items.trashOpen = false }
                    Text(stringResource(R.string.vault_items_trash), Modifier.weight(1f).padding(start = 4.dp).semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                }
                Text(stringResource(if (gone.isEmpty()) R.string.vault_items_trash_empty else R.string.vault_items_trash_note), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
        }
        items(gone, { it.id }) { d ->
            val actions = listOf(
                MenuAction(Icons.Restore, stringResource(R.string.files_restore)) { items.change { it.restore(d.id) } },
                MenuAction(Icons.Trash, stringResource(R.string.files_delete_forever), danger = true) { ask = d },
            )
            // toccandolo si ripristina o si elimina: qui dentro non si apre
            VaultCard(items, d, null, Modifier.animateItem(), null, { items.change { it.restore(d.id) } }, null, actions)
        }
    }
    ask?.let { ItemDialogs(model, ItemAsk.Delete(it), { }, { }) { ask = null } }
}
