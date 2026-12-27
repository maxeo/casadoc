package net.maxeo.casadoc.ui.studio

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LocalRaised
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.ui.files.PickRequest
import net.maxeo.casadoc.ui.files.rememberFilePicker
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.rememberPicture
import net.maxeo.casadoc.video.CopyName
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File

internal val EditorIcon = net.maxeo.casadoc.ui.Icons.stroke("Editor", "M4 5h16v10H4zM4 19h3M10 19h10M9 8v4l3.500-2z")

/** L'elenco dei progetti e l'editor, sopra le altre schermate; dopo una chiusura di Android si riapre il progetto che c'era. */
@Composable
fun StudioScreens(model: AppViewModel) {
    LaunchedEffect(Unit) { model.videoEditor.restore() }
    if (model.videoEditor.listOpen) ProjectsScreen(model)
    if (model.studio.open != null) VideoEditorScreen(model)
    ProjectImportSheets(model)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectsScreen(model: AppViewModel) {
    val editor = model.videoEditor
    val studio = model.studio
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var projects by remember { mutableStateOf<List<VideoProject>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    // si rilegge anche tornando dall'editor
    LaunchedEffect(revision, studio.open, studio.camera) { if (studio.open == null && studio.camera == null) projects = withContext(Dispatchers.IO) { studio.projects.list() } }
    var creating by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<VideoProject?>(null) }
    var deleting by remember { mutableStateOf<VideoProject?>(null) }
    var exporting by remember { mutableStateOf<Pair<VideoProject, ExportPlan?>?>(null) }
    val sources = remember { Sources(context.applicationContext) }
    val rows = rememberLazyListState()
    fun export(p: VideoProject) {
        scope.launch {
            val missing = withContext(Dispatchers.IO) { p.files.filterTo(HashSet()) { !it.isFile } }
            if (Edits.firstMissing(p, missing) != null) return@launch model.say(UiText(R.string.studio_missing_export))
            exporting = p to withContext(Dispatchers.IO) { ExportPlan.of(p, sources::info, false) }
        }
    }
    fun duplicate(p: VideoProject) {
        scope.launch {
            projects = editor.writing {
                val names = CopyName({ tr(R.string.studio_copy_name, it) }, { name, n -> tr(R.string.studio_copy_name_number, name, n) })
                studio.projects.load(p.id)?.let { studio.projects.save(it.copy(id = VideoProjects.newId(), name = names.of(it.name, studio.projects.list().map(VideoProject::name)))) }
                studio.projects.list()
            } ?: return@launch
            // la copia è la più recente: sta in cima
            rows.scrollToItem(0)
        }
    }
    val raised = LocalRaised.current
    val density = LocalDensity.current
    DisposableEffect(Unit) {
        val before = raised.value
        onDispose { raised.value = before }
    }
    BackHandler(studio.open == null) { editor.listOpen = false }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val files = result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }?.let(PickFiles::read).orEmpty().mapNotNull { it.path?.let(::File) }
        if (files.isEmpty()) return@rememberLauncherForActivityResult
        editor.create(files.first().nameWithoutExtension, files) { sources.length(it) }
    }
    val importer = rememberFilePicker(PickKind.VIDEO_PROJECTS, multiple = false) { uris -> uris.firstOrNull()?.let(model.projectImporting::pick) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_back)) { editor.listOpen = false }
                Text(stringResource(R.string.studio_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Button({ creating = true }, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.studio_new))
                }
            }
            val list = projects
            if (list != null && list.isEmpty()) Text(stringResource(R.string.studio_projects_empty), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), rows, contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list.orEmpty(), key = { it.id }) { p -> ProjectRow(p, { studio.open = p.id }, { renaming = p }, { export(p) }, { duplicate(p) }, { deleting = p }) }
            }
            // l'esportazione in corso, da seguire e fermare anche da qui
            val job by model.app.files.state.collectAsState()
            if (studio.open == null) Box(Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }) { job?.let { JobCard(it, model.app.files::cancel, Modifier) } }
        }
    }
    if (creating) ModalBottomSheet({ creating = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.studio_new_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            SheetRow(Icons.Film, stringResource(R.string.studio_from_phone), stringResource(R.string.studio_from_phone_detail)) {
                creating = false
                picker.launch(PickRequest(PickKind.MEDIA, true, 50, Tool.EDITOR).into(Intent(context, FilePickerActivity::class.java)))
            }
            SheetRow(Icons.Photo, stringResource(R.string.studio_record_now), stringResource(R.string.studio_record_detail)) {
                creating = false
                // la fotocamera crea il progetto quando c'è la prima ripresa
                studio.camera = net.maxeo.casadoc.CameraTarget.Project(null)
            }
            SheetRow(Icons.Open, stringResource(R.string.projectimport_pick), stringResource(R.string.projectimport_pick_detail)) {
                creating = false
                importer()
            }
        }
    }
    exporting?.let { (p, plan) ->
        val close = { exporting = null }
        ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) { ExportSheet(p, false, editor, sources, close, plan) }
        }
    }
    renaming?.let { p ->
        NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), p.name, stringResource(R.string.common_rename), { renaming = null }) { name ->
            scope.launch {
                editor.writing { studio.projects.load(p.id)?.let { studio.projects.save(it.copy(name = name)) } }
                revision++
            }
        }
    }
    deleting?.let { p ->
        ConfirmDialog(stringResource(R.string.studio_delete_title), stringResource(R.string.studio_delete_text, p.name), stringResource(R.string.common_delete), true, { deleting = null }) {
            scope.launch {
                withContext(Dispatchers.IO) { studio.projects.delete(p.id) }
                revision++
            }
        }
    }
}

@Composable
private fun ProjectRow(p: VideoProject, open: () -> Unit, rename: () -> Unit, export: () -> Unit, duplicate: () -> Unit, delete: () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.clickable(role = Role.Button, onClick = open).heightIn(min = 72.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            val first = p.clips.firstOrNull()
            Box(Modifier.size(72.dp, 48.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                if (first != null) {
                    val picture by rememberPicture(first.file, 160, video = !first.still)
                    picture?.bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) } ?: Icon(Icons.Film, null)
                } else Icon(Icons.Film, null)
            }
            Column(Modifier.weight(1f)) {
                Text(p.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(clock(p.length) + " · " + relativeDay(p.changed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OverflowMenu(stringResource(R.string.common_more_for, p.name), listOfNotNull(
                MenuAction(Icons.Open, stringResource(R.string.common_open), run = open),
                MenuAction(Icons.Edit, stringResource(R.string.common_rename), run = rename),
                MenuAction(Icons.Save, stringResource(R.string.studio_export_menu), run = export).takeIf { p.clips.isNotEmpty() },
                MenuAction(Icons.Copy, stringResource(R.string.studio_duplicate), run = duplicate),
                MenuAction(Icons.Trash, stringResource(R.string.common_delete), true, delete),
            ))
        }
    }
