package net.maxeo.casadoc.ui.photoedit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.photoedit.Edits
import net.maxeo.casadoc.retouch.Geometry
import net.maxeo.casadoc.retouch.Retouch
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.retouch.SavingDialog
import net.maxeo.casadoc.ui.retouch.frame

/** L'editor avanzato, coi livelli. Come il ritocco veloce, sul nero e coi colori del tema scuro. */
@Composable
internal fun PhotoEditorScreen(model: AppViewModel, session: PhotoSession) = CasadocTheme(dark = true) {
    val editor = model.photoEditor
    val project = session.project
    var asking by rememberSaveable { mutableStateOf(false) }
    var leaving by rememberSaveable { mutableStateOf(false) }
    // uscendo si è scelto di salvare: poi si chiude
    var last by rememberSaveable { mutableStateOf(false) }
    var before by remember { mutableStateOf(false) }
    var snap by remember { mutableStateOf<Edits.Snap?>(null) }
    val looking = remember(session) { Looking() }
    var crop by remember(session, project.width, project.height) { mutableStateOf(Retouch(tall = project.height > project.width)) }
    val leave = { if (editor.unsaved) leaving = true else editor.close() }
    val save = { away: Boolean ->
        if (editor.direct) editor.save(away) else {
            last = away
            asking = true
        }
    }
    val gallery = rememberFilePicker(PickKind.PHOTOS, limit = 10) { editor.add(it) }
    LightSystemIcons()
    TopBackHandler(model) {
        when {
            editor.saving -> Unit
            session.tool != null -> session.tool = null
            else -> leave()
        }
    }
    LaunchedEffect(session.tool) { looking.whole() }

    Surface(Modifier.fillMaxSize(), color = Color.Black) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close), onClick = leave)
                Text(session.info.title, Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.history.canUndo, onClick = session::undo)
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.history.canRedo, onClick = session::redo)
                OverflowMenu(stringResource(R.string.photoedit_menu), listOfNotNull(
                    MenuAction(Icons.Save, tr(R.string.photoedit_save_as)) {
                        last = false
                        asking = true
                    },
                    MenuAction(Icons.Gallery, tr(R.string.photoedit_add_photo), run = gallery),
                    MenuAction(Icons.Photo, tr(R.string.photoedit_take_photo)) { model.camera.layer() },
                    if (project.layers.size > 1) MenuAction(Icons.Merge, tr(R.string.photoedit_merge_all)) { editor.merge(project.layers, project.layers.first()) } else null,
                ))
                Button({ save(false) }, Modifier.heightIn(min = 48.dp), enabled = !editor.saving) { Text(stringResource(R.string.common_save), maxLines = 1) }
            }
            BoxWithConstraints(Modifier.weight(1f)) {
                val wide = maxWidth > maxHeight * 1.1f || maxWidth >= 840.dp
                val view: @Composable (Modifier) -> Unit = { m -> View(model, session, looking, crop, { crop = it }, before, { before = it }, snap, { snap = it }, m) }
                val panel: @Composable (Modifier) -> Unit = { m ->
                    Surface(m, color = MaterialTheme.colorScheme.surfaceContainer) {
                        Column(Modifier.verticalScroll(remember(session.tool) { androidx.compose.foundation.ScrollState(0) }).padding(vertical = 8.dp)) {
                            when (session.tool) {
                                PhotoTool.LAYERS -> LayersPanel(editor, session, gallery)
                                PhotoTool.MOVE -> MovePanel(session)
                                PhotoTool.ADJUST -> AdjustPanel(session)
                                PhotoTool.CROP -> CropPanel(session, crop) { crop = it }
                                PhotoTool.SIZE -> SizePanel(session)
                                null -> Unit
                            }
                        }
                    }
                }
                // di traverso i comandi stanno di fianco, se no alla foto non resterebbe niente
                if (wide) Row(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxHeight())
                    Column(Modifier.width(360.dp.coerceAtMost(this@BoxWithConstraints.maxWidth / 2)).fillMaxHeight()) {
                        Tools(session, gallery)
                        if (session.tool != null) panel(Modifier.fillMaxWidth().weight(1f))
                    }
                } else Column(Modifier.fillMaxSize()) {
                    view(Modifier.weight(1f).fillMaxWidth())
                    if (session.tool != null) panel(Modifier.fillMaxWidth().heightIn(max = this@BoxWithConstraints.maxHeight * 0.48f))
                    Tools(session, gallery)
                }
            }
        }
    }
    if (asking) SaveDialog(editor, session, { asking = false }) {
        asking = false
        editor.saveAs(it, last)
    }
    if (leaving) UnsavedDialog({ leaving = false }, {
        leaving = false
        editor.close()
    }) {
        leaving = false
        save(true)
    }
    if (editor.warn) LostDialog(session.info.lost) { editor.warn = false }
    if (editor.saving) SavingDialog(stringResource(R.string.retouch_saving_photo), null)
}

