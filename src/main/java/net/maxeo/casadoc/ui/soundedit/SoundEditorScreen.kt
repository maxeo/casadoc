package net.maxeo.casadoc.ui.soundedit

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.SoundEditor
import net.maxeo.casadoc.SoundSession
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundCommands.AT
import net.maxeo.casadoc.soundedit.SoundCommands.FILES
import net.maxeo.casadoc.soundedit.SoundCommands.FLOOR
import net.maxeo.casadoc.soundedit.SoundCommands.FROM
import net.maxeo.casadoc.soundedit.SoundCommands.LEAST
import net.maxeo.casadoc.soundedit.SoundCommands.LENGTH
import net.maxeo.casadoc.soundedit.SoundCommands.MUSIC
import net.maxeo.casadoc.soundedit.SoundCommands.PIECES
import net.maxeo.casadoc.soundedit.SoundCommands.PLACE
import net.maxeo.casadoc.soundedit.SoundCommands.TO
import net.maxeo.casadoc.soundedit.SoundCommands.WHERE
import net.maxeo.casadoc.soundedit.SoundEdits
import net.maxeo.casadoc.soundedit.SoundPauses
import net.maxeo.casadoc.soundedit.SoundPreview
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.PlayButton
import net.maxeo.casadoc.ui.SkipButton
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.ui.files.PickRequest
import net.maxeo.casadoc.ui.guides.HowToButton
import net.maxeo.casadoc.ui.retouch.CutIcon
import net.maxeo.casadoc.ui.retouch.RetouchTop
import net.maxeo.casadoc.ui.rememberMicrophone
import net.maxeo.casadoc.ui.retouch.SavingDialog
import net.maxeo.casadoc.ui.studio.LocalToolWidth
import net.maxeo.casadoc.ui.studio.NextIcon
import net.maxeo.casadoc.ui.studio.PrevIcon
import net.maxeo.casadoc.ui.studio.RangeIcon
import net.maxeo.casadoc.ui.studio.SplitIcon
import net.maxeo.casadoc.ui.studio.ToolButton
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.ui.window.AlertDialog
import kotlin.math.abs

/** L'elenco dei lavori a metà, l'audio aperto, e la domanda su quello che si stava già modificando. */
@Composable
internal fun SoundScreens(model: AppViewModel) {
    val editor = model.soundEditor
    if (editor.listOpen) SoundWorksScreen(model)
    editor.session?.let { SoundEditorScreen(model, it) }
    editor.take?.let { TakeDialog(it) }
    if (editor.unfinished != null) AlertDialog(
        editor::later,
        title = { Text(stringResource(R.string.sound_unfinished_title), style = MaterialTheme.typography.headlineSmall) },
        text = { Text(stringResource(R.string.sound_unfinished_text), style = MaterialTheme.typography.bodyLarge) },
        confirmButton = { TextButton(editor::resume) { Text(stringResource(R.string.photoedit_resume)) } },
        dismissButton = { TextButton(editor::restart) { Text(stringResource(R.string.sound_restart)) } },
    )
}

private enum class SoundSheet { PIECE, WHOLE, SILENCE, BED, SAVE }

