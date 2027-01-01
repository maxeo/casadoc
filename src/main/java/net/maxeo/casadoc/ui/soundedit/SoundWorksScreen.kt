package net.maxeo.casadoc.ui.soundedit

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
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
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.soundedit.SoundDraft
import net.maxeo.casadoc.ui.ConfirmDialog
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.MenuAction
import net.maxeo.casadoc.ui.OverflowMenu
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.ui.files.PickRequest
import net.maxeo.casadoc.ui.relativeDay
import net.maxeo.casadoc.ui.rememberMicrophone
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import java.io.File

internal val SoundIcon = Icons.stroke("SoundEditor", "M3 9v5M7 5v13M11 8v7M15 4v8M19 7v3M13 21l.800-3.200 5.700-5.700 2.400 2.400-5.700 5.700z")

/** Gli audio lasciati a metà, e «Nuovo». */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SoundWorksScreen(model: AppViewModel) {
    val editor = model.soundEditor
    val desk = model.app.soundDesk
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var works by remember { mutableStateOf<List<Pair<SoundDraft, Long>>?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    // si rilegge anche tornando dall'editor
    LaunchedEffect(revision, editor.session) {
        if (editor.session != null) return@LaunchedEffect
        desk.flush()
        works = withContext(Dispatchers.IO) { desk.unfinished().filterKeys { model.shows(it.project.files + it.file) } }.toList().sortedByDescending { it.second }
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SoundDraft?>(null) }
    // uno aperto in un altro posto si salva da lì: eliminarlo qui si perderebbe
    fun free(d: SoundDraft, block: () -> Unit) = model.elsewhere("draft:${d.id}")?.let { h -> model.say(h.browser?.let { UiText(R.string.edit_held, it) } ?: UiText(R.string.webedit_phone_has)) } ?: block()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        editor.create(result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }?.let(PickFiles::read).orEmpty().mapNotNull { it.path?.let(::File) })
    }
    val microphone = rememberMicrophone(model) { editor.record(it) }
    BackHandler(editor.session == null) { editor.listOpen = false }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 12.dp), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                IconAction(Icons.Back, stringResource(R.string.common_back)) { editor.listOpen = false }
                Text(stringResource(R.string.sound_editor), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Button({ creating = true }, Modifier.heightIn(min = 48.dp)) {
                    Icon(Icons.Add, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.studio_new))
                }
            }
            val list = works
            if (list != null && list.isEmpty()) Text(stringResource(R.string.sound_works_empty), Modifier.padding(24.dp), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(list.orEmpty(), key = { it.first.id }) { (d, at) -> WorkRow(d, at, { editor.resume(d) }) { free(d) { deleting = d } } }
            }
        }
    }
    if (creating) ModalBottomSheet({ creating = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.navigationBarsPadding().padding(bottom = 16.dp)) {
            Text(stringResource(R.string.sound_new_title), Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
            SheetRow(Icons.Music, stringResource(R.string.sound_from_phone), stringResource(R.string.studio_from_phone_detail)) {
                creating = false
                picker.launch(PickRequest(PickKind.FILES, true, 50, Tool.AUDIO).into(Intent(context, FilePickerActivity::class.java)))
            }
            SheetRow(Icons.Mic, stringResource(R.string.sound_record_now), stringResource(R.string.sound_record_detail)) {
                creating = false
                microphone()
            }
        }
    }
    deleting?.let { d ->
        ConfirmDialog(stringResource(R.string.sound_delete_title), stringResource(R.string.sound_delete_text, d.title), stringResource(R.string.common_delete), true, { deleting = null }) {
            desk.delete(d.id)
            scope.launch {
                desk.flush()
                revision++
            }
        }
    }
}

@Composable
private fun WorkRow(d: SoundDraft, changed: Long, open: () -> Unit, delete: () -> Unit) =
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(Modifier.clickable(role = Role.Button, onClick = open).heightIn(min = 72.dp).padding(start = 12.dp, top = 8.dp, bottom = 8.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) { Icon(Icons.Wave, null) }
            Column(Modifier.weight(1f)) {
                Text(d.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(clock(d.project.length) + " · " + relativeDay(changed), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OverflowMenu(stringResource(R.string.common_more_for, d.title), listOf(MenuAction(Icons.Open, stringResource(R.string.common_open), run = open), MenuAction(Icons.Trash, stringResource(R.string.common_delete), true, delete)))
        }
    }
