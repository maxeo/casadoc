package net.maxeo.casadoc.ui.edit

import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PhotoPdfMaking
import net.maxeo.casadoc.R
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.scan.GoogleScanner
import net.maxeo.casadoc.ui.Icons

val ScanIcon = Icons.stroke("Scan", "M4 8V5q0-1 1-1h3M16 4h3q1 0 1 1v3M20 16v3q0 1-1 1h-3M8 20H5q-1 0-1-1v-3M8 9h8M8 12h8M8 15h5")

/** Lo scanner per la schermata delle pagine: dà come aprirlo, e dice se si sta scaricando o perché non parte. */
@Composable
fun rememberScanner(making: PhotoPdfMaking): Pair<GoogleScanner, () -> Unit> {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val scanner = remember { GoogleScanner(context) }
    DisposableEffect(scanner) { onDispose { scanner.close() } }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val pages = GoogleScanner.pages(result.data)
        if (pages.isNotEmpty()) making.add(pages)
        // annullato senza niente da tenere: si torna da dove si era venuti
        else if (making.photos.isEmpty() && !making.adding) making.close()
    }
    val open = { if (activity != null) scanner.open(activity, { making.photos.isEmpty() }) { launcher.launch(IntentSenderRequest.Builder(it).build()) } }
    LaunchedEffect(Unit) { if (making.scan && making.opensScanner()) open() }
    return scanner to open
}

/** Lo scaricamento in corso, o perché lo scanner non parte: in tutti e due i casi restano la fotocamera e la galleria. */
@Composable
fun ScannerNotice(scanner: GoogleScanner, onCancel: () -> Unit) {
    when (val s = scanner.state) {
        GoogleScanner.State.Ready -> Unit
        is GoogleScanner.State.Loading -> Column(Modifier.fillMaxWidth().padding(20.dp, 8.dp), Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.scan_loading), style = MaterialTheme.typography.bodyLarge)
            if (s.fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else LinearProgressIndicator({ s.fraction }, Modifier.fillMaxWidth())
        }
        is GoogleScanner.State.Failed -> {
            fun close() {
                scanner.state = GoogleScanner.State.Ready
            }
            AlertDialog(
                onDismissRequest = ::close,
                title = { Text(stringResource(R.string.scan_problem_title), style = MaterialTheme.typography.headlineSmall) },
                text = { Text(s.why.toString() + "\n\n" + stringResource(R.string.scan_problem_photos), style = MaterialTheme.typography.bodyLarge) },
                confirmButton = { TextButton(::close) { Text(stringResource(R.string.edit_photo_pdf)) } },
                dismissButton = {
                    TextButton({
                        close()
                        onCancel()
                    }) { Text(stringResource(R.string.common_cancel)) }
                },
            )
        }
    }
}

/** Come si chiama e che cosa diventa la scansione. */
@Composable
fun SaveScanDialog(name: String, onDismiss: () -> Unit, onSave: (String, Boolean) -> Unit) {
    var typed by rememberSaveable { mutableStateOf(name) }
    var images by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.scan_save_title), style = MaterialTheme.typography.headlineSmall) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(typed, { if (it.length <= CasadocFormat.MAX_TITLE) typed = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.common_name)) },
                    singleLine = true, shape = MaterialTheme.shapes.small, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
                Column(Modifier.selectableGroup()) {
                    Choice(stringResource(R.string.scan_as_pdf), stringResource(R.string.scan_as_pdf_detail), !images) { images = false }
                    Choice(stringResource(R.string.scan_as_images), stringResource(R.string.scan_as_images_detail), images) { images = true }
                }
            }
        },
        confirmButton = {
            TextButton({
                onDismiss()
                onSave(typed.trim(), images)
            }, enabled = typed.isNotBlank()) { Text(stringResource(R.string.common_save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.common_cancel)) } },
    )
}

@Composable
private fun Choice(title: String, detail: String, chosen: Boolean, onChoose: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(chosen, role = Role.RadioButton, onClick = onChoose).heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        RadioButton(chosen, null)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }

/** Le pagine rimaste da quando l'app si è chiusa; toccando fuori si decide la prossima volta. */
@Composable
fun LeftPagesDialog(model: AppViewModel) {
    val making = model.photoPdf
    var later by rememberSaveable { mutableStateOf(false) }
    if (making.left == 0 || later) return
    AlertDialog(
        onDismissRequest = { later = true },
        title = { Text(stringResource(R.string.scan_left_title), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(pluralStringResource(R.plurals.scan_left_text, making.left, making.left), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(making::resume) { Text(stringResource(R.string.scan_left_resume)) } },
        dismissButton = { TextButton(making::clear) { Text(stringResource(R.string.edit_leave_pdf)) } },
    )
}
