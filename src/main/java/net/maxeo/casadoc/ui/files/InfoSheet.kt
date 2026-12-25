package net.maxeo.casadoc.ui.files

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.media.MediaMetadataRetriever
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.files.Digests
import net.maxeo.casadoc.files.FileSearch
import net.maxeo.casadoc.files.FileTree
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.files.TreeSize
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.clock
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.sizeText
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

fun copyText(context: Context, text: String) = context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Casadoc", text))

/** Le informazioni di un file, di una cartella o di più cose insieme; ogni riga si tocca per copiarla. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InfoSheet(files: List<File>,say: (UiText) -> Unit, onDismiss: () -> Unit) {
    val one = files.singleOrNull()
    val basic by produceState(emptyList<Pair<String, String>>(), files) { value = withContext(Dispatchers.IO) { if (one != null) basics(one) else emptyList() } }
    val details by produceState(emptyList<Pair<String, String>>(), files) { value = withContext(Dispatchers.IO) { if (one != null && one.isFile) media(one) else emptyList() } }
    // il contenuto di una cartella grande si conta man mano
    val content by produceState<TreeSize?>(null, files) {
        if (one?.isFile == true) return@produceState
        value = withContext(Dispatchers.IO) {
            files.map { f -> FileTree.measure(f) { ensureActive() }.let { if (one == null && f.isDirectory) it.copy(folders = it.folders + 1) else it } }.reduce(TreeSize::plus)
        }
    }
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.common_info), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            if (one == null) InfoLine(stringResource(R.string.document_chosen), elements(files.size), say)
            for ((label, text) in basic) InfoLine(label, text, say)
            if (one?.isFile != true) content.let { c ->
                InfoLine(stringResource(R.string.files_content), if (c == null) stringResource(R.string.common_counting) else stringResource(R.string.files_count_and_size, pluralStringResource(R.plurals.files_plain_count, c.files, c.files), pluralStringResource(R.plurals.library_folders_count, c.folders, c.folders)), say)
                InfoLine(stringResource(R.string.common_size), if (c == null) "…" else exactSize(c.bytes), say)
            }
            for ((label, text) in details) InfoLine(label, text, say)
            if (one?.isFile == true) Hashes(one, say)
        }
    }
}

@Composable
internal fun InfoLine(label: String, text: String,say: (UiText) -> Unit) {
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.common_copy), role = Role.Button) {
        copyText(context, text)
        say(UiText(R.string.common_copied))
    }.heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 7.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Hashes(file: File,say: (UiText) -> Unit) {
    var wanted by remember(file) { mutableStateOf(false) }
    var fraction by remember(file) { mutableStateOf(0f) }
    var result by remember(file) { mutableStateOf<Digests?>(null) }
    val done = result
    when {
        done != null -> {
            InfoLine("MD5", done.md5, say)
            InfoLine("SHA-256", done.sha256, say)
        }
        !wanted -> OutlinedButton({ wanted = true }, Modifier.padding(horizontal = 24.dp, vertical = 10.dp)) { Text(stringResource(R.string.files_compute_hashes)) }
        else -> {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.files_computing_hashes), style = MaterialTheme.typography.bodyLarge)
                LinearProgressIndicator({ fraction }, Modifier.fillMaxWidth())
            }
            LaunchedEffect(file) {
                try {
                    result = withContext(Dispatchers.IO) {
                        FileSearch.digests(file, Progress { d, total, _ ->
                            ensureActive()
                            fraction = if (total > 0) d.toFloat() / total else 0f
                        })
                    }
                } catch (e: IOException) {
                    wanted = false
                    say(UiText(R.string.files_file_unreadable))
                }
            }
        }
    }
}

internal fun momentText(millis: Long): String = Formats.longMoment(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDateTime())

internal fun exactSize(bytes: Long) = if (bytes < 1000) sizeText(bytes) else "${sizeText(bytes)} (${Formats.bytes(bytes)})"

private fun basics(f: File): List<Pair<String, String>> = buildList {
    add(tr(R.string.common_name) to f.name)
    val folder = f.isDirectory
    val extension = FileTypes.extensionOf(f.name)
    add(tr(R.string.common_type) to if (folder) tr(R.string.common_folder) else listOfNotNull(Category.of(f.name)?.let { kindLabel(it) } ?: tr(R.string.common_file), FileTypes.mimeOf(f.name) ?: extension.takeIf { it.isNotEmpty() }?.let { ".$it" }).joinToString(" · "))
    add(tr(R.string.common_path) to f.path)
    if (!folder) add(tr(R.string.common_size) to exactSize(f.length()))
    add(tr(R.string.files_modified) to momentText(f.lastModified()))
    val created = runCatching { Files.readAttributes(f.toPath(), BasicFileAttributes::class.java).creationTime().toMillis() }.getOrDefault(0)
    // dove la data di creazione non c'è Android ridà quella di modifica
    if (created > 0 && created / 60_000 != f.lastModified() / 60_000) add(tr(R.string.common_created) to momentText(created))
}

internal fun kindLabel(c: Category) = when (c) {
    Category.PHOTOS -> tr(R.string.common_photo)
    Category.VIDEOS -> tr(R.string.common_video)
    Category.AUDIO -> tr(R.string.common_audio)
    Category.DOCUMENTS -> tr(R.string.viewer_document)
    Category.ARCHIVES -> tr(R.string.archive_default_name)
    Category.APPS -> tr(R.string.common_one_app)
}

internal fun media(f: File): List<Pair<String, String>> = when (Category.of(f.name)) {
    Category.PHOTOS -> photo(f)
    Category.VIDEOS, Category.AUDIO -> recording(f)
    else -> emptyList()
}

private fun photo(f: File): List<Pair<String, String>> = buildList {
    val exif = runCatching { ExifInterface(f) }.getOrNull()
    val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { runCatching { BitmapFactory.decodeFile(f.path, it) } }
    if (size.outWidth > 0) {
        val turned = exif?.getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) in 5..8
        val (w, h) = if (turned) size.outHeight to size.outWidth else size.outWidth to size.outHeight
        add(tr(R.string.files_resolution) to if (w.toLong() * h >= 100_000) tr(R.string.files_megapixels, "$w × $h", Formats.number(w.toLong() * h / 1e6, 1)) else "$w × $h")
    }
    if (exif == null) return@buildList
    fun tag(name: String) = exif.getAttribute(name)?.trim()?.takeIf { it.isNotEmpty() }
    tag(ExifInterface.TAG_DATETIME_ORIGINAL)?.let { t ->
        add(tr(R.string.files_taken_on) to (runCatching { Formats.longMoment(LocalDateTime.parse(t, DateTimeFormatter.ofPattern("yyyy:MM:dd HH:mm:ss"))) }.getOrNull() ?: t))
    }
    listOfNotNull(tag(ExifInterface.TAG_MAKE), tag(ExifInterface.TAG_MODEL)).let { (it.lastOrNull()?.takeIf { m -> it.size == 2 && m.startsWith(it[0], ignoreCase = true) } ?: it.joinToString(" ")).takeIf { t -> t.isNotEmpty() } }?.let { add(tr(R.string.files_camera) to it) }
    val time = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
    val aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
    val focal = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
    fun number(x: Double) = if (x == Math.rint(x)) Formats.number(x, 0) else Formats.number(x, 1)
    listOfNotNull(
        if (time <= 0) null else if (time < 0.5) "1/${Math.round(1 / time)} s" else "${number(time)} s",
        if (aperture > 0) "f/${number(aperture)}" else null,
        tag(ExifInterface.TAG_ISO_SPEED_RATINGS)?.let { "ISO $it" },
        if (focal > 0) "${number(focal)} mm" else null,
    ).takeIf { it.isNotEmpty() }?.let { add(tr(R.string.files_exposure) to it.joinToString(" · ")) }
    val place = FloatArray(2)
    @Suppress("DEPRECATION")
    if (exif.getLatLong(place)) add(tr(R.string.files_place) to "%.5f, %.5f".format(Locale.US, place[0], place[1]))
}

private fun recording(f: File): List<Pair<String, String>> = buildList {
    val reader = MediaMetadataRetriever()
    try {
        reader.setDataSource(f.path)
        fun tag(key: Int) = reader.extractMetadata(key)?.trim()?.takeIf { it.isNotEmpty() }
        tag(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.let { add(tr(R.string.files_duration) to clock(it / 1000.0)) }
        val w = tag(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
        val h = tag(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
        val turned = tag(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) in setOf("90", "270")
        if (w != null && h != null) add(tr(R.string.files_resolution) to if (turned) "$h × $w" else "$w × $h")
        tag(MediaMetadataRetriever.METADATA_KEY_TITLE)?.let { add(tr(R.string.common_title) to it) }
        tag(MediaMetadataRetriever.METADATA_KEY_ARTIST)?.let { add(tr(R.string.files_artist) to it) }
        tag(MediaMetadataRetriever.METADATA_KEY_ALBUM)?.let { add(tr(R.string.files_album) to it) }
        tag(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toLongOrNull()?.let { add(tr(R.string.files_bitrate) to "${it / 1000} kbit/s") }
    } catch (e: Exception) {
        // un file rovinato: restano le informazioni di base
    } finally {
        reader.release()
    }
}
