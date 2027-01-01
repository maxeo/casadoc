package net.maxeo.casadoc.ui.vault

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ShareOptions
import net.maxeo.casadoc.VaultEditor
import net.maxeo.casadoc.VaultPage
import net.maxeo.casadoc.VaultView
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.format.Markdown.Block
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ui.FileViewer
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.InnerFolderRow
import net.maxeo.casadoc.ui.InnerFolderTop
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.LocalOpenInner
import net.maxeo.casadoc.ui.MediaViewer
import net.maxeo.casadoc.ui.hide.HideIcon
import net.maxeo.casadoc.vault.VaultContent
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.PlayButton
import net.maxeo.casadoc.ui.PlayerControls
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.TextImages
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.ui.displayBlocks
import net.maxeo.casadoc.ui.edit.CodeSwitch
import net.maxeo.casadoc.ui.edit.TextBar
import net.maxeo.casadoc.ui.edit.TextEditor
import net.maxeo.casadoc.ui.foldersIn
import net.maxeo.casadoc.ui.markdownWith
import net.maxeo.casadoc.ui.rememberPicture
import net.maxeo.casadoc.ui.rememberPosition
import net.maxeo.casadoc.ui.shortDate
import net.maxeo.casadoc.ui.sizeText

private val WIDTH = 720.dp

