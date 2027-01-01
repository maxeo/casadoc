package net.maxeo.casadoc.ui.developer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.ui.*
import net.maxeo.casadoc.ui.files.FilesTop

private const val LOG = "log"
private const val REPORT = "report"

/** «Problemi e registro», per tutti: tenere o no il registro, leggerlo, e preparare una segnalazione. */
@Composable
internal fun Reserved.ProblemsScreen(close: () -> Unit) {
    var inner by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { if (inner != null) inner = null else close() }
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding()) {
            when (inner) {
                LOG -> LogScreen(back)
                REPORT -> ReportScreen(back)
                else -> ProblemsHome(onLog = { inner = LOG }, onReport = { inner = REPORT }, back)
            }
        }
    }
}

/** La segnalazione da sola, aperta dall'avviso dopo una chiusura improvvisa. */
@Composable
internal fun Reserved.ReportPage(close: () -> Unit) {
    BackHandler(onBack = close)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding()) { ReportScreen(close) }
    }
}

/** La colonna delle pagine: su uno schermo largo resta in mezzo, senza allungarsi. */
@Composable
internal fun Reserved.PageColumn(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(16.dp), Arrangement.spacedBy(12.dp), content = content)
    }

@Composable
private fun Reserved.ProblemsHome(onLog: () -> Unit, onReport: () -> Unit, back: () -> Unit) {
    FilesTop(stringResource(R.string.problems_title), back)
    var keep by remember { mutableStateOf(AppLog.kept()) }
    val summary by produceState<Pair<Int, Long>?>(null) {
        value = withContext(Dispatchers.IO) { AppLog.read().size to AppLog.size() }
    }
    PageColumn {
        // la voce che conta di più, in evidenza
        Surface(Modifier.fillMaxWidth(), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer) {
            Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onReport).heightIn(min = 72.dp).padding(horizontal = 16.dp, vertical = 12.dp),
                Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
                Icon(Icons.Warning, null, Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.problems_report), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(R.string.problems_report_detail), style = MaterialTheme.typography.bodyMedium)
                }
                Icon(Icons.Right, null, Modifier.size(20.dp))
            }
        }
        Panel(Modifier.fillMaxWidth()) {
            Column {
                Toggle(stringResource(R.string.problems_keep), stringResource(R.string.problems_keep_detail), keep) {
                    keep = it
                    AppLog.keep(it)
                }
                SettingsDivider()
                Row(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onLog).heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                    Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.problems_read), style = MaterialTheme.typography.bodyLarge)
                        summary?.let { (count, bytes) ->
                            Text(stringResource(if (count == 1) R.string.dev_summary_one else R.string.dev_summary, count, sizeText(bytes)),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Icon(Icons.Right, null, Modifier.size(20.dp), MaterialTheme.colorScheme.outline)
                }
            }
        }
        Text(stringResource(R.string.problems_privacy), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