@Composable
private fun SoundEditorScreen(model: AppViewModel, s: SoundSession) = CasadocTheme(dark = true) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val editor = model.soundEditor
    val desk = model.app.soundDesk
    var sheet by rememberSaveable { mutableStateOf<SoundSheet?>(null) }
    val pauses = remember(s) { PausesChoice() }
    val scope = rememberCoroutineScope()
    LightSystemIcons()

    val preview = remember(s) { SoundPreview(context.applicationContext, { desk.mix(it, exact = false) }, model.sound::mayPlay) { model.say(UiText(R.string.sound_cannot_play)) } }
    DisposableEffect(preview, owner) {
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) preview.pause() }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            preview.release()
        }
    }
    // quello che si sente è di prima della modifica: si va avanti con quello nuovo, a gesto finito
    LaunchedEffect(s.project) { if (preview.playing) if (s.work.moving) preview.pause() else preview.play(s.project, s.position) }
    // finché un file non è letto tutto qualche regolazione non si sente ancora
    LaunchedEffect(s.reading == null) {
        if (s.reading != null || s.project.studied.isEmpty()) return@LaunchedEffect
        preview.forget()
        if (preview.playing) preview.play(s.project, s.position)
    }
    // a cartella chiusa le onde se ne sono andate
    LaunchedEffect(model.lock.engaged) {
        if (model.lock.engaged) return@LaunchedEffect
        snapshotFlow { s.reading }.first { it == null }
        desk.measure(s.work)
    }
    LaunchedEffect(editor.saving) { if (editor.saving) preview.pause() }
    LaunchedEffect(preview.playing) {
        while (preview.playing) {
            s.position = preview.position
            delay(30)
        }
    }

    fun seek(to: Long) {
        preview.pause()
        s.position = to
    }
    fun play() = if (preview.playing) preview.pause() else preview.play(s.project, if (s.position >= s.project.length - 50_000) 0 else s.position)
    fun skip(by: Long) {
        val on = preview.playing
        seek(s.position + by)
        if (on) preview.play(s.project, s.position)
    }

    var under by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val files = result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }?.let(PickFiles::read).orEmpty().mapNotNull { it.path }
        if (files.isNotEmpty() && under) s.run(SoundCommands.bed(MUSIC of files.take(1)))
        else if (files.isNotEmpty() && s.run(SoundCommands.add(FILES of files, PLACE of s.position))) s.clear()
    }
    /** Altri pezzi, o quello che va [below] a tutto. */
    fun pick(below: Boolean) {
        preview.pause()
        under = below
        picker.launch(PickRequest(PickKind.FILES, !below, tool = Tool.AUDIO).into(Intent(context, FilePickerActivity::class.java)))
    }

    val microphone = rememberMicrophone(model) {
        preview.pause()
        editor.record(it)
    }

    TopBackHandler(model) {
        if (editor.saving) Unit
        else if (sheet != null) sheet = null
        else if (pauses.open) pauses.open = false
        else if (s.selected != null || s.markStart != null) s.clear()
        else editor.close()
    }

    val found = if (!pauses.open) emptyList() else remember(s.project, s.selected, s.reading == null, pauses.floor, pauses.least) {
        if (!SoundPauses.ready(s.project, desk::map)) null else SoundPauses.find(s.project, desk::map, pauses.floor, pauses.least, s.selected)
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            RetouchTop(s.work.title, !editor.saving, editor::close, { preview.pause(); sheet = SoundSheet.SAVE }) {
                IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = s.history.past.isNotEmpty()) { s.undo() }
                IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = s.history.future.isNotEmpty()) { s.redo() }
                HowToButton(model, "cutaudio")
            }
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                val width = maxWidth.value
                // col telefono girato lo spazio è poco: resta l'onda su cui si lavora
                val low = maxHeight.value < 300
                val tall = if (low) (maxHeight.value - 80 - if (s.reading != null) 40 else 0).coerceIn(72f, 220f).toInt() else (maxHeight.value - 48 - 190).coerceIn(96f, 220f).toInt()
                // si parte vedendo una decina di secondi, o tutto se è più corto
                LaunchedEffect(s, width) { if (s.zoom == 0f) s.zoom = maxOf(least(width, s.project.length), width / 12) }
                if (s.zoom > 0) Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.CenterVertically)) {
                    val half = (width / 2 / s.zoom * 1_000_000).toLong()
                    if (!low) SoundOverview(s, desk.maps::known, s.position - half..s.position + half, found.orEmpty(), ::seek, Modifier.padding(horizontal = 16.dp))
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${clock(s.position)} / ${clock(s.project.length)}", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        IconAction(Icons.Minus, stringResource(R.string.sound_zoom_out), enabled = s.zoom > least(width, s.project.length)) { s.zoom = (s.zoom / 2).coerceAtLeast(least(width, s.project.length)) }
                        IconAction(Icons.Add, stringResource(R.string.sound_zoom_in), enabled = s.zoom < CLOSEST) { s.zoom = (s.zoom * 2).coerceAtMost(CLOSEST) }
                    }
                    SoundStrip(s, desk.maps::known, tall, found.orEmpty(), ::seek)
                    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                        val reading = s.reading
                        if (reading != null) {
                            val label = stringResource(R.string.sound_reading)
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                LinearProgressIndicator({ reading }, Modifier.fillMaxWidth().semantics { contentDescription = label })
                            }
                        } else if (!low) Text(stringResource(if (s.selected != null) R.string.sound_hint_piece else R.string.sound_hint), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                IconAction(PrevIcon, stringResource(R.string.studio_previous_edit)) { seek(s.project.starts.lastOrNull { it < s.position - 1000 } ?: 0) }
                SkipButton(false) { skip(-15_000_000) }
                PlayButton(preview.playing, 64.dp, onClick = ::play)
                SkipButton(true) { skip(15_000_000) }
                IconAction(NextIcon, stringResource(R.string.studio_next_edit)) { seek(s.project.starts.firstOrNull { it > s.position + 1000 } ?: s.project.length) }
            }
            if (pauses.open) PausesPanel(pauses, found) {
                if (s.run(SoundCommands.pauses(FLOOR of pauses.floor, LEAST of pauses.least, *listOfNotNull(s.selected?.let { WHERE of it }).toTypedArray()))) {
                    pauses.open = false
                    s.clear()
                    model.say(UiText(R.string.sound_pauses_done, found.orEmpty().size.toString()))
                }
            } else Tools(s, model::say, ::seek, { pick(false) }, { pauses.open = true }, microphone) {
                if (it == SoundSheet.BED && s.project.bed == null) return@Tools pick(true)
                if (it != SoundSheet.PIECE) preview.pause()
                sheet = it
            }
        }
    }
    when (sheet) {
        SoundSheet.PIECE -> s.project.find(s.selected.orEmpty())?.let { PieceSheet(s, it) { sheet = null } } ?: LaunchedEffect(Unit) { sheet = null }
        SoundSheet.WHOLE -> PieceSheet(s, null) { sheet = null }
        SoundSheet.SILENCE -> SilenceSheet({ sheet = null }) { length ->
            sheet = null
            if (s.run(SoundCommands.silence(AT of s.position, LENGTH of length))) s.clear()
        }
        SoundSheet.BED -> s.project.bed?.let { BedSheet(s, it) { sheet = null } } ?: LaunchedEffect(Unit) { sheet = null }
        SoundSheet.SAVE -> SaveSoundSheet(s, desk, { sheet = null }) { format, name ->
            sheet = null
            scope.launch { editor.save(format, name) }
        }
        null -> Unit
    }
    if (editor.saving) SavingDialog(model.jobs, stringResource(R.string.saveas_saving), stringResource(R.string.retouch_saving_hint))
}

