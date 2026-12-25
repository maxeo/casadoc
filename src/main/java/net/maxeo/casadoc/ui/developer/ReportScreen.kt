package net.maxeo.casadoc.ui.developer

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.R
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.ProblemReport
import net.maxeo.casadoc.log.Report
import net.maxeo.casadoc.log.ReportDevice
import net.maxeo.casadoc.ui.*
import net.maxeo.casadoc.ui.files.FilesTop

/** Il telefono come lo vede la segnalazione. */
internal fun reportDevice() = ReportDevice(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE, Build.VERSION.RELEASE, Build.VERSION.SDK_INT, deviceModel())

internal fun deviceModel() = if (Build.MODEL.startsWith(Build.MANUFACTURER, true)) Build.MODEL else "${Build.MANUFACTURER} ${Build.MODEL}"

/** Le due forme della segnalazione: [link] sta nell'indirizzo di GitHub, [full] col registro intero si condivide o si copia. */
private class Prepared(val link: Report, val full: Report)

/**
 * La segnalazione su GitHub: CasaDoc non spedisce niente, apre GitHub nel browser col testo già scritto e la persona la invia da lì. Chi non ha
 * GitHub la condivide.
 */
@Composable
internal fun ReportScreen(back: () -> Unit) {
    val context = LocalContext.current
    var description by rememberSaveable { mutableStateOf("") }
    var withLog by rememberSaveable { mutableStateOf(true) }
    // dopo l'apertura di GitHub con il registro accorciato: il testo intero è negli appunti
    var copied by rememberSaveable { mutableStateOf(false) }
    val lines by produceState<List<String>?>(null) {
        value = withContext(Dispatchers.IO) { ProblemReport.lines(AppLog.read()) }
    }
    val device = remember { reportDevice() }
    val prepared by produceState<Prepared?>(null, lines, description, withLog) {
        val all = lines ?: return@produceState
        // si aspetta che si smetta di scrivere
        if (value != null) delay(250)
        value = withContext(Dispatchers.Default) {
            val log = all.takeIf { withLog }
            val full = ProblemReport.build(device, description, log, fits = ProblemReport::fitsFull)
            val link = ProblemReport.build(device, description, log, log.orEmpty().size - full.left, ProblemReport::fitsUrl)
            Prepared(link, full)
        }
    }
    FilesTop(stringResource(R.string.problems_report), back)
    PageColumn {
        Banner(Icons.Info, stringResource(R.string.report_public) + "\n" + stringResource(R.string.report_account))
        OutlinedTextField(description, { description = it.take(4000); copied = false }, Modifier.fillMaxWidth(), minLines = 3,
            label = { Text(stringResource(R.string.report_what)) }, supportingText = { Text(stringResource(R.string.report_what_hint)) })
        Panel(Modifier.fillMaxWidth()) {
            Toggle(stringResource(R.string.report_include_log), stringResource(R.string.report_include_log_detail), withLog) { withLog = it; copied = false }
        }
        val ready = prepared
        Button({ ready?.let { copied = open(context, it) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready != null) {
            Icon(Icons.Globe, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.report_open))
        }
        OutlinedButton({ ready?.let { share(context, it.full) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled = ready != null) {
            Icon(Icons.Share, null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.report_share))
        }
        if (copied) Text(stringResource(R.string.report_in_clipboard), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        SectionTitle(stringResource(R.string.report_preview), Modifier.padding(top = 8.dp))
        if (ready == null) Text(stringResource(R.string.report_preparing), style = MaterialTheme.typography.bodyMedium)
        else {
            if (ready.link.left > ready.full.left) Text(stringResource(R.string.report_shortened), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            Panel(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(ProblemReport.plain(ready.link), Modifier.padding(14.dp), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

/** Apre GitHub; se il registro è stato accorciato il testo intero va negli appunti, e lo dice. Senza browser, il testo va negli appunti. */
private fun open(context: Context, prepared: Prepared): Boolean {
    val shortened = prepared.link.left > prepared.full.left || prepared.link.body != prepared.full.body
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ProblemReport.url(prepared.link))).addCategory(Intent.CATEGORY_BROWSABLE))
    } catch (e: ActivityNotFoundException) {
        copy(context, prepared.full)
        android.widget.Toast.makeText(context, R.string.report_no_browser, android.widget.Toast.LENGTH_LONG).show()
        return false
    }
    if (shortened) copy(context, prepared.full)
    return shortened
}

private fun copy(context: Context, report: Report) =
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CasaDoc", ProblemReport.plain(report)))

private fun share(context: Context, report: Report) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, report.title).putExtra(Intent.EXTRA_TEXT, ProblemReport.plain(report))
    try {
        context.startActivity(Intent.createChooser(send, null))
    } catch (e: ActivityNotFoundException) {
        copy(context, report)
    }
}
