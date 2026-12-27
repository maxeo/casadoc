package net.maxeo.casadoc.ui.files

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.convert.ConvertGroups
import net.maxeo.casadoc.convert.ConvertOptions
import net.maxeo.casadoc.convert.ConvertRun
import net.maxeo.casadoc.convert.Converted
import net.maxeo.casadoc.convert.Converters
import net.maxeo.casadoc.convert.Losses
import net.maxeo.casadoc.convert.Target
import net.maxeo.casadoc.convert.TimeText
import net.maxeo.casadoc.files.Category
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.ui.Banner
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.IconTile
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.Note
import net.maxeo.casadoc.ui.Panel
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.sizeText
import java.io.File
import net.maxeo.casadoc.ui.guides.HowToButton

private val PHOTOS = setOf(Target.JPEG, Target.PNG, Target.WEBP, Target.AVIF)
private val SOUNDS = setOf(Target.MP3, Target.M4A, Target.OPUS)
private val TIMED = SOUNDS + setOf(Target.FLAC, Target.WAV, Target.MP4, Target.GIF)

/** La voce «Converti» dei menu, se c'è un formato che va bene per tutti i [files]. */
fun convertActions(model: AppViewModel, files: List<File>, onChosen: () -> Unit = {}): List<MenuAction> =
    if (Converters.targets(model.app, files).isEmpty()) emptyList() else listOf(MenuAction(Icons.Convert, tr(R.string.convert_action)) {
        onChosen()
        model.converting.start(files)
    })

/** «Converti»: il formato fra quelli possibili, le poche scelte che servono, e alla fine quello che ne è uscito; [reveal] porta dove sta un file. */
@Composable
fun ConvertScreen(model: AppViewModel, phone: FilesViewModel, reveal: (File) -> Unit) {
    val making = model.converting
    val files = making.files ?: return
    val results = making.results
    LightSystemIcons(false)
    TopBackHandler(model) { making.close() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 16.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_close)) { making.close() }
                Text(stringResource(R.string.convert_action), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                HowToButton(model, "convert")
            }
            if (results != null) Results(model, phone, results, reveal) else Choices(model, files)
        }
    }
    making.locked?.let { l -> PasswordDialog(l.file.name, l.wrong, stringResource(R.string.convert_action), { making.unlock(null) }) { making.unlock(it) } }
}