/** L'immagine, con sopra quello che serve allo strumento in mano. */
@Composable
private fun View(
    model: AppViewModel, session: PhotoSession, looking: Looking, crop: Retouch, onCrop: (Retouch) -> Unit, before: Boolean, onBefore: (Boolean) -> Unit, snap: Edits.Snap?, onSnap: (Edits.Snap?) -> Unit, modifier: Modifier,
) {
    val density = LocalDensity.current
    val near = with(density) { 28.dp.toPx() }
    val far = with(density) { 36.dp.toPx() }
    val project = session.project
    val tool = session.tool
    val cut by androidx.compose.runtime.rememberUpdatedState(crop)
    val setCut by androidx.compose.runtime.rememberUpdatedState(onCrop)
    val setSnap by androidx.compose.runtime.rememberUpdatedState(onSnap)
    val touching = remember(session, tool, near, far) {
        when (tool) {
            PhotoTool.MOVE, PhotoTool.LAYERS -> MoveTouch(session, looking, near, far, { setSnap(it) }) { model.say(UiText(R.string.photoedit_locked_detail)) }
            PhotoTool.CROP -> CropTouch(session, looking, near, { cut }) { setCut(it) }
            else -> null
        }
    }
    val g = Geometry(project.width, project.height, crop)
    val shown = if (before) session.start else if (tool == PhotoTool.CROP && !g.straight) remember(project, crop.angle) { Edits.canvas(project, project.width, project.height, g.placed) } else project
    val accent = MaterialTheme.colorScheme.primary
    Box(modifier) {
        PhotoCanvas(session, shown, looking, touching, stringResource(R.string.photoedit_image, project.width, project.height), onBefore, { model.say(UiText(R.string.photoedit_not_shown)) }, Modifier.fillMaxSize()) {
            if (!before) when (tool) {
                PhotoTool.MOVE, PhotoTool.LAYERS -> handles(session.layer, looking.of(project), snap, far, accent)
                PhotoTool.CROP -> looking.of(project).onScreen(g.frame).let { (at, size) -> frame(at, size) }
                else -> Unit
            }
        }
        if (before) Surface(Modifier.align(Alignment.TopCenter).padding(8.dp), MaterialTheme.shapes.small, Color.Black.copy(alpha = 0.6f)) { Text(stringResource(R.string.retouch_before), Modifier.padding(horizontal = 14.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge) }
    }
}

/** Gli strumenti, coi loro nomi. Toccando quello in mano lo si posa. */
@Composable
private fun Tools(session: PhotoSession, onAdd: () -> Unit) = Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 4.dp)) {
        for (t in PhotoTool.entries) {
            val on = session.tool == t
            ToolItem(t.icon, stringResource(t.label), on, Modifier.selectable(on, role = Role.Tab) { session.tool = if (on) null else t })
        }
        ToolItem(Icons.Gallery, stringResource(R.string.photoedit_add_photo), false, Modifier.clickable(role = Role.Button, onClick = onAdd))
    }
}

@Composable
private fun ToolItem(icon: ImageVector, label: String, on: Boolean, action: Modifier) {
    val color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Column(Modifier.clip(MaterialTheme.shapes.small).then(action).widthIn(min = 72.dp, max = 132.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)).heightIn(min = 60.dp).padding(horizontal = 8.dp, vertical = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
        Icon(icon, null, tint = color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, textAlign = TextAlign.Center, maxLines = 2)
    }
}
