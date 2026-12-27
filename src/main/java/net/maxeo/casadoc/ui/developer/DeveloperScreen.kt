package net.maxeo.casadoc.ui.developer

import android.app.ActivityManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.webkit.WebView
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppSettings
import net.maxeo.casadoc.AppViewModel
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

/** Quello che succede toccando la versione in fondo alle impostazioni: al settimo tocco si sbloccano le opzioni sviluppatore. */
@Composable
internal fun developerTaps(settings: AppSettings): () -> Unit {
    val context = LocalContext.current
    val taps = remember { Taps() }
    var toast by remember { mutableStateOf<Toast?>(null) }
    fun tell(message: String) {
        toast?.cancel()
        toast = Toast.makeText(context, message, Toast.LENGTH_SHORT).also { it.show() }
    }
    return {
        if (settings.developer) tell(context.getString(R.string.dev_already))
        else when (val left = taps.remaining(SystemClock.elapsedRealtime())) {
            0 -> {
                settings.showDeveloper(true)
                tell(context.getString(R.string.dev_active))
            }
            1 -> tell(context.getString(R.string.dev_one))
            2, 3 -> tell(context.getString(R.string.dev_remaining, left))
        }
    }
}

private val Level.title get() = when (this) {
    Level.CRASH -> R.string.dev_crash
    Level.ERROR -> R.string.dev_errors
    Level.WARNING -> R.string.dev_warnings
    Level.INFO -> R.string.dev_info
}

/** Le opzioni per chi sviluppa: gli strumenti, che cosa registrare e i dettagli tecnici. Il registro si legge da «Problemi e registro». [flash] è la voce raggiunta dalla ricerca. */
@Composable
internal fun DeveloperScreen(model: AppViewModel, flash: DeveloperItem?, onFlashed: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val settings = model.app.settings
    val context = LocalContext.current
    var page by rememberSaveable { mutableStateOf<DeveloperItem?>(null) }
    page?.let { return ToolPage(it, model) { page = null } }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.navigationBarsPadding()) {
            FilesTop(stringResource(R.string.dev_options), close)
            PageColumn {
                ToolGroups(model, flash, onFlashed) { page = it }
                SectionTitle(stringResource(R.string.dev_kinds), Modifier.padding(top = 8.dp))
                if (!AppLog.kept()) Text(stringResource(R.string.dev_log_off), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Panel(Modifier.fillMaxWidth()) {
                    Column {
                        Setting(Level.CRASH, R.string.dev_crash_hint)
                        Setting(Level.ERROR, R.string.dev_errors_hint)
                        Setting(Level.WARNING, R.string.dev_warnings_hint)
                        Setting(Level.INFO, R.string.dev_info_hint)
                    }
                }
                val details = remember { techDetails(context) }
                SectionTitle(stringResource(R.string.dev_details), Modifier.padding(top = 8.dp))
                Panel(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(details, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
                        TextButton(onClick = {
                            copy(context, details)
                        }) { Text(stringResource(R.string.dev_copy)) }
                    }
                }
                TextButton(onClick = { settings.showDeveloper(false); close() }) {
                    Text(stringResource(R.string.dev_hide), color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

internal fun copy(context: Context, text: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("CasaDoc", text))
    // da Android 13 lo dice il sistema
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, R.string.dev_copied, Toast.LENGTH_SHORT).show()
}

@Composable
private fun Setting(level: Level, hint: Int) {
    var on by remember { mutableStateOf(AppLog.wanted(level)) }
    Toggle(stringResource(level.title), stringResource(hint), on) { on = it; AppLog.enable(level, it) }
}

/**
 * Quello che serve a chi sviluppa per capire su che cosa gira l'app. Niente della persona: dei permessi solo i nomi di quelli concessi, della
 * memoria solo quanta ne usa l'app.
 */
internal fun techDetails(context: Context): String = buildString {
    appendLine("CasaDoc ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${BuildConfig.BUILD_TYPE}")
    appendLine("Device: ${deviceModel()}")
    appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
    appendLine("WebView: ${runCatching { WebView.getCurrentWebViewPackage()?.versionName }.getOrNull() ?: "-"}")
    appendLine("Language: ${context.resources.configuration.locales[0].toLanguageTag()}")
    val runtime = Runtime.getRuntime()
    val mb = 1024 * 1024
    val heap = context.getSystemService(ActivityManager::class.java).memoryClass
    appendLine("Memory: ${(runtime.totalMemory() - runtime.freeMemory()) / mb} MB used, ${runtime.maxMemory() / mb} MB max, class $heap MB")
    @Suppress("DEPRECATION")
    val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
    val names = info.requestedPermissions.orEmpty()
    val flags = info.requestedPermissionsFlags ?: IntArray(0)
    val granted = names.filterIndexed { i, _ -> i < flags.size && flags[i] and PackageInfo.REQUESTED_PERMISSION_GRANTED != 0 }
    append("Permissions: ${granted.joinToString(", ") { it.removePrefix("android.permission.") }.ifEmpty { "-" }}")
}

@Composable
internal fun LogScreen(back: () -> Unit) {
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
