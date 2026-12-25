package net.maxeo.casadoc.ui.developer

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.BuildConfig
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.Entry
import net.maxeo.casadoc.log.Level
import net.maxeo.casadoc.ui.*
import net.maxeo.casadoc.ui.files.FilesTop
import java.io.File
import java.text.DateFormat
import java.util.Date

internal class Taps {
    private val times = ArrayDeque<Long>()
    fun remaining(now: Long): Int {
        while (times.isNotEmpty() && now - times.first() >= 60000) times.removeFirst()
        times.add(now)
        return (7 - times.size).also { if (it == 0) times.clear() }
    }
}

@Composable
internal fun Version(settings: AppSettings) {
    val context = LocalContext.current
    val taps = remember { Taps() }
    var toast by remember { mutableStateOf<Toast?>(null) }
    Column(Modifier.fillMaxWidth().clickable(role = Role.Button) {
        val message = if (settings.developer) context.getString(R.string.dev_already)
        else when (val left = taps.remaining(SystemClock.elapsedRealtime())) {
            0 -> {
                settings.showDeveloper(true)
                context.getString(R.string.dev_active)
            }
            1 -> context.getString(R.string.dev_one)
            2, 3 -> context.getString(R.string.dev_remaining, left)
            else -> return@clickable
        }
        toast?.cancel()
        toast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
    }.padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.settings_version, BuildConfig.VERSION_NAME), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private val Level.title get() = when (this) {
    Level.CRASH -> R.string.dev_crash
    Level.ERROR -> R.string.dev_errors
    Level.WARNING -> R.string.dev_warnings
    Level.INFO -> R.string.dev_info
}

@Composable
internal fun DeveloperScreen(settings: AppSettings, close: () -> Unit) {
    var log by rememberSaveable { mutableStateOf(false) }
    val back = { if (log) log = false else close() }
    BackHandler(onBack = back)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding()) {
            if (log) LogScreen(back) else {
                FilesTop(stringResource(R.string.dev_options), back)
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(12.dp)) {
                    val summary by produceState<Pair<Int, Long>?>(null) {
                        value = withContext(Dispatchers.IO) { AppLog.read().size to AppLog.size() }
                    }
                    Panel(Modifier.fillMaxWidth()) {
                        SheetRow(Icons.List, stringResource(R.string.dev_log), summary?.let { (count, bytes) ->
                            stringResource(if (count == 1) R.string.dev_summary_one else R.string.dev_summary, count, sizeText(bytes))
                        }) { log = true }
                    }
                    SectionTitle(stringResource(R.string.dev_kinds))
                    Panel(Modifier.fillMaxWidth()) {
                        Column {
                            Setting(Level.CRASH, R.string.dev_crash_hint)
                            Setting(Level.ERROR, R.string.dev_errors_hint)
                            Setting(Level.WARNING, R.string.dev_warnings_hint)
                            Setting(Level.INFO, R.string.dev_info_hint)
                        }
                    }
                    Text(stringResource(R.string.dev_privacy), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { settings.showDeveloper(false); close() }) {
                        Text(stringResource(R.string.dev_hide), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

@Composable
private fun Setting(level: Level, hint: Int) {
    var on by remember { mutableStateOf(AppLog.enabled(level)) }
    Toggle(stringResource(level.title), stringResource(hint), on) { on = it; AppLog.enable(level, it) }
}

@Composable
private fun LogScreen(back: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<Entry>?>(null) }
    LaunchedEffect(Unit) { entries = withContext(Dispatchers.IO) { AppLog.read() } }
    var confirm by remember { mutableStateOf(false) }
    var filter by rememberSaveable { mutableStateOf<Level?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    var open by remember { mutableStateOf<Entry?>(null) }
    val rows = entries.orEmpty()
    val shown by produceState(rows, rows, filter, query) {
        value = withContext(Dispatchers.Default) { rows.filter { it.matches(filter, query.trim()) } }
    }
    FilesTop(stringResource(R.string.dev_log), back) {
        IconAction(Icons.Share, stringResource(R.string.dev_share), enabled = rows.isNotEmpty()) {
            scope.launch {
                runCatching { share(context, rows) }.onFailure {
                    Toast.makeText(context, R.string.dev_failed, Toast.LENGTH_SHORT).show()
                }
            }
        }
        IconAction(Icons.Trash, stringResource(R.string.dev_clear), enabled = rows.isNotEmpty()) { confirm = true }
    }
    Column(Modifier.padding(horizontal = 16.dp).imePadding(), Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (choice in listOf(null, Level.ERROR, Level.WARNING)) {
                FilterChip(filter == choice, { filter = choice }, { Text(stringResource(choice?.title ?: R.string.dev_all)) })
            }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
            label = { Text(stringResource(R.string.dev_search)) })
        if (entries != null && shown.isEmpty()) Text(stringResource(R.string.dev_empty))
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown) { entry ->
                val expanded = open === entry
                Panel(Modifier.fillMaxWidth(), onClick = { open = if (expanded) null else entry }) {
                    Column(Modifier.padding(14.dp)) {
                        val color = when (entry.level) {
                            Level.ERROR, Level.CRASH -> MaterialTheme.colorScheme.error
                            Level.WARNING -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.primary
                        }
                        Text(stringResource(entry.level.title) + " · " + entry.topic, color = color, style = MaterialTheme.typography.labelLarge)
                        Text(entry.message)
                        Text(date(entry), style = MaterialTheme.typography.bodySmall)
                        if (expanded) {
                            if (entry.trace.isNotEmpty()) Text(entry.trace, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CasaDoc", line(entry)))
                            }) { Text(stringResource(R.string.dev_copy)) }
                        }
                    }
                }
            }
        }
    }
    if (confirm) ConfirmDialog(stringResource(R.string.dev_clear), stringResource(R.string.dev_confirm),
        stringResource(R.string.dev_clear), true, { confirm = false }) {
        confirm = false
        scope.launch {
            val cleared = withContext(Dispatchers.IO) { AppLog.clear() }
            if (!cleared) Toast.makeText(context, R.string.dev_clear_failed, Toast.LENGTH_SHORT).show()
            entries = withContext(Dispatchers.IO) { AppLog.read() }
            open = null
        }
    }
}

private fun date(entry: Entry) = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM).format(Date(entry.time))
private fun line(entry: Entry) = "${date(entry)} ${entry.level} ${entry.topic}: ${entry.message}\n${entry.trace}".trimEnd()

private suspend fun share(context: Context, rows: List<Entry>) {
    val uri = withContext(Dispatchers.IO) {
        val dir = (context.applicationContext as CasadocApp).shareFolder().also { it.mkdirs() }
        val file = File.createTempFile("CasaDoc-log-", ".txt", dir)
        file.bufferedWriter().use { out ->
            out.appendLine("CasaDoc ${BuildConfig.VERSION_NAME} · Android ${Build.VERSION.RELEASE} · ${Build.MODEL} · ${context.resources.configuration.locales[0].toLanguageTag()}")
            rows.forEach { out.appendLine(line(it)) }
        }
        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    }
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }, null))
}
