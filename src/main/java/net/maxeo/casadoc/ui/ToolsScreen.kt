package net.maxeo.casadoc.ui

import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.books.Books
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.PagesStart
import net.maxeo.casadoc.PdfPlace
import net.maxeo.casadoc.PdfTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.Tool.*
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.edit.NewFile
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.edit.PagesGoal
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.ui.edit.baseName
import net.maxeo.casadoc.ui.files.*
import net.maxeo.casadoc.ui.guides.GuidesCard
import net.maxeo.casadoc.ui.guides.howTo
import java.io.File

@Composable
internal fun ToolsScreen(model: AppViewModel, files: FilesViewModel, phone: (Place) -> Unit) {
    val app = model.app
    val scope = model.viewModelScope
    val used = model.tools::used
    var pending by rememberSaveable { mutableStateOf<Tool?>(null) }
    val microphone = rememberMicrophone(model) { reserved ->
        scope.launch {
            if (!model.closed(model.folder) || model.lock.ask()) {
                if (app.recordings.state.value == null) used(RECORD)
                model.create(NewFile.RECORDING, baseName(NewFile.RECORDING), reserved = reserved)
            }
        }
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val tool = pending
        pending = null
        val uris = result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }?.let(PickFiles::read).orEmpty()
        if (tool == null || uris.isEmpty()) return@rememberLauncherForActivityResult
        val chosen = uris.mapNotNull { it.path?.let(::File) }
        val file = chosen.firstOrNull() ?: return@rememberLauncherForActivityResult
        scope.launch {
            if (tool == FILL && model.closed(null) && !model.lock.ask()) return@launch
            val volume = files.volumeOf(file)
            val place = PdfPlace.Folder(NewPlace.Phone(file.parentFile!!, volume))
            when (tool) {
                CONVERT -> model.converting.start(chosen)
                MERGE -> model.pdfTools.startMerge(chosen, place)
                SPLIT, COMPRESS, PASSWORD -> model.pdfTools.start(file, place, file.name, when (tool) {
                    SPLIT -> PdfTool.SPLIT
                    COMPRESS -> PdfTool.COMPRESS
                    else -> PdfTool.LOCK
                })
                RETOUCH, TRIM -> model.retouching.open(RetouchTarget(file, model.itemOf(file), null, volume),
                    if (tool == TRIM) FileKind.VIDEO else FileKind.PHOTO)
                FILL, OCR, READ, EXPORT -> {
                    model.toolViewer = tool to file
                }
                else -> return@launch
            }
            used(tool)
        }
    }
    fun start(tool: Tool) {
        when (tool) {
            BACKUP -> model.backups.show { used(tool) }
            SCAN, PHOTO_PDF -> scope.launch {
                if (!model.closed(model.folder) || model.lock.ask()) {
                    model.photoPdf.start(PagesGoal.New(NewPlace.Documents(model.folder)), if (tool == SCAN) PagesStart.SCANNER else PagesStart.GALLERY)
                    used(tool)
                }
            }
            RECORD -> microphone()
            READ_CODE, CREATE_CODE -> {
                model.codes.show(tool)
                used(tool)
            }
            EDITOR -> {
                model.videoEditor.listOpen = true
                used(tool)
            }
            SOUNDS -> {
                model.soundEditor.listOpen = true
                used(tool)
            }
            RECORD_VIDEO -> {
                model.studio.camera = CameraTarget.Project(null)
                used(tool)
            }
            WEB -> {
                model.webOpen = true
                used(tool)
            }
            BOOKS -> {
                model.sound.books.openShelf()
                used(tool)
            }
            CLEAN, SIMILAR, TRASH -> {
                phone(when (tool) {
                    CLEAN -> Place.Cleanup
                    SIMILAR -> Place.Similar
                    else -> Place.Bin
                })
            }
            else -> {
                pending = tool
                val kind = if (tool in listOf(RETOUCH, OCR)) PickKind.PHOTOS else PickKind.FILES
                picker.launch(PickRequest(kind, tool.multiple, tool = tool).into(Intent(app, FilePickerActivity::class.java)))
            }
        }
    }
    LaunchedEffect(model.guides.pending) {
        model.guides.pending?.let {
            model.guides.pending = null
            start(it)
        }
    }
    val camera = remember { app.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    ToolList(model, model.tools.recent.filter { camera || it != RECORD_VIDEO }, camera, rememberScrollState(), ::start)
}

@Composable
internal fun ToolViewer(model: AppViewModel) {
    model.toolViewer?.let { (active, file) ->
        val item = model.itemOf(file)
        val close = {
            model.copiedSignature.value = null
            model.toolViewer = null
        }
        BackHandler(onBack = close)
        if (active == OCR) PhotoTextSheet(file, item.title, close)
        else if (FileTypes.of(file.name)?.kind == FileKind.PDF) {
            PdfViewer(model.locks, item, file.content(), emptyList(), { model.shareFiles(listOf(file)) }, model::say, active == FILL,
                model.pdfEdit, { model.pdfEdit = it }, { model.saveEdit(null, item, file, it) },
                model.pdfFill, { model.pdfFill = it }, { model.saveFill(null, item, file, it) }, close, model.copiedSignature,
                reading = if (active == FILL) null else active == EXPORT, guided = active == FILL,
                info = { facts, done -> InfoSheet(listOf(file), model::say, facts, done) })
        } else if (active == EXPORT) SpokenFilePanel(file, item, model::say, true, howTo(model, "audio"), close)
        // un libro ha già il suo lettore, che si ascolta
        else if (Books.isText(file.name)) LaunchedEffect(file) {
            close()
            model.sound.books.read(file.absolutePath, item.title, listen = true)
        } else PageViewer(model, item, file.content(), emptyList(), { model.shareFiles(listOf(file)) }, close, listen = true, howTo = howTo(model, "read"))
    }
}