/** Un casadoc della cassaforte, da leggere: testo, registrazioni e allegati. Un appunto si modifica col suo pulsante. */
@Composable
internal fun Reserved.VaultPageScreen(model: AppViewModel, p: VaultPage) = key(p.id) {
    val items = model.vaultItems
    val m = p.manifest
    BackHandler { items.closePage() }
    var inside by remember { mutableStateOf("") }
    if (inside.isNotEmpty()) BackHandler { inside = inside.substringBeforeLast('/', "") }
    val blocks = remember(p.text) {
        val all = displayBlocks(p.text.orEmpty())
        // un titolo uguale a quello del documento sarebbe scritto due volte
        if ((all.firstOrNull() as? Block.Heading)?.text == m.title) all.drop(1) else all
    }
    val images = remember(p) { TextImages(p.images) { p.content("images/$it") } }
    Surface(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { }, color = MaterialTheme.colorScheme.background) {
        LazyColumn(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)),
            contentPadding = PaddingValues(bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val row = Modifier.widthIn(max = WIDTH).fillMaxWidth().padding(horizontal = 20.dp)
            item("top") {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconAction(Icons.Back, stringResource(R.string.common_back), Modifier) { items.closePage() }
                    Box(Modifier.weight(1f))
                    if (m.kind == CasadocFormat.KIND_NOTES) IconAction(Icons.Edit, stringResource(R.string.common_edit)) { items.edit(p.id) }
                    IconAction(Icons.Share, stringResource(R.string.common_share)) { items.transfers.shareWhole(p.id) }
                }
            }
            item("title") {
                Column(row.padding(bottom = 14.dp), Arrangement.spacedBy(4.dp)) {
                    Text(m.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
                    m.date?.let { Text(shortDate(it), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
                }
            }
            markdownWith(images, blocks, row, null)
            if (m.audio.isNotEmpty()) {
                item("recordings") { SectionTitle(stringResource(R.string.common_recordings), row.padding(top = 26.dp, bottom = 8.dp), "${m.audio.size}") }
                items(m.audio, { "audio:${it.id}" }) { a -> Recording(model, p, a, row.padding(bottom = 10.dp)) }
            }
            if (m.attachments.isNotEmpty()) {
                item("attachments") { SectionTitle(stringResource(R.string.common_attachments), row.padding(top = 26.dp, bottom = 8.dp), "${m.attachments.size}") }
                if (inside.isNotEmpty()) item("up") { InnerFolderTop(inside, row.padding(bottom = 10.dp)) { inside = inside.substringBeforeLast('/', "") } }
                items(foldersIn(m.attachments, inside), { "folder:${it.path}" }) { f -> InnerFolderRow(f.name, pluralStringResource(R.plurals.common_attachments_count, f.count, f.count), row.padding(bottom = 10.dp)) { inside = f.path } }
                items(m.attachments.filter { it.folder.orEmpty() == inside }, { it.id }) { a -> Attachment(model, p, a, row.padding(bottom = 10.dp)) }
            }
        }
    }
}

@Composable
private fun Reserved.Recording(model: AppViewModel, p: VaultPage, a: ManifestItem, modifier: Modifier) {
    val player = model.sound.player
    val state by player.state.collectAsState()
    val key = "vault/${p.id}/${a.file}"
    val active = state.key == key
    Panel(modifier) {
        Column(Modifier.padding(12.dp, 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (active) IconTile(Icons.Wave, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer, 48.dp)
                else PlayButton(false, 48.dp) {
                    p.content(a.file)?.let {
                        player.load(key, it, a.title, p.manifest.title, a.duration)
                        player.play()
                    }
                }
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (a.duration > 0) Text(clock(a.duration), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                OverflowMenu(stringResource(R.string.common_more_for, a.title), given(model, a.title, a) { p.content(a.file) })
            }
            AnimatedVisibility(active) {
                val position by rememberPosition(player, state.key)
                Box(Modifier.padding(top = 4.dp)) { PlayerControls(player, state, position) }
            }
        }
    }
}

@Composable
private fun Reserved.Attachment(model: AppViewModel, p: VaultPage, a: ManifestItem, modifier: Modifier) {
    val kind = p.kinds[a.id] ?: FileKind.OTHER
    Panel(modifier, { model.vaultItems.open(p, a) }) {
        Row(Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            val content = remember(p, a.id) { if (kind.media) p.content(a.file) else null }
            val picture = content?.let { rememberPicture(it, 160, kind == FileKind.VIDEO).value?.bitmap }
            if (picture != null) Image(picture, null, Modifier.size(44.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
            else IconTile(when (kind) {
                FileKind.PHOTO -> Icons.Gallery
                FileKind.VIDEO -> Icons.Film
                FileKind.AUDIO -> Icons.Wave
                FileKind.ARCHIVE -> Icons.Archive
                else -> Icons.Document
            }, MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text(a.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOf(a.file.substringAfterLast('.', "").uppercase(), sizeText(a.size)).filter { it.isNotEmpty() }.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OverflowMenu(stringResource(R.string.common_more_for, a.title), given(model, Library.nameOf(a), a) { p.content(a.file) })
        }
    }
}

/** Dare [item] a un'altra app: condividerlo, o aprirlo se è di quelli che si aprono. */
@Composable
private fun Reserved.given(model: AppViewModel, name: String, item: ManifestItem, content: () -> Content?): List<MenuAction> {
    val transfers = model.vaultItems.transfers
    return listOfNotNull(
        MenuAction(Icons.Share, stringResource(R.string.common_share)) { content()?.let { transfers.share(it, name, item.type) } },
        MenuAction(Icons.Open, stringResource(R.string.common_open_with_other_app)) { content()?.let { transfers.share(it, name, item.type, open = true) } }.takeIf { ShareOptions.canOpen(item) },
    )
}

/** I visori sopra, uno per ogni file aperto dentro un altro. */
@Composable
internal fun Reserved.VaultViewers(model: AppViewModel) {
    val items = model.vaultItems
    for (v in items.views) key(v.id) {
        val close = { items.close(v) }
        // un file dell'elenco si modifica da qui; un allegato, o la copia di quello che sta in un altro file, no
        val own = v.copy == null && v.entry.id == v.item
        val edit = MenuAction(Icons.Edit, stringResource(R.string.common_edit)) { items.edit(v.item) }.takeIf { own && v.kind != FileKind.AUDIO && v.kind != FileKind.ARCHIVE }
        val name = items.transfers.nameOf(v)
        CompositionLocalProvider(LocalOpenInner provides { inner, write -> items.openInner(v, inner, write) }) {
            if (v.kind.media && v.around.size > 1) MediaViewer(v.around.map { it.first }, v.around.associate { it.first.id to it.third }, v.entry.id, { a -> v.around.first { it.first.id == a.id }.second }, { a ->
                val content = v.around.first { it.first.id == a.id }.second
                sharing(model, if (own) a.title else Library.nameOf(a), a, content) + hideActions(model, content, a.title, v.around.first { it.first.id == a.id }.third)
            }, model::say, close)
            else FileViewer(model, v.entry, v.content, v.kind, listOfNotNull(edit) + sharing(model, name, v.entry, v.content).drop(1) + hideActions(model, v.content, v.entry.title, v.kind), { items.transfers.share(v.content, name, v.entry.type) },
                v.around.map { it.second }.ifEmpty { listOf(v.content) }, null, close)
        }
    }
}

private fun sharing(model: AppViewModel, name: String, item: ManifestItem, content: Content): List<MenuAction> {
    val transfers = model.vaultItems.transfers
    return listOfNotNull(
        MenuAction(Icons.Share, net.maxeo.casadoc.l10n.tr(R.string.common_share)) { transfers.share(content, name, item.type) },
        MenuAction(Icons.Open, net.maxeo.casadoc.l10n.tr(R.string.common_open_with_other_app)) { transfers.share(content, name, item.type, open = true) }.takeIf { ShareOptions.canOpen(item) },
    )
}

private fun hideActions(model: AppViewModel, content: Content, title: String, kind: FileKind) =
    if (kind == FileKind.PHOTO && content is VaultContent) listOf(MenuAction(HideIcon, net.maxeo.casadoc.l10n.tr(R.string.hide_data)) { model.hiding.open(content, title) }) else emptyList()

/** Un testo della cassaforte che si scrive. Si salva da solo, direttamente cifrato. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Reserved.VaultEditorScreen(model: AppViewModel, e: VaultEditor) {
    val items = model.vaultItems
    val live = e.live
    val tight = WindowInsets.isImeVisible && LocalConfiguration.current.screenHeightDp < 480
    LightSystemIcons(false)
    BackHandler { if (live.state.searching) live.page?.run("search") else items.finishEditing() }
    Surface(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { }, color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) {
            if (!tight) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_back)) { items.finishEditing() }
                Column(Modifier.weight(1f)) {
                    Text(e.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(stringResource(when (e.saving) {
                        VaultEditor.Saving.SAVED -> R.string.document_saved
                        VaultEditor.Saving.PENDING -> R.string.document_saving
                        VaultEditor.Saving.FAILED -> R.string.document_not_saved
                    }), style = MaterialTheme.typography.labelMedium, color = if (e.saving == VaultEditor.Saving.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (live.canLive) CodeSwitch(live.mode == TextMode.CODE) { live.show(if (live.mode == TextMode.CODE) TextMode.LIVE else TextMode.CODE) }
                Button({ items.finishEditing() }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_done)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) { TextEditor(live, stringResource(R.string.document_text_field), model.app.settings.wrapCode, focus = true, images = e.images, quiet = true) }
            if (!tight) Surface(color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.navigationBarsPadding()) { TextBar(live, model.app.settings) } }
        }
    }
}
