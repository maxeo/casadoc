package net.maxeo.casadoc.ui.photoedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.PhotoEditor
import net.maxeo.casadoc.PhotoSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.photoedit.Lost
import net.maxeo.casadoc.photoedit.PhotoFiles
import net.maxeo.casadoc.photoedit.SaveChoice
import net.maxeo.casadoc.photoedit.SaveFormat
import net.maxeo.casadoc.ui.retouch.SwitchRow
import kotlin.math.roundToInt

/** Uscendo con qualcosa di non salvato: salvare, buttare o restare. */
@Composable
internal fun UnsavedDialog(onDismiss: () -> Unit, onDrop: () -> Unit, onSave: () -> Unit) = AlertDialog(
    onDismiss,
    title = { Text(stringResource(R.string.common_leave_title), style = MaterialTheme.typography.headlineSmall) },
    text = { Text(stringResource(R.string.retouch_leave_text), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = {
        TextButton(onDrop, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.common_leave)) }
        TextButton(onSave) { Text(stringResource(R.string.common_save)) }
    },
    dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
)

/** Quello che del file non si può tenere modificabile, detto prima di cominciare. */
@Composable
internal fun LostDialog(lost: Set<Lost>, onDismiss: () -> Unit) = AlertDialog(
    onDismiss,
    title = { Text(stringResource(R.string.photoedit_lost_title), style = MaterialTheme.typography.headlineSmall) },
    text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
            for (l in lost.sorted()) Text("• " + stringResource(l.label), style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(R.string.photoedit_lost_copy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_understood)) } },
)

/** Una modifica rimasta a metà, trovata aprendone un'altra. */
@Composable
internal fun UnfinishedDialog(editor: PhotoEditor) = AlertDialog(
    editor::later,
    title = { Text(stringResource(R.string.photoedit_unfinished_title), style = MaterialTheme.typography.headlineSmall) },
    text = { Text(stringResource(R.string.photoedit_unfinished_text), style = MaterialTheme.typography.bodyLarge) },
    confirmButton = { TextButton(editor::resume) { Text(stringResource(R.string.photoedit_resume)) } },
    dismissButton = { TextButton(editor::discard, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.photoedit_discard)) } },
)
