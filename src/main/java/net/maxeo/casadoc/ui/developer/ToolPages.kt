package net.maxeo.casadoc.ui.developer

import android.content.Context
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.developer.AppSpace
import net.maxeo.casadoc.developer.Codec
import net.maxeo.casadoc.developer.Codecs
import net.maxeo.casadoc.developer.SpacePart
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.format.CasadocCancelled
import net.maxeo.casadoc.format.CasadocInspector
import net.maxeo.casadoc.format.CasadocReport
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.SectionTitle
import net.maxeo.casadoc.ui.SettingsDivider
import net.maxeo.casadoc.ui.files.FilesTop
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.sizeText
import java.io.IOException

/** Una pagina con la testata e un elenco che può essere lungo, in mezzo allo schermo se è largo. */
@Composable
private fun Reserved.ListPage(title: Int, close: () -> Unit, copied: (() -> String)?, content: LazyListScope.() -> Unit) {
    BackHandler(onBack = close)
    val context = LocalContext.current
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column {
            FilesTop(stringResource(title), close, lines = 2) {
                if (copied != null) TextButton({ copy(context, copied()) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.dev_copy)) }
            }
            Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)), Alignment.TopCenter) {
                LazyColumn(Modifier.widthIn(max = 640.dp).fillMaxSize(), contentPadding = PaddingValues(16.dp, 4.dp, 16.dp, WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding() + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
            }
        }
    }
}

private fun LazyListScope.waiting() = item { Box(Modifier.fillMaxWidth().padding(32.dp), Alignment.Center) { CircularProgressIndicator() } }

@Composable
private fun Reserved.Detail(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

// ---------------------------------------------------------------- codec

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun Reserved.CodecsPage(close: () -> Unit) {
    val all by produceState<List<Codec>?>(null) { value = withContext(Dispatchers.IO) { Codecs.read() } }
    var video by rememberSaveable { mutableStateOf(true) }
    val shown = all.orEmpty().filter { it.video == video }
    ListPage(R.string.dev_codecs, close, if (shown.isEmpty()) null else ({ shown.joinToString("\n", transform = Codecs::line) })) {
        item {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(video, { video = true }, { Text(stringResource(R.string.common_video)) })
                FilterChip(!video, { video = false }, { Text(stringResource(R.string.common_audio)) })
            }
        }
        if (all == null) waiting()
        for (encoder in listOf(false, true)) {
            val group = shown.filter { it.encoder == encoder }
            if (group.isEmpty()) continue
            item { SectionTitle(stringResource(if (encoder) R.string.dev_encoders else R.string.dev_decoders), Modifier.padding(top = 8.dp), "${group.size}") }
            items(group) { CodecRow(it) }
        }
    }
}

@Composable
private fun Reserved.CodecRow(c: Codec) = Panel(Modifier.fillMaxWidth()) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.padding(horizontal = 16.dp, vertical = 10.dp)) {
        Text(c.name, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
        Detail("${c.mime} · " + stringResource(if (c.hardware) R.string.dev_hardware else R.string.dev_software_kind))
        for (s in c.sizes) Detail("${s.width} × ${s.height} · " + stringResource(R.string.dev_fps, s.fps))
        if (c.hdr.isNotEmpty()) Detail(c.hdr.joinToString(" · "))
        if (c.maxRate > 0) Detail("${Formats.number(c.maxRate.toLong())} Hz · " + stringResource(R.string.dev_channels, c.channels))
        Detail(stringResource(R.string.dev_instances, c.instances))
    }
}

// ---------------------------------------------------------------- esame di un casadoc

private sealed interface Inspected {
    data object Reading : Inspected
    data object Failed : Inspected
    class Done(val report: CasadocReport) : Inspected
}

@Composable
internal fun Reserved.InspectPage(close: () -> Unit) {
    val context = LocalContext.current
    var file by rememberSaveable { mutableStateOf<Uri?>(null) }
    val pick = rememberFilePicker(PickKind.FILES, multiple = false) { it.firstOrNull()?.let { uri -> file = uri } }
    val state by produceState<Inspected?>(null, file) {
        val uri = file ?: return@produceState
        value = Inspected.Reading
        value = withContext(Dispatchers.IO) { inspect(context, uri) { isActive } }
    }
    val report = (state as? Inspected.Done)?.report
    ListPage(R.string.dev_inspect, close, report?.let { { described(it) } }) {
        item {
            Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                Detail(stringResource(R.string.dev_inspect_about))
                Button(pick, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.dev_inspect_choose)) }
            }
        }
        when (state) {
            Inspected.Reading -> waiting()
            Inspected.Failed -> item { Text(stringResource(R.string.dev_inspect_failed), color = MaterialTheme.colorScheme.error) }
            else -> {}
        }
        if (report != null) report(this@InspectPage, report)
    }
}

private fun inspect(context: Context, uri: Uri, goOn: () -> Boolean): Inspected = try {
    Inspected.Done(CasadocInspector(goOn).inspect { context.contentResolver.openInputStream(uri)?.buffered(256 * 1024) ?: throw IOException("vuoto") })
} catch (e: IOException) {
    Inspected.Failed
} catch (e: SecurityException) {
    // il permesso di leggerlo non c'è più
    Inspected.Failed
} catch (e: CasadocCancelled) {
    Inspected.Reading
}

