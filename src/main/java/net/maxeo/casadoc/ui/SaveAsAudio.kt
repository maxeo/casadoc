package net.maxeo.casadoc.ui

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import net.maxeo.casadoc.ui.window.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.ExportPlan
import net.maxeo.casadoc.audio.ExportRange
import net.maxeo.casadoc.audio.SpeechExport
import net.maxeo.casadoc.audio.SpeechReader
import net.maxeo.casadoc.audio.SpokenDocument
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.library.Library
import net.maxeo.casadoc.ui.files.SaveAction
import net.maxeo.casadoc.ui.files.rememberSavePlace

/** «Salva come audio»: che cosa, poi dove; da lì lavora [SpeechExport], con la voce e la velocità che si stanno usando. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SaveAsAudio(title: String, document: SpokenDocument, speech: SpeechReader, say: (UiText) -> Unit, onDone: () -> Unit) {
    val context = LocalContext.current
    val export = (context.applicationContext as CasadocApp).speechExport
    var range by remember { mutableStateOf<ExportRange?>(null) }
    val pick = rememberSavePlace(SaveAction.SAVE) { target ->
        val chosen = range
        val voice = speech.voice
        val here = speech.here()
        if (target != null && chosen != null && voice != null && here != null) {
            val name = Library.fileName(if (FileTypes.of(title) != null) title.substringBeforeLast('.') else title, ".m4a")
            export.start(document, title, ExportPlan(chosen, here.section, here.place, document.sections), voice, speech.state.value.speed, target, name)
        }
        onDone()
    }
    fun choosePlace() = pick()
    // la notifica dice a che punto è; senza permesso si salva lo stesso
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { choosePlace() }
    fun choose(which: ExportRange) {
        range = which
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ask.launch(Manifest.permission.POST_NOTIFICATIONS)
        else choosePlace()
    }
    // «da qui» deve restare dov'era quando si è aperto il foglio
    LaunchedEffect(Unit) { speech.pause() }
    if (range == null) ModalBottomSheet(onDone, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Text(stringResource(R.string.audio_save_as), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Column(Modifier.padding(bottom = 16.dp)) {
            val unit = document.unit
            SheetRow(Icons.Document, stringResource(R.string.audio_export_all), stringResource(R.string.audio_export_all_detail)) { choose(ExportRange.ALL) }
            SheetRow(Icons.Play, stringResource(R.string.audio_export_from_here), stringResource(R.string.audio_export_from_here_detail)) { choose(ExportRange.FROM_HERE) }
            if (document.titles.size > 1) {
                val page = speech.paragraphs?.getOrNull(speech.paragraph)?.page ?: 0
                SheetRow(Icons.File, stringResource(unit.only), document.name(page)) { choose(ExportRange.PAGE) }
            }
        }
    }
}

/** L'attesa mentre si salva un audio, con come fermarlo, e com'è andata. */
@Composable
fun AudioExportProgress(export: SpeechExport, say: (UiText) -> Unit) {
    // da un browser non se ne comincia: quello in corso è del telefono
    if (LocalContext.current.viewer() != null) return
    LaunchedEffect(export.outcome) {
        export.outcome?.let(say)
        export.outcome = null
    }
    val state by export.state.collectAsState()
    val now = state ?: return
    AlertDialog({}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false), confirmButton = { TextButton({ export.cancel() }) { Text(stringResource(R.string.common_cancel)) } }, text = {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.audio_saving), style = MaterialTheme.typography.titleMedium)
            if (now.detail.isNotEmpty()) Text(now.detail, style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator({ now.fraction }, Modifier.fillMaxWidth())
            Text(stringResource(R.string.audio_export_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    })
}
