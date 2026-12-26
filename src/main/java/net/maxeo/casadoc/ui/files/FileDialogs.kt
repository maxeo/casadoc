package net.maxeo.casadoc.ui.files

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import net.maxeo.casadoc.R
import net.maxeo.casadoc.archive.ArchiveFormat
import net.maxeo.casadoc.archive.CompressionLevel
import net.maxeo.casadoc.files.Answer
import net.maxeo.casadoc.files.Choice
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.sizeText

/** Le domande delle operazioni in corso, sopra qualunque schermata dell'app. */
@Composable
fun FileDialogs(files: FilesViewModel) {
    val question by files.jobs.question.collectAsState()
    question?.let { q -> ConflictDialog(q, q.conflict.place ?: q.conflict.existing.parentFile?.let(files::volumeName).orEmpty()) }
    files.removal?.let { r ->
        val one = r.files.singleOrNull()
        val text = if (one == null) stringResource(R.string.files_delete_many_text) else stringResource(if (one.isDirectory) R.string.files_delete_folder_text else R.string.files_delete_one_text, one.name)
        ConfirmDialog(if (one == null) pluralStringResource(R.plurals.files_delete_many_title, r.files.size, r.files.size) else if (one.isDirectory) stringResource(R.string.library_delete_folder_title) else stringResource(R.string.files_delete_one_title),
            if (r.wiped > 0) pluralStringResource(R.plurals.similar_whole_groups, r.wiped, r.wiped) + "\n\n" + text else text,
            stringResource(R.string.common_delete), danger = true, files::dismissRemoval, r.confirmed)
    }
    files.locked?.let { l ->
        PasswordDialog(l.archive.name, l.wrong, stringResource(R.string.archive_extract), { files.locked = null }) { files.extract(l.archive, l.folder, it) }
    }
}

@Composable
private fun ConflictDialog(q: Question, folder: String) {
    val c = q.conflict
    var all by remember(q) { mutableStateOf(false) }
    val new = c.new
    val old = c.old
    AlertDialog(
        { },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(if (c.folders) stringResource(R.string.files_conflict_folder_title) else stringResource(R.string.files_conflict_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {

                Text(stringResource(when {
                    c.folders -> R.string.files_conflict_merge_text
                    !c.canReplace -> R.string.files_conflict_kinds_text
                    else -> R.string.files_conflict_text
                }, folder, c.existing.name), style = MaterialTheme.typography.bodyLarge)
                // una misura che il servizio non dice non si scrive
                if (!c.folders && c.canReplace) Text(if (new.size < 0 || old.size < 0) stringResource(R.string.files_conflict_compare_dates, relativeDay(new.modified), relativeDay(old.modified))
                    else stringResource(R.string.files_conflict_compare, sizeText(new.size), relativeDay(new.modified), sizeText(old.size), relativeDay(old.modified)),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (q.many) Row(Modifier.fillMaxWidth().toggleable(all, role = Role.Checkbox) { all = it }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(all, null, Modifier.padding(end = 12.dp))
                    Text(stringResource(R.string.files_same_for_all), style = MaterialTheme.typography.bodyLarge)
                }
            }
        },
        confirmButton = {
            // uno sotto l'altro: coi caratteri grandi quattro pulsanti in fila non ci stanno
            Column(horizontalAlignment = Alignment.End) {
                TextButton({ q.reply(Answer(Choice.KEEP_BOTH, all)) }) { Text(if (c.folders) stringResource(R.string.files_keep_both_folders) else stringResource(R.string.common_keep_both)) }
                if (c.canReplace) TextButton({ q.reply(Answer(Choice.REPLACE, all)) }) { Text(if (c.folders) stringResource(R.string.files_merge) else stringResource(R.string.common_replace)) }
                TextButton({ q.reply(Answer(Choice.SKIP, all)) }) { Text(stringResource(R.string.files_skip)) }
                TextButton({ q.reply(null) }) { Text(stringResource(R.string.files_cancel_all)) }
            }
        },
    )
}

@Composable
private fun Password(value: String, label: String, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null, onChange: (String) -> Unit) = OutlinedTextField(value, onChange, modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
    shape = MaterialTheme.shapes.small, visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    keyboardActions = KeyboardActions(onDone = onDone?.let { done -> { done() } }))

@Composable
internal fun PasswordDialog(archive: String, wrong: Boolean, action: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var password by remember(archive, wrong) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    AlertDialog(onDismiss,
        title = { Text(if (wrong) stringResource(R.string.archive_password_was_wrong) else stringResource(R.string.archive_password_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.files_archive_locked, archive), style = MaterialTheme.typography.bodyLarge)
                Password(password, stringResource(R.string.files_password), Modifier.focusRequester(focus), { if (password.isNotEmpty()) onConfirm(password) }) { password = it }
                LaunchedEffect(Unit) { focus.requestFocus() }
            }
        },
        confirmButton = { TextButton({ onConfirm(password) }, enabled = password.isNotEmpty()) { Text(action) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

@Composable
fun CompressDialog(proposed: String, onDismiss: () -> Unit, onConfirm: (String, ArchiveFormat, CompressionLevel, String?) -> Unit) {
    var name by rememberSaveable { mutableStateOf(proposed) }
    var format by rememberSaveable { mutableStateOf(ArchiveFormat.ZIP) }
    var level by rememberSaveable { mutableStateOf(CompressionLevel.NORMAL) }
    var password by remember { mutableStateOf("") }
    // agli altri formati qui la password non si sa mettere
    val lockable = format == ArchiveFormat.ZIP
    val tarred = format == ArchiveFormat.TAR_GZ || format == ArchiveFormat.TAR_XZ
    val chosen = if (tarred && level == CompressionLevel.STORE) CompressionLevel.NORMAL else level
    // si restringe con la tastiera: scorre il contenuto, e «Crea» e «Annulla» restano in vista
    AlertDialog(onDismiss, modifier = Modifier.safeDrawingPadding(), properties = DialogProperties(decorFitsSystemWindows = false),
        title = { Text(stringResource(R.string.files_create_archive), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.common_name)) }, singleLine = true, shape = MaterialTheme.shapes.small, suffix = { Text(".${format.extension}") })
                Text(stringResource(R.string.common_type), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for (f in ArchiveFormat.entries) FilterChip(format == f, { format = f }, { Text(f.extension) }) }
                Text(stringResource(format.about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (format != ArchiveFormat.TAR) {
                    Text(stringResource(R.string.files_compression), style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        // senza comprimere un tar.gz e un tar.xz non hanno senso: c'è il tar
                        for (l in CompressionLevel.entries) if (l != CompressionLevel.STORE || !tarred) FilterChip(chosen == l, { level = l }, { Text(stringResource(l.label)) })
                    }
                }
                if (lockable) Password(password, stringResource(R.string.files_password_optional)) { password = it }
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                onConfirm(name.trim(), format, chosen, password.takeIf { lockable && it.isNotEmpty() })
            }, enabled = name.isNotBlank()) { Text(stringResource(R.string.common_create)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } })
}

/** L'operazione in corso, sopra la barra: intanto si può continuare a usare l'app. */
@Composable
fun JobCard(job: FileJob, onCancel: () -> Unit, modifier: Modifier) = Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
    Row(modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f), Arrangement.spacedBy(6.dp)) {
            Text(job.label.toString(), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            val fraction = job.fraction
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
            Text(if (fraction != null) "${sizeOrCount(job)} · ${job.name}" else job.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onCancel) { Text(stringResource(R.string.common_cancel)) }
    }
}

private fun sizeOrCount(job: FileJob) = "${((job.fraction ?: 0f) * 100).toInt()}%"