private fun LazyListScope.report(reserved: Reserved, r: CasadocReport) {
    item {
        Panel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().padding(16.dp), Arrangement.spacedBy(6.dp)) {
                Text(r.problem?.toString() ?: stringResource(R.string.dev_inspect_good), style = MaterialTheme.typography.titleMedium,
                    color = if (r.problem == null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                reserved.Detail(stringResource(R.string.dev_inspect_versions, r.container?.toString() ?: "–", r.version ?: "–"))
                if (r.parts.isNotEmpty()) reserved.Detail(stringResource(R.string.dev_inspect_size, sizeText(r.packed), sizeText(r.unpacked)))
                if (r.missing.isNotEmpty()) Text(stringResource(R.string.dev_inspect_missing, Formats.commas(r.missing)), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                r.digest?.let {
                    reserved.Detail(stringResource(if (r.verified) R.string.dev_inspect_verified else R.string.dev_inspect_unverified))
                    SelectionContainer { Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
                }
            }
        }
    }
    if (r.parts.isNotEmpty()) item { SectionTitle(stringResource(R.string.dev_inspect_parts), Modifier.padding(top = 8.dp), "${r.parts.size}") }
    items(r.parts) { p ->
        Panel(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { }.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Text(p.name, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                reserved.Detail(Formats.bytes(p.size))
                if (!p.known) Text(stringResource(R.string.dev_inspect_unknown), color = MaterialTheme.colorScheme.tertiary, style = MaterialTheme.typography.bodyMedium)
                if (!p.listed) Text(stringResource(R.string.dev_inspect_unlisted), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                Text("SHA-256 ${p.sha}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, fontFamily = FontFamily.Monospace)
            }
        }
    }
    r.manifest?.let { text ->
        item { SectionTitle(stringResource(R.string.dev_inspect_manifest), Modifier.padding(top = 8.dp)) }
        // a pezzi: un manifesto può avere migliaia di righe
        items(text.trimEnd().lines().chunked(60)) { lines ->
            SelectionContainer { Text(lines.joinToString("\n"), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace) }
        }
    }
}

// da incollare in una segnalazione: in inglese, come i dettagli tecnici
private fun described(r: CasadocReport) = buildString {
    appendLine("container ${r.container ?: "-"}, version ${r.version ?: "-"}, ${r.packed} B packed, ${r.unpacked} B unpacked")
    appendLine("digest ${r.digest ?: "-"}${if (r.verified) " (verified)" else ""}")
    if (r.missing.isNotEmpty()) appendLine("missing: ${r.missing.joinToString(", ")}")
    for (p in r.parts.take(500)) appendLine("${p.name} | ${p.size} | ${p.sha}${if (p.known) "" else " | unknown"}${if (p.listed) "" else " | unlisted"}")
    // gli appunti di Android non portano testi molto lunghi
    r.manifest?.let { append(it.take(100_000)) }
}

// ---------------------------------------------------------------- spazio

private fun SpacePart.label() = when (this) {
    SpacePart.DOCUMENTS -> R.string.common_documents
    SpacePart.PROJECTS -> R.string.dev_space_projects
    SpacePart.UNFINISHED -> R.string.dev_space_unfinished
    SpacePart.INDEX -> R.string.dev_space_index
    SpacePart.OCR -> R.string.dev_space_ocr
    SpacePart.THUMBNAILS -> R.string.dev_space_thumbnails
    SpacePart.TEMPORARY -> R.string.dev_space_temporary
    SpacePart.OTHER -> R.string.dev_space_other
}

@Composable
internal fun Reserved.SpacePage(model: AppViewModel, close: () -> Unit) {
    val app = model.app
    val scope = rememberCoroutineScope()
    val space = remember { AppSpace(app.dataDir, app.filesDir, app.cacheDir, app.noBackupFilesDir) }
    var round by remember { mutableIntStateOf(0) }
    var sizes by remember { mutableStateOf<Map<SpacePart, Long>?>(null) }
    LaunchedEffect(round) { sizes = withContext(Dispatchers.IO) { space.measure() } }
    ListPage(R.string.dev_space, close, null) {
        val all = sizes ?: return@ListPage waiting()
        item { SectionTitle(stringResource(R.string.dev_space_total), count = sizeText(all.values.sum())) }
        item {
            Panel(Modifier.fillMaxWidth()) {
                Column {
                    SpacePart.entries.forEachIndexed { i, part ->
                        if (i > 0) SettingsDivider()
                        val bytes = all.getValue(part)
                        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).semantics(mergeDescendants = true) { }) {
                                Text(stringResource(part.label()), style = MaterialTheme.typography.bodyLarge)
                                Detail(sizeText(bytes))
                            }
                            if (part.renewable) TextButton({
                                scope.launch {
                                    withContext(Dispatchers.IO) { space.empty(part) }
                                    round++
                                }
                            }, Modifier.heightIn(min = 48.dp), enabled = bytes > 0) { Text(stringResource(R.string.dev_clear)) }
                        }
                    }
                }
            }
        }
        item { Detail(stringResource(R.string.dev_space_note)) }
    }
}