/** I comandi in basso: quelli di sempre, del tratto segnato, o del pezzo scelto. */
@Composable
private fun Tools(s: SoundSession, say: (UiText) -> Unit, seek: (Long) -> Unit, pick: () -> Unit, pauses: () -> Unit, record: () -> Unit, open: (SoundSheet) -> Unit) = Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
    val piece = s.project.find(s.selected.orEmpty())
    val span = s.span
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalToolWidth provides (maxWidth - 4.dp) / if (piece != null) 5 else 4) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp)) {
                fun split() {
                    if (s.run(SoundCommands.split(AT of s.position))) say(UiText(R.string.studio_split_done))
                }
                fun copy(from: Long, to: Long) {
                    if (!s.run(SoundCommands.copy(FROM of from, TO of to))) return
                    s.clear()
                    say(UiText(R.string.studio_copied))
                }
                if (piece != null) {
                    ToolButton(SplitIcon, stringResource(R.string.studio_split)) { split() }
                    ToolButton(Icons.Edit, stringResource(R.string.video_clip_edit)) { open(SoundSheet.PIECE) }
                    ToolButton(Icons.Copy, stringResource(R.string.studio_copy)) { s.project.starts[s.project.pieces.indexOf(piece)].let { copy(it, it + piece.length) } }
                    ToolButton(Icons.Trash, stringResource(R.string.studio_remove)) {
                        val at = s.project.starts[s.project.pieces.indexOf(piece)]
                        if (s.run(SoundCommands.remove(PIECES of listOf(piece.id)))) {
                            s.clear()
                            seek(at)
                            say(UiText(R.string.studio_deleted, clock(piece.length)))
                        }
                    }
                    if (!piece.quiet) ToolButton(CutIcon, stringResource(R.string.sound_pauses), onClick = pauses)
                    ToolButton(Icons.Close, stringResource(R.string.studio_leave)) { s.clear() }
                } else if (span != null) {
                    ToolButton(RangeIcon, stringResource(R.string.sound_keep_span)) {
                        if (s.run(SoundCommands.keep(FROM of span.first, TO of span.last))) {
                            s.clear()
                            seek(0)
                        }
                    }
                    ToolButton(Icons.Copy, stringResource(R.string.studio_copy)) { copy(span.first, span.last) }
                    ToolButton(Icons.Trash, stringResource(R.string.studio_remove)) {
                        if (s.run(SoundCommands.cut(FROM of span.first, TO of span.last))) {
                            s.clear()
                            seek(span.first)
                            say(UiText(R.string.studio_deleted, clock(span.last - span.first)))
                        }
                    }
                    ToolButton(Icons.Close, stringResource(R.string.studio_leave)) { s.clear() }
                } else {
                    ToolButton(SplitIcon, stringResource(R.string.studio_split)) { split() }
                    ToolButton(RangeIcon, stringResource(if (s.markStart != null) R.string.studio_mark_end else R.string.studio_mark)) {
                        val a = s.markStart
                        if (a == null) s.markStart = s.position
                        else if (abs(s.position - a) < SoundEdits.SHORTEST) say(UiText(R.string.studio_mark_move))
                        else s.markEnd = s.position
                    }
                    if (s.copied.isNotEmpty()) ToolButton(Icons.Copy, stringResource(R.string.studio_paste)) {
                        if (s.run(SoundCommands.paste(AT of s.position))) {
                            s.clear()
                            say(UiText(R.string.studio_pasted))
                        }
                    }
                    ToolButton(Icons.Add, stringResource(R.string.studio_add), onClick = pick)
                    ToolButton(Icons.Edit, stringResource(R.string.sound_overview)) { open(SoundSheet.WHOLE) }
                    ToolButton(CutIcon, stringResource(R.string.sound_pauses), onClick = pauses)
                    ToolButton(Icons.Timer, stringResource(R.string.sound_quiet_add)) { open(SoundSheet.SILENCE) }
                    ToolButton(Icons.Music, stringResource(R.string.sound_bed)) { open(SoundSheet.BED) }
                    ToolButton(Icons.Mic, stringResource(R.string.sound_record_now), onClick = record)
                }
            }
        }
    }
}
