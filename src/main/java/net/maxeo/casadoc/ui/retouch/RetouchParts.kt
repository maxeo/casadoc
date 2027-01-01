package net.maxeo.casadoc.ui.retouch

import net.maxeo.casadoc.ui.WrappingBar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.ManifestItem
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.library.Document
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.hide.HideIcon
import net.maxeo.casadoc.ui.hide.HideScreen
import net.maxeo.casadoc.ui.photoedit.PhotoEditorScreen
import net.maxeo.casadoc.ui.photoedit.UnfinishedDialog
import net.maxeo.casadoc.ui.soundedit.SoundScreens
import java.io.File

/** Vero mentre sopra i visori c'è il taglio di un video: quello sotto deve fermarsi e lasciare il decodificatore. */
val LocalCovered = compositionLocalOf { false }

internal val CropIcon = Icons.stroke("Crop", "M7 2v13q0 2 2 2h13M2 7h13q2 0 2 2v13")
internal val CutIcon = Icons.stroke("Cut", "M9 6a3 3 0 1 1-6 0 3 3 0 1 1 6 0M9 18a3 3 0 1 1-6 0 3 3 0 1 1 6 0M8.500 8 20 19M8.500 16 20 5")
internal val MirrorIcon = Icons.stroke("Mirror", "M12 3v18M9 7v10H3zM15 7v10h6z")
internal val ColorsIcon = Icons.stroke("Colors", "M4 7h9M19 7h1M4 17h1M11 17h9M19 7a3 3 0 1 1-6 0 3 3 0 1 1 6 0M11 17a3 3 0 1 1-6 0 3 3 0 1 1 6 0")
internal val FlipShapeIcon = Icons.stroke("FlipShape", "M4 9h7v11H4zM14 13h6v7h-6M9 4h6q4 0 4 5m-2.500-2L19 9.500 21.500 7")

/** «Ritocca» o «Taglia», per il menu di un visore. [volume] è la cima della memoria in cui sta il file. */
fun retouchActions(model: AppViewModel, file: File, item: ManifestItem, kind: FileKind?, document: Document? = null, volume: File = file): List<MenuAction> = when (kind) {
    FileKind.PHOTO -> {
        val open = { quarters: Int -> model.retouching.open(RetouchTarget(file, item, document, volume), kind, quarters) }
        listOf(MenuAction(Icons.Retouch, tr(R.string.retouch_photo)) { open(0) }.apply { turned = open }, MenuAction(HideIcon, tr(R.string.hide_data)) { model.hiding.open(RetouchTarget(file, item, document, volume)) })
    }
    FileKind.VIDEO -> listOf(
        MenuAction(CutIcon, tr(R.string.retouch_video)) { model.retouching.open(RetouchTarget(file, item, document, volume), kind) },
        MenuAction(net.maxeo.casadoc.ui.studio.EditorIcon, tr(R.string.studio_open_in_editor)) { model.videoEditor.openFile(file) },
    )
    FileKind.AUDIO -> if (net.maxeo.casadoc.soundedit.SoundMedia.cuts(file)) listOf(MenuAction(net.maxeo.casadoc.ui.soundedit.SoundIcon, tr(R.string.sound_edit)) { model.soundEditor.open(RetouchTarget(file, item, document, volume)) }) else emptyList()
    else -> emptyList()
}

/** Il ritocco aperto, se c'è, sopra tutte le schermate. */
@Composable
fun RetouchScreens(model: AppViewModel) {
    model.retouching.photo?.let { PhotoRetouchScreen(model, it) }
    model.retouching.video?.let { VideoTrimScreen(model, it) }
    model.hiding.session?.takeIf { it.vault == null }?.let { HideScreen(model, it) }
    model.photoEditor.session?.let { PhotoEditorScreen(model, it) }
    if (model.photoEditor.unfinished != null) UnfinishedDialog(model.photoEditor)
    SoundScreens(model)
}

@Composable
internal fun RetouchTop(title: String, canSave: Boolean, onClose: () -> Unit, onSave: () -> Unit, actions: @Composable () -> Unit = {}) =
    WrappingBar(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), {
        IconAction(Icons.Back, stringResource(R.string.common_close), onClick = onClose)
        Text(title, Modifier.weight(1f).padding(horizontal = 4.dp).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
    }) {
        actions()
        Button(onSave, Modifier.heightIn(min = 48.dp), enabled = canSave) { Text(stringResource(R.string.common_save), maxLines = 1) }
    }

@Composable
internal fun SwitchRow(title: String, detail: String?, on: Boolean, modifier: Modifier = Modifier, onChange: (Boolean) -> Unit) =
    Row(modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 56.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }

@Composable
internal fun LeaveDialog(onDismiss: () -> Unit, onLeave: () -> Unit) =
    ConfirmDialog(stringResource(R.string.common_leave_title), stringResource(R.string.retouch_leave_text), stringResource(R.string.common_leave), danger = true, onDismiss, onLeave)

/** L'attesa mentre si scrive la copia: va avanti anche uscendo dall'app. */
@Composable
internal fun SavingDialog(label: String, hint: String?, /** Di un lavoro che non è fra quelli sui file. */ done: Float? = null, stop: (() -> Unit)? = null) {
    val jobs = (LocalContext.current.applicationContext as CasadocApp).files
    val job by jobs.state.collectAsState()
    AlertDialog({}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), confirmButton = { TextButton(stop ?: jobs::cancel) { Text(stringResource(R.string.common_cancel)) } }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            val fraction = if (stop != null) done else job?.fraction
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    })
}
