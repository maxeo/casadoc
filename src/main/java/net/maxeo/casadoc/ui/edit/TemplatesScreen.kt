package net.maxeo.casadoc.ui.edit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.ui.res.stringResource
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.Template
import net.maxeo.casadoc.edit.Templates
import net.maxeo.casadoc.files.FileNames
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.Loading
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.colorsOf
import net.maxeo.casadoc.ui.files.iconOf
import net.maxeo.casadoc.ui.files.kindLabel
import net.maxeo.casadoc.ui.files.rememberAccessRequest
import net.maxeo.casadoc.ui.sizeText
import net.maxeo.casadoc.ui.guides.HowToButton

/** «Da un modello»: i file da cui partire, e la guida finché chi usa l'app non ce ne ha messo uno. */
@Composable
fun TemplatesScreen(model: AppViewModel, onFolder: () -> Unit) {
    val templates = model.templates
    var chosen by remember { mutableStateOf<Template?>(null) }
    val access = rememberAccessRequest(model::say)
    LifecycleResumeEffect(Unit) {
        templates.load()
        onPauseOrDispose { }
    }
    LightSystemIcons(false)
    TopBackHandler(model) { templates.back() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
            FilesTop(templates.inside?.name ?: stringResource(R.string.edit_from_template), templates::back) {
                HowToButton(model, "template")
                if (templates.granted) OverflowMenu(stringResource(R.string.common_more), listOf(
                    MenuAction(Icons.Folder, stringResource(R.string.edit_templates_manage), run = onFolder),
                    MenuAction(Icons.Restore, stringResource(R.string.edit_templates_restore)) { templates.restore() },
                ))
            }
            val entries = templates.entries
            if (entries == null) Loading() else LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(4.dp),
                contentPadding = PaddingValues(12.dp, 4.dp, 12.dp, WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 24.dp)) {
                if (!templates.granted) item("access") {
                    Guide(stringResource(R.string.edit_templates_access_title), stringResource(R.string.edit_templates_access_text, Templates.PATH), stringResource(R.string.common_give_access), access)
                } else if (templates.guide) item("guide") {
                    Guide(stringResource(R.string.edit_templates_guide_title), stringResource(R.string.edit_templates_guide_text, Templates.PATH), stringResource(R.string.edit_templates_manage), onFolder, templates::closeGuide)
                }
                items(entries, { it.entry.path }) { t -> TemplateRow(t) { if (t.entry.folder) templates.enter(t.entry.file) else chosen = t } }
                if (entries.isEmpty()) item("empty") {
                    Text(stringResource(if (templates.inside == null) R.string.edit_templates_none else R.string.common_folder_empty), Modifier.padding(horizontal = 4.dp, vertical = 24.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
    val place = templates.place
    chosen?.let { t ->
        val name = remember(t) { if (place is NewPlace.Phone) FileNames.free(place.folder, t.name, false).name else t.name }
        // un casadoc diventa il documento stesso: fra i documenti ha un titolo, non un nome di file
        val document = place is NewPlace.Documents && t.isCasadoc
        val base = FileNames.split(name, false).first
        NameDialog(stringResource(if (document) R.string.library_new_document else R.string.edit_new_file), stringResource(if (document) R.string.common_title else R.string.common_name), if (document) base else name, stringResource(R.string.common_create), { chosen = null }, base.length) { templates.create(t, it) }
    }
}

/** Un riquadro in cima all'elenco, con una cosa da fare. */
@Composable
private fun Guide(title: String, text: String, action: String, onAction: () -> Unit, onClose: (() -> Unit)? = null) =
    Surface(Modifier.fillMaxWidth().padding(bottom = 8.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainerHigh) {
        Column(Modifier.padding(start = 16.dp, bottom = 6.dp, end = 4.dp)) {
            Row(Modifier.heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                if (onClose != null) IconAction(Icons.Close, stringResource(R.string.edit_templates_guide_close), onClick = onClose)
            }
            Text(text, Modifier.padding(end = 12.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            TextButton(onAction, Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(action) }
        }
    }

@Composable
private fun TemplateRow(t: Template, onClick: () -> Unit) = Panel(Modifier.fillMaxWidth(), onClick) {
    val e = t.entry
    val (container, content) = colorsOf(e.category, e.folder)
    val (name, extension) = FileNames.split(t.name, e.folder)
    Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 12.dp, vertical = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        IconTile(iconOf(e), container, content, 46.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(if (e.folder) stringResource(R.string.common_folder) else "${e.category?.let(::kindLabel) ?: stringResource(R.string.common_file)} $extension".trim() + " · ${sizeText(e.size)}", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