@Composable
private fun Choices(model: AppViewModel, files: List<File>) {
    val making = model.converting
    val context = LocalContext.current
    // la prima volta si guarda che codificatori ha il telefono
    val targets by produceState<List<Target>?>(null, files) { value = withContext(Dispatchers.IO) { Converters.targets(context, files) } }
    var target by rememberSaveable { mutableStateOf<Target?>(null) }
    var quality by rememberSaveable { mutableStateOf(85) }
    var longest by rememberSaveable { mutableStateOf(0) }
    var details by rememberSaveable { mutableStateOf(false) }
    var from by rememberSaveable { mutableStateOf("") }
    var to by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(targets) { targets?.let { if (target !in it) target = it.singleOrNull() } }
    val extensions = files.map { it.extension.lowercase() }.distinct()
    val start = TimeText.parse(from)
    val end = TimeText.parse(to)
    val timed = target in TIMED && files.size == 1
    val photos = extensions.all { FileTypes.of("a.$it")?.kind == FileKind.PHOTO }
    // le foto vanno in un PDF solo, con ordine, ritaglio e foglio; un TIFF ha dentro più pagine, e quelle le sa solo il convertitore
    val album = target == Target.PDF && photos && extensions.none { it == "tif" || it == "tiff" }
    val ready = !timed || start != null && end != null && (end == 0L || end > start)
    fun go() {
        val t = target ?: return
        if (album) return model.photosToPdf(files)
        making.convert(t, ConvertOptions(quality, longest, if (timed) start!! else 0, if (timed) end!! else 0, null, details))
    }
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { go() }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(14.dp)) {
            Chosen(files)
            val shown = targets
            if (shown != null && shown.isEmpty()) {
                val groups = remember(files) { ConvertGroups.of(files) }
                if (groups.size < 2) Note(stringResource(R.string.convert_impossible))
                else {
                    Banner(Icons.Info, stringResource(R.string.convert_no_common))
                    FlowRow(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(8.dp)) {
                        for (g in groups) OutlinedButton({ making.start(g) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.convert_group, nameOf(g, groups), g.size)) }
                    }
                }
            }
            if (!shown.isNullOrEmpty()) {
                Chips(R.string.convert_to, shown.map { it to labelOf(it) }, target) {
                    if (it != target) longest = 0
                    target = it
                }
                target?.let { t ->
                    if (t == Target.JPEG || t == Target.WEBP || t == Target.AVIF || t in SOUNDS || t == Target.PDF && photos && !album) Chips(R.string.convert_quality,
                        listOf(60 to stringResource(R.string.convert_quality_light), 85 to stringResource(R.string.convert_quality_good), 95 to stringResource(R.string.convert_quality_best)), quality) { quality = it }
                    sidesOf(t, photos, extensions == listOf("pdf"))?.let { sides ->
                        Chips(R.string.convert_side, sides.map { it to if (it == 0) stringResource(R.string.convert_side_same) else stringResource(R.string.convert_side_pixels, it) }, longest) { longest = it }
                    }
                    if (t in PHOTOS && photos) Row(Modifier.fillMaxWidth().toggleable(details, role = Role.Checkbox) { details = it }.heightIn(min = 56.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                        Checkbox(details, null)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.convert_details), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.convert_details_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (timed) Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Moment(R.string.convert_start, from, start == null, Modifier.weight(1f)) { from = it }
                        Moment(R.string.convert_end, to, end == null || start != null && end != 0L && end <= start, Modifier.weight(1f)) { to = it }
                    }
                    val lost = extensions.flatMap { Losses.of(it, t) }.distinct()
                    if (lost.isNotEmpty() && !album) Banner(Icons.Info, lost.map { stringResource(it) }.joinToString("\n"))
                    Text(stringResource(if (album) R.string.convert_photos_to_pdf else whereOf(model, files)), Modifier.padding(horizontal = 4.dp), MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Bottom {
            val job by model.app.files.state.collectAsState()
            val running = job
            if (making.running && running != null) JobCard(running, model.app.files::cancel, Modifier)
            else Button({ if (!album && askNotifications(context)) notifications.launch(Manifest.permission.POST_NOTIFICATIONS) else go() }, Modifier.fillMaxWidth().padding(16.dp, 10.dp).heightIn(min = 52.dp),
                enabled = target != null && ready && !making.running) { Text(stringResource(if (album) R.string.edit_photo_pdf else R.string.convert_action), style = MaterialTheme.typography.titleMedium) }
        }
    }
}

@Composable
private fun Bottom(content: @Composable () -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) { Box(Modifier.fillMaxWidth().navigationBarsPadding().imePadding()) { content() } }

@Composable
private fun Chosen(files: List<File>) = Panel(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        val category = Category.of(files[0].name)
        val (container, content) = colorsOf(category)
        IconTile(iconOf(category), container, content)
        Column(Modifier.weight(1f)) {
            Text(files.singleOrNull()?.name ?: pluralStringResource(R.plurals.convert_files, files.size, files.size), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            Text(sizeText(files.sumOf { it.length() }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun <T> Chips(title: Int, choices: List<Pair<T, String>>, chosen: T?, onChoose: (T) -> Unit) = Column(Modifier.padding(horizontal = 4.dp), Arrangement.spacedBy(4.dp)) {
    Text(stringResource(title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { for ((value, label) in choices) FilterChip(value == chosen, { onChoose(value) }, { Text(label) }, Modifier.heightIn(min = 40.dp)) }
}

@Composable
private fun Moment(label: Int, value: String, wrong: Boolean, modifier: Modifier, onChange: (String) -> Unit) = OutlinedTextField(value, { if (it.length <= 12) onChange(it) }, modifier, label = { Text(stringResource(label)) },
    placeholder = { Text(stringResource(R.string.convert_moment_hint)) }, isError = wrong, singleLine = true, shape = MaterialTheme.shapes.small, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii))

/** Come si chiama un gruppo di [ConvertGroups]: il genere, o l'estensione se sono tutti dello stesso. */
@Composable
private fun nameOf(group: List<File>, all: List<List<File>>): String {
    val category = Category.of(group[0].name)
    return if (all.count { Category.of(it[0].name) == category } > 1) group[0].extension.uppercase()
    else stringResource(category?.label ?: R.string.common_more)
}

private fun labelOf(t: Target) = when (t) {
    Target.MARKDOWN -> "Markdown"
    Target.WEBP -> "WebP"
    Target.OPUS -> "Opus"
    Target.SEVEN_ZIP -> "7z"
    else -> t.name
}

/** I lati fra cui scegliere, 0 per quello che c'è; null dove non ha senso. */
private fun sidesOf(t: Target, photos: Boolean, pdf: Boolean): List<Int>? = when {
    photos && t in PHOTOS -> listOf(0, 4000, 2000, 1000)
    pdf && t == Target.PNG -> listOf(1000, 2000, 3500)
    t == Target.MP4 -> listOf(0, 1920, 1280, 854)
    t == Target.GIF -> listOf(320, 480, 640)
    else -> null
}

private fun whereOf(model: AppViewModel, files: List<File>) = when {
    files.all { model.app.library.idOf(it) != null } || files.any { ConvertRun.passing(model.app.cacheDir, it) } -> R.string.convert_where_documents
    else -> R.string.convert_where_beside
}

/** La cartella di [file] come si legge: «Documenti/Ricette», «Download/Foto». */
private fun placeOf(model: AppViewModel, phone: FilesViewModel, file: File): String {
    val library = model.app.library
    return library.idOf(file)?.let { model.folders.path(library.folderOf(it), tr(R.string.common_documents)) } ?: phone.pathText(file)
}

@Composable
private fun Results(model: AppViewModel, phone: FilesViewModel, results: List<Converted>, reveal: (File) -> Unit) = Column(Modifier.fillMaxSize()) {
    Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp), Arrangement.spacedBy(10.dp)) {
        for (r in results) Panel(Modifier.fillMaxWidth()) { Result(model, phone, r, reveal) }
    }
    Bottom {
        Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            TextButton(model.converting::again, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(stringResource(R.string.convert_again)) }
            Button({ model.convertDone(results) }, Modifier.weight(1f).heightIn(min = 52.dp)) { Text(stringResource(R.string.common_done)) }
        }
    }
}

@Composable
private fun Result(model: AppViewModel, phone: FilesViewModel, r: Converted, reveal: (File) -> Unit) = Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 6.dp), Arrangement.spacedBy(8.dp)) {
    val made = r.files
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (made.isEmpty()) Icons.Warning else Icons.Done, null, Modifier.size(24.dp), if (made.isEmpty()) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
        Column(Modifier.weight(1f)) {
            Text(made.singleOrNull()?.name ?: r.source.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.MiddleEllipsis)
            Text(if (made.isEmpty()) r.problem.toString() else (if (made.size > 1) pluralStringResource(R.plurals.convert_files, made.size, made.size) + " · " else "") + sizeText(made.sumOf { it.length() }),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (made.isNotEmpty()) Text(stringResource(R.string.convert_place, placeOf(model, phone, made[0])), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    for (n in r.notes) Text(n.toString(), style = MaterialTheme.typography.bodyMedium)
    if (made.isNotEmpty()) FlowRow(Modifier.align(Alignment.End), Arrangement.End) {
        TextButton({ reveal(made[0]) }) { Text(stringResource(R.string.convert_reveal)) }
        TextButton({ model.shareFiles(made) }) { Text(stringResource(R.string.common_share)) }
        TextButton({
            model.converting.close()
            val id = model.app.library.idOf(made[0])
            if (id != null) model.openEntry(id) else model.openFile(made[0], made)
        }) { Text(stringResource(R.string.common_open)) }
    }
}