private val Tool.icon: ImageVector get() = when (this) {
    SCAN -> Icons.Scan
    PHOTO_PDF, SIMILAR -> Icons.Gallery
    RECORD -> Icons.Mic
    CONVERT -> Icons.Convert
    READ_CODE -> Icons.Qr
    CREATE_CODE -> Icons.QrAdd
    AUDIO -> Icons.Music
    RECORD_VIDEO, TRIM -> Icons.Film
    EDITOR -> net.maxeo.casadoc.ui.studio.EditorIcon
    SOUNDS -> net.maxeo.casadoc.ui.soundedit.SoundIcon
    FILL -> Icons.Sign
    MERGE -> Icons.Merge
    SPLIT -> Icons.Split
    COMPRESS -> Icons.Archive
    PASSWORD -> Icons.Lock
    RETOUCH -> Icons.Retouch
    OCR -> Icons.Letter
    BOOKS -> net.maxeo.casadoc.ui.books.BookIcons.Book
    READ -> Icons.Wave
    EXPORT -> Icons.Save
    CLEAN -> Icons.Weight
    TRASH -> Icons.Trash
    BACKUP -> Icons.Restore
    WEB -> net.maxeo.casadoc.ui.web.ComputerIcon
}

@Composable
private fun ToolList(model: AppViewModel, recent: List<Tool>, camera: Boolean, scroll: androidx.compose.foundation.ScrollState, start: (Tool) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tools_title), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            SettingsButton(model)
        }
        BoxWithConstraints(Modifier.fillMaxWidth().verticalScroll(scroll).padding(horizontal = 16.dp)) {
            val scale = LocalDensity.current.fontScale
            val columns = (maxWidth.value / (158 * scale)).toInt().coerceIn(1, 4)
            Column(Modifier.padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GuidesCard(model)
                if (recent.isNotEmpty()) {
                    Heading(R.string.tools_recent)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (tool in recent) OutlinedButton({ start(tool) }, Modifier.heightIn(min = 48.dp)) {
                            Icon(tool.icon, null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(tool.label))
                        }
                    }
                }
                Heading(R.string.common_create)
                Surface({ start(SCAN) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp), color = colors.primary) {
                    Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(SCAN.icon, null, Modifier.size(30.dp))
                        Column {
                            Text(stringResource(SCAN.label), style = MaterialTheme.typography.titleMedium, fontSize = 17.sp)
                            Text(stringResource(R.string.tools_detail), fontSize = 13.sp)
                        }
                    }
                }
                Tiles(if (camera) listOf(PHOTO_PDF, RECORD, RECORD_VIDEO) else listOf(PHOTO_PDF, RECORD), columns, start)
                Surface({ start(CONVERT) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = colors.surfaceContainer) {
                    Row(Modifier.heightIn(min = 60.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        BadgeIcon(CONVERT)
                        Column {
                            Text(stringResource(CONVERT.label), style = MaterialTheme.typography.titleSmall)
                            Text(stringResource(R.string.convert_home_detail), color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Tiles(listOf(READ_CODE, CREATE_CODE), columns, start)
                Heading(R.string.widget_new_pdf)
                Tiles(listOf(FILL, MERGE, SPLIT, COMPRESS, PASSWORD), columns, start)
                Heading(R.string.document_photos_videos)
                Tiles(listOf(RETOUCH, TRIM, EDITOR, SOUNDS, OCR), columns, start)
                Heading(R.string.widget_listen)
                Tiles(listOf(BOOKS, READ, EXPORT), columns, start)
                Heading(R.string.common_phone)
                Tiles(listOf(WEB, CLEAN, SIMILAR, TRASH, BACKUP), columns, start)
            }
        }
    }
}

@Composable
private fun Heading(label: Int) = Text(stringResource(label), Modifier.padding(top = 10.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium)

@Composable
private fun Tiles(tools: List<Tool>, columns: Int, start: (Tool) -> Unit) {
    val rows = if (columns == 2 && tools.first() == FILL) listOf(listOf(FILL)) + tools.drop(1).chunked(2) else tools.chunked(columns)
    for (row in rows) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (tool in row) Surface({ start(tool) }, Modifier.weight(1f).fillMaxHeight(), shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer) {
            Row(Modifier.heightIn(min = 60.dp).padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BadgeIcon(tool)
                Text(stringResource(tool.label), style = MaterialTheme.typography.titleSmall)
            }
        }
    }
}

@Composable
private fun BadgeIcon(tool: Tool) {
    val colors = MaterialTheme.colorScheme
    val tint = when (tool) {
        CONVERT -> colors.tertiary
        in FILL..PASSWORD -> colors.error
        in RETOUCH..OCR, in CLEAN..WEB -> colors.secondary
        else -> colors.primary
    }
    Surface(shape = RoundedCornerShape(12.dp), color = tint.copy(alpha = 0.13f)) {
        Icon(tool.icon, null, Modifier.size(38.dp).padding(8.dp), tint)
    }
}
