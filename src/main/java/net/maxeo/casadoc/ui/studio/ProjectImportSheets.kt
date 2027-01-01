package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.FoundProject
import net.maxeo.casadoc.ProjectImporting
import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.files.PhoneStorage
import net.maxeo.casadoc.ui.files.rememberAccessRequest
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import net.maxeo.casadoc.video.exchange.Arrived
import net.maxeo.casadoc.video.exchange.ExchangeFormat
import net.maxeo.casadoc.video.exchange.NoteKind

/** Le finestre dei progetti di altri editor: prima di crearne uno, e che cosa è cambiato quando si apre. */
@Composable
internal fun ProjectImportSheets(model: AppViewModel) {
    val importing = model.projectImporting
    importing.found?.let { FoundSheet(model, importing, it) }
    val open = model.videoEditor.session?.project?.id
    if (open != null) importing.reports[open]?.let { report -> ReportSheet(importing, report) { importing.reports.remove(open) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FoundSheet(model: AppViewModel, importing: ProjectImporting, f: FoundProject) {
    val context = LocalContext.current
    var granted by remember { mutableStateOf(PhoneStorage(context).granted()) }
    LifecycleResumeEffect(Unit) {
        granted = PhoneStorage(context).granted()
        onPauseOrDispose { }
    }
    val ask = rememberAccessRequest(model::say)
    val inside = f.import.files.count { it.inside }
    val absent = f.import.files.count { it.real && !it.inside }
    ModalBottomSheet(importing::dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.projectimport_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            Column {
                Text(f.name, style = MaterialTheme.typography.titleMedium)
                Text(formatName(f.import.format), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            }
            if (inside > 0) Text(pluralStringResource(R.plurals.projectimport_inside, inside, inside, Formats.size(f.import.bytes)) + "\n" + stringResource(R.string.projectimport_where, importing.place), style = MaterialTheme.typography.bodyLarge)
            if (absent > 0) Text(pluralStringResource(R.plurals.projectimport_absent, absent, absent), style = MaterialTheme.typography.bodyLarge)
            if (granted) Button(importing::make, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.projectimport_make)) }
            else {
                Text(stringResource(R.string.files_access_text), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                Button(ask, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.common_give_access)) }
            }
            if (f.look != null) OutlinedButton(importing::look, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.projectimport_look)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReportSheet(importing: ProjectImporting, r: Arrived, close: () -> Unit) =
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        val find = stringResource(R.string.studio_find)
        Column(Modifier.navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            // i file possono essere centinaia
            LazyColumn(Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (r.notes.isNotEmpty()) item { Title(stringResource(R.string.projectimport_notes)) }
                items(r.notes) { n ->
                    val text = stringResource(noteText(n.kind))
                    Text(if (n.count > 1) stringResource(R.string.projectimport_times, text, n.count) else text, style = MaterialTheme.typography.bodyLarge)
                }
                if (r.missing.isNotEmpty()) item { Title(stringResource(R.string.projectimport_missing), stringResource(R.string.projectimport_missing_text, find)) }
                items(r.missing) { FileName(it) }
                if (r.unreadable.isNotEmpty()) item { Title(stringResource(R.string.projectimport_unreadable), stringResource(R.string.projectimport_unreadable_text, "${importing.place}/${r.folder?.name}", find)) }
                items(r.unreadable) { FileName(it) }
            }
            Button(close, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text(stringResource(R.string.common_close)) }
        }
    }

@Composable
private fun Title(title: String, text: String? = null) = Column(Modifier.padding(top = 4.dp)) {
    Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    if (text != null) Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
}

@Composable
private fun FileName(name: String) = Text(name, style = MaterialTheme.typography.bodyLarge)

/** Nomi propri: uguali in ogni lingua. */
private fun formatName(f: ExchangeFormat) = when (f) {
    ExchangeFormat.XMEML -> "Final Cut Pro 7 XML"
    ExchangeFormat.FCPXML -> "Final Cut Pro (FCPXML)"
    ExchangeFormat.OTIO -> "OpenTimelineIO"
}

private fun noteText(k: NoteKind) = when (k) {
    NoteKind.EFFECTS -> R.string.projectimport_note_effects
    NoteKind.SPEED -> R.string.projectimport_note_speed
    NoteKind.ANIMATION -> R.string.projectimport_note_animation
    NoteKind.POSITION -> R.string.projectimport_note_position
    NoteKind.TRANSITIONS -> R.string.projectimport_note_transitions
    NoteKind.COMPOUND -> R.string.projectimport_note_compound
    NoteKind.GENERATORS -> R.string.projectimport_note_generators
    NoteKind.AUDIO_FADES -> R.string.projectimport_note_audio_fades
    NoteKind.MARKERS -> R.string.projectimport_note_markers
    NoteKind.MORE_TIMELINES -> R.string.projectimport_note_more_timelines
    NoteKind.FRAME_SHAPE -> R.string.projectimport_note_frame_shape
    NoteKind.TOO_SHORT -> R.string.projectimport_note_too_short
    NoteKind.UNKNOWN -> R.string.projectimport_note_unknown
}
