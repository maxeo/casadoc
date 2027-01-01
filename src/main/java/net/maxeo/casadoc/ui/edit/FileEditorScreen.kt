package net.maxeo.casadoc.ui.edit

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.FileEditSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.edit.TextMode
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons

/** Indietro in una schermata che sta sopra tutte: quando quello che c'è sotto si apre dopo di lei, deve comunque arrivare prima qui. */
@Composable
internal fun TopBackHandler(model: AppViewModel, onBack: () -> Unit) =
    key(model.session?.id, model.session?.open != null, model.inner.size, model.pendingView, model.settingsOpen, model.documents != null) { BackHandler(onBack = onBack) }

/** Un file di testo o una tabella che si modifica, a tutto schermo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileEditorScreen(model: AppViewModel, session: FileEditSession) {
    val editing = model.editing
    var leaving by rememberSaveable { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val live = session.live
    val table = session.table
    // di traverso, con la tastiera aperta, resta posto solo per quello che si scrive
    val tight = WindowInsets.isImeVisible && LocalConfiguration.current.screenHeightDp < 480
    fun leave() {
        scope.launch {
            session.collect()
            if (session.dirty) leaving = true else editing.close()
        }
    }
    LightSystemIcons(false)
    TopBackHandler(model) { if (live?.state?.searching == true) live.page?.run("search") else if (!session.saving) leave() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top)).imePadding()) {
            if (!tight) Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close), enabled = !session.saving, onClick = ::leave)
                Column(Modifier.weight(1f)) {
                    Text(session.name, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    Text(stringResource(if (session.saving) R.string.document_saving else if (session.dirty) R.string.document_not_saved else R.string.document_saved), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (table != null) CodeSwitch(live != null) {
                    scope.launch { if (!session.flipTable()) model.say(UiText(R.string.edit_not_a_table)) }
                } else if (live != null && live.canLive) CodeSwitch(live.mode == TextMode.CODE) {
                    val code = live.mode != TextMode.CODE
                    model.app.settings.markdownCode(code)
                    live.show(if (code) TextMode.CODE else TextMode.LIVE)
                }
                Button({ editing.save() }, Modifier.heightIn(min = 48.dp), enabled = session.dirty && !session.saving) { Text(stringResource(R.string.common_save)) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (live != null) TextEditor(live, stringResource(R.string.edit_file_text), model.app.settings.wrapCode, focus = live.text.isEmpty())
                else if (table != null) TableEditor(session, table)
            }
            if (!tight) Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                if (live != null) Box(Modifier.navigationBarsPadding()) { TextBar(live, model.app.settings) }
                else Row(Modifier.fillMaxWidth().navigationBarsPadding().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    val tint = MaterialTheme.colorScheme.onSurface
                    IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = session.canUndo, tint = tint) { session.stepTable(back = true) }
                    IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = session.canRedo, tint = tint) { session.stepTable(back = false) }
                    TextButton(session::addRow) { Text(stringResource(R.string.edit_add_row)) }
                    TextButton(session::addColumn) { Text(stringResource(R.string.edit_add_column)) }
                }
            }
        }
    }

    if (leaving) LeaveDialog(session.name, { leaving = false }, { editing.save(close = true) }, editing::close)
    session.clash?.let { clash -> ClashDialog(session.name, { session.clash = null }) { editing.save(force = true, close = clash.close) } }
}

/** Si esce con modifiche non salvate. */
@Composable
internal fun LeaveDialog(name: String, onStay: () -> Unit, onSave: () -> Unit, onDiscard: () -> Unit) = AlertDialog(
    onDismissRequest = onStay,
    title = { Text(stringResource(R.string.common_leave_title), style = MaterialTheme.typography.headlineSmall) },
    text = { Text(stringResource(R.string.edit_save_text, name), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = {
        TextButton({
            onStay()
            onSave()
        }) { Text(stringResource(R.string.common_save)) }
    },
    dismissButton = {
        TextButton(onStay) { Text(stringResource(R.string.edit_continue)) }
        TextButton({
            onStay()
            onDiscard()
        }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.common_leave)) }
    },
)

/** Il file è cambiato mentre lo si modificava. */
@Composable
internal fun ClashDialog(name: String, onCancel: () -> Unit, onForce: () -> Unit) = AlertDialog(
    onDismissRequest = onCancel,
    title = { Text(stringResource(R.string.edit_clash_title), style = MaterialTheme.typography.headlineSmall) },
    text = { Text(stringResource(R.string.edit_clash_text, name), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton(onForce, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.edit_save_anyway)) } },
    dismissButton = { TextButton(onCancel) { Text(stringResource(R.string.common_cancel)) } },
)
