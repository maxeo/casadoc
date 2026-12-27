package net.maxeo.casadoc.ui.studio

import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorSheet(
    sheet: Sheet, s: EditorSession, editor: VideoEditor, preview: MontagePreview, sources: Sources, say: (UiText) -> Unit, seek: (Long) -> Unit,
    open: (Sheet) -> Unit, pick: (Int) -> Unit, move: (Held, Int) -> Unit, voice: () -> Unit, close: () -> Unit,
) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
    DarkSheetIcons()
    Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        when (sheet) {
            Sheet.Zoom -> ZoomSheet(s, close)
            is Sheet.Cut -> CutSheet(sheet.clip, s, say, close)
            is Sheet.Text -> TextSheet(sheet.id, s, say, close)
            Sheet.Audio -> AudioSheet(s, open, pick, voice)
            is Sheet.Move -> MoveSheet(sheet.held, s, move, close)
            is Sheet.OverSound -> OverSoundSheet(sheet.id, s)
            is Sheet.Music -> MusicSheet(sheet.id, s, sources, close)
            Sheet.Add -> AddSheet(editor, pick, voice.takeIf { s.project.clips.isNotEmpty() }, close)
            Sheet.Export -> ExportSheet(s.project, s.document, editor, sources, close)
        }
    }
}

/** Il foglio ha una finestra sua: le icone di sistema sopra lo scuro dell'editor devono restare chiare anche lì. */
@Composable
private fun DarkSheetIcons() {
    val view = LocalView.current
    SideEffect {
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@SideEffect
        WindowCompat.getInsetsController(window, view).run {
            isAppearanceLightStatusBars = false
            isAppearanceLightNavigationBars = false
        }
    }
}

@Composable
private fun Title(text: String) = Text(text, Modifier.padding(horizontal = 24.dp, vertical = 8.dp).semantics { heading() }, style = MaterialTheme.typography.titleLarge)

@Composable
private fun Note(text: String) = Text(text, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun Radio(label: String, on: Boolean, onClick: () -> Unit) =
    Row(Modifier.fillMaxWidth().selectable(on, role = Role.RadioButton, onClick = onClick).heightIn(min = 56.dp).padding(horizontal = 24.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        RadioButton(on, null)
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }

@Composable
private fun Segments(labels: List<String>, chosen: Int, enabled: (Int) -> Boolean = { true }, onChoose: (Int) -> Unit) =
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp)) {
        labels.forEachIndexed { i, l ->
            SegmentedButton(i == chosen, { onChoose(i) }, SegmentedButtonDefaults.itemShape(i, labels.size), Modifier.heightIn(min = 48.dp), enabled = enabled(i)) { Text(l, maxLines = 2, textAlign = TextAlign.Center) }
        }
    }

@Composable
private fun Switch(title: String, detail: String?, on: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth().toggleable(on, role = Role.Switch, onValueChange = onChange).heightIn(min = 60.dp).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(on, null)
    }

/** Una casella della griglia: un riquadro colorato col nome. */
@Composable
private fun Tile(label: String, on: Boolean, tint: Color, modifier: Modifier, onClick: () -> Unit) =
    Surface(onClick, modifier.heightIn(min = 88.dp).then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier),
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(Modifier.fillMaxWidth().height(44.dp), color = tint) {}
            Text(label, Modifier.padding(6.dp).semantics { if (on) stateDescription = "✓" }, style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center)
        }
    }

@Composable
private fun <T> Grid(all: List<T>, most: Int, cell: @Composable (T, Modifier) -> Unit) =
    BoxWithConstraints(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
        // con caratteri grandi le caselle diventano meno per riga, così le parole lunghe non si spezzano
        val columns = (maxWidth / (100.dp * LocalDensity.current.fontScale)).toInt().coerceIn(1, most)
        Column(Modifier.selectableGroup(), Arrangement.spacedBy(8.dp)) {
            for (row in all.chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(8.dp)) {
                for (x in row) cell(x, Modifier.weight(1f).fillMaxHeight())
                repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }

@Composable
private fun ZoomSheet(s: EditorSession, close: () -> Unit) {
    Title(stringResource(R.string.studio_zoom_title))
    Column(Modifier.selectableGroup()) {
        for ((label, z) in listOf(R.string.studio_zoom_whole to EditorSession.WHOLE, R.string.studio_zoom_normal to EditorSession.NORMAL, R.string.studio_zoom_close to EditorSession.CLOSE)) {
            Radio(stringResource(label), s.zoom == z) {
                s.zoom = z
                close()
            }
        }
    }
    Note(stringResource(R.string.studio_zoom_hint))
}

private fun range(r: LongRange) = "${clock(r.first)} – ${clock(r.last)}"

private fun TransitionKind.tint() = when (this) {
    TransitionKind.DISSOLVE -> Color(0xFF7FA7C9)
    TransitionKind.BLACK -> Color(0xFF202020)
    TransitionKind.WIPE -> Color(0xFF6FA58A)
    TransitionKind.STREAK -> Color(0xFFB48BC9)
    TransitionKind.FLASH -> Color(0xFFF2F2F2)
    TransitionKind.BLUR -> Color(0xFFA6B4BE)
}

private val LENGTHS = listOf(500_000L, 1_000_000L, 2_000_000L)

@Composable
private fun CutSheet(clip: Int, s: EditorSession, say: (UiText) -> Unit, close: () -> Unit) {
    val t = s.project.clips.getOrNull(clip)?.transition
    Title(stringResource(R.string.studio_transition))
    Grid(TransitionKind.entries, 3) { k, m ->
        Tile(stringResource(transitionName(k)), t?.kind == k, k.tint(), m) {
            s.step(Edits.transition(s.project, clip, k, t?.length ?: Edits.TRANSITION))
            say(UiText(R.string.studio_transition_hint))
            close()
        }
    }
    Text(stringResource(R.string.studio_duration), Modifier.padding(start = 24.dp, top = 14.dp), style = MaterialTheme.typography.titleSmall)
    val most = Edits.longestTransition(s.project, clip)
    val labels = LENGTHS.map { stringResource(R.string.studio_seconds, Formats.decimal(it / 1_000_000.0)) }
    Segments(labels, LENGTHS.indexOf(t?.length ?: Edits.TRANSITION), { t == null || LENGTHS[it] <= most }) { i ->
        if (t == null) say(UiText(R.string.studio_transition_first)) else s.step(Edits.transition(s.project, clip, t.kind, LENGTHS[i]))
    }
    if (most < LENGTHS.last()) Note(stringResource(R.string.studio_tr_most, stringResource(R.string.studio_seconds, Formats.decimal(most / 1_000_000.0))))
    if (t != null) SheetRow(Icons.Trash, stringResource(R.string.studio_tr_remove)) {
        s.step(Edits.transition(s.project, clip, null))
        close()
    }
}

@Composable
private fun TextSheet(id: String?, s: EditorSession, say: (UiText) -> Unit, close: () -> Unit) {
    val title = s.project.titles.find { it.id == id }
    var text by remember { mutableStateOf(title?.text.orEmpty()) }
    // null finché non se ne sceglie una: correggendo solo le parole la durata resta la sua
    var length by remember { mutableStateOf(if (title == null) 3 else null) }
    val shown = length ?: title?.let { ((it.end - it.start) / 1_000_000.0).roundToInt() }
    Title(stringResource(R.string.studio_text))
    OutlinedTextField(text, { text = it.take(200) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp), label = { Text(stringResource(R.string.studio_text)) },
        placeholder = { Text(stringResource(R.string.studio_text_hint)) }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences))
    Text(stringResource(R.string.studio_text_stays), Modifier.padding(start = 24.dp, top = 14.dp), style = MaterialTheme.typography.titleSmall)
    val choices = listOf(2, 3, 5)
    Segments(choices.map { stringResource(R.string.studio_seconds, it.toString()) }, choices.indexOf(shown)) { length = choices[it] }
    Note(stringResource(R.string.studio_text_drag))
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(8.dp, Alignment.End)) {
        if (title != null) TextButton({
            s.step(Edits.removeTitle(s.project, title.id))
            close()
        }, Modifier.heightIn(min = 48.dp), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.studio_text_remove)) }
        Button({
            val clean = text.trim()
            if (clean.isEmpty()) return@Button say(UiText(R.string.studio_write_first))
            val us = length?.let { it * 1_000_000L }
            s.step(if (title != null) Edits.editTitle(s.project, title.id, clean, us)
            else Edits.addTitle(s.project, VideoProjects.newId(), clean, s.position, us ?: 3_000_000L))
            close()
        }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(if (title != null) R.string.common_done else R.string.studio_add)) }
    }
}

@Composable
private fun AudioSheet(s: EditorSession, open: (Sheet) -> Unit, pick: (Int) -> Unit, voice: () -> Unit) {
    // il primo cambio divide i pezzi e lascia il tratto: il foglio continua a lavorare su quello con cui si è aperto
    val target = remember { s.target }
    val sound = Edits.soundOf(s.project, target.first, target.last)
    fun change(f: (net.maxeo.casadoc.video.ClipSound) -> net.maxeo.casadoc.video.ClipSound) =
        s.step(Edits.sound(s.project, target.first, target.last, { VideoProjects.newId() }, f).also {
            // dividendo per il tratto, il tratto diventa i pezzi che ha toccato
            s.markStart = null
            s.markEnd = null
        })
    Title(stringResource(R.string.studio_audio))
    Note(stringResource(R.string.studio_applies, range(target)))
    SoundControls(sound, ::change)
    val sounds = s.project.sounds
    for (m in sounds) SheetRow(soundIcon(m), stringResource(soundName(m)), s.nameOf(m.file)) { open(Sheet.Music(m.id)) }
    if (sounds.all { it.recorded }) SheetRow(Icons.Music, stringResource(R.string.studio_music), stringResource(R.string.studio_music_detail)) { pick(2) }
    SheetRow(Icons.Mic, stringResource(R.string.voice_record), stringResource(R.string.voice_record_detail), onClick = voice)
}

/** Le tracce dove può andare un pezzo, e il posto per una nuova. */
@Composable
private fun MoveSheet(held: Held, s: EditorSession, move: (Held, Int) -> Unit, close: () -> Unit) {
    val p = s.project
    val now = if (held.sound) SoundEdits.find(p, held.id)?.track ?: return else if (held.id == null) 0 else OverlayEdits.find(p, held.id)?.track ?: return
    Title(stringResource(R.string.over_move))
    val kind = if (held.sound) StripRows.Kind.SOUND else StripRows.Kind.VIDEO
    Column(Modifier.selectableGroup()) {
        for (row in StripRows.of(p, false, held).all) if (row.kind == kind) Row(Modifier.fillMaxWidth().selectable(row.track == now, role = Role.RadioButton) {
            close()
            if (row.track != now) move(held, row.track)
        }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
            if (row.fresh) Icon(Icons.Add, null, Modifier.size(24.dp)) else if (held.sound) Icon(SoundEdits.find(p, held.id)?.let(::soundIcon) ?: Icons.Music, null, Modifier.size(24.dp)) else ShotBadge(row.track)
            Text(if (row.fresh) stringResource(R.string.over_new_track) else if (held.sound) stringResource(R.string.over_track_sound, row.track) else stringResource(R.string.over_track, shotLetter(row.track)),
                Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
            if (row.track == now) Icon(Icons.Check, null, Modifier.size(24.dp), MaterialTheme.colorScheme.primary)
        }
    }
}

/** L'audio di un pezzo sopra la striscia A. */
@Composable
private fun OverSoundSheet(id: String, s: EditorSession) {
    val o = OverlayEdits.find(s.project, id) ?: return
    Title(stringResource(R.string.studio_audio))
    Note(stringResource(R.string.studio_applies, range(o.at..o.until)))
    SoundControls(o.sound) { f -> s.step(OverlayEdits.change(s.project, id) { it.copy(sound = f(it.sound)) }) }
}

@Composable
private fun SoundControls(sound: net.maxeo.casadoc.video.ClipSound, change: ((net.maxeo.casadoc.video.ClipSound) -> net.maxeo.casadoc.video.ClipSound) -> Unit) {
    var gain by remember { mutableFloatStateOf(sound.gain) }
    val db = gain.roundToInt()
    Text(stringResource(R.string.studio_volume) + "  " + stringResource(R.string.studio_db, (if (db > 0) "+" else "") + db), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Slider(gain, { gain = it.roundToInt().toFloat() }, Modifier.padding(horizontal = 24.dp), valueRange = -20f..12f, steps = 31,
        onValueChangeFinished = { change { it.copy(gain = gain) } })
    SoundFilters(sound.clean, sound.voice, { on -> change { it.copy(clean = on) } }) { on -> change { it.copy(voice = on) } }
    Switch(stringResource(R.string.studio_mute), stringResource(R.string.studio_mute_detail), sound.muted) { on -> change { it.copy(muted = on) } }
}

@Composable
private fun SoundFilters(clean: Boolean, voice: Boolean, changeClean: (Boolean) -> Unit, changeVoice: (Boolean) -> Unit) {
    Switch(stringResource(R.string.studio_clean), stringResource(R.string.studio_clean_detail), clean, changeClean)
    Switch(stringResource(R.string.studio_voice), stringResource(R.string.studio_voice_detail), voice, changeVoice)
}

/** Come si chiama e che icona ha un audio sotto il video. */
internal fun soundName(s: Sound) = if (s.recorded) R.string.voice_name else R.string.studio_music

internal fun soundIcon(s: Sound) = if (s.recorded) Icons.Mic else Icons.Music

@Composable
private fun MusicSheet(id: String, s: EditorSession, sources: Sources, close: () -> Unit) {
    val m = s.project.sounds.find { it.id == id } ?: return
    Title(stringResource(soundName(m)))
    Note(s.nameOf(m.file) + " · " + range(m.at..m.at + m.end - m.start))
    var gain by remember(id) { mutableFloatStateOf(m.gain) }
    val db = gain.roundToInt()
    Text(stringResource(if (m.recorded) R.string.studio_volume else R.string.studio_music_volume) + "  " + stringResource(R.string.studio_db, (if (db > 0) "+" else "") + db), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Slider(gain, { gain = it.roundToInt().toFloat() }, Modifier.padding(horizontal = 24.dp), valueRange = -20f..12f, steps = 31,
        onValueChangeFinished = { s.step(SoundEdits.change(s.project, id) { it.copy(gain = gain) }) })
    fun change(f: (Sound) -> Sound) = s.step(SoundEdits.change(s.project, id, f))
    if (!m.recorded) Switch(stringResource(R.string.studio_music_duck), null, m.duck) { on -> change { it.copy(duck = on) } }
    SoundFilters(m.clean, m.voice, { on -> change { it.copy(clean = on) } }) { on -> change { it.copy(voice = on) } }
    val length by produceState(0L, m.file) { value = withContext(Dispatchers.IO) { sources.length(m.file) } }
    for ((label, at) in listOf(R.string.studio_music_from_start to 0L, R.string.studio_music_from_here to s.position)) {
        val placed = SoundEdits.place(s.project, id, at, length)
        if (placed != s.project && (at == 0L || s.position > Edits.SHORTEST)) SheetRow(soundIcon(m), stringResource(label), range(placed.sounds.first { it.id == id }.let { it.at..it.at + it.end - it.start })) { s.step(placed) }
    }
    SheetRow(Icons.Trash, stringResource(if (m.recorded) R.string.voice_remove else R.string.studio_music_remove)) {
        s.step(SoundEdits.remove(s.project, id))
        close()
    }
}

@Composable
private fun AddSheet(editor: VideoEditor, pick: (Int) -> Unit, voice: (() -> Unit)?, close: () -> Unit) {
    Title(stringResource(R.string.studio_add))
    SheetRow(Icons.Photo, stringResource(R.string.studio_record_now), stringResource(R.string.studio_record_detail)) {
        close()
        editor.record()
    }
    SheetRow(Icons.Film, stringResource(R.string.studio_from_phone), stringResource(R.string.studio_from_phone_detail)) { pick(0) }
    SheetRow(Icons.Gallery, stringResource(R.string.studio_add_photo), stringResource(R.string.studio_add_photo_detail)) { pick(1) }
    if (voice != null) SheetRow(Icons.Mic, stringResource(R.string.voice_record), stringResource(R.string.voice_record_detail), onClick = voice)
    SheetRow(Icons.Music, stringResource(R.string.studio_add_audio), stringResource(R.string.studio_add_audio_detail)) { pick(2) }
}

/** [ready] è la stima già fatta: un foglio che cresce mentre si apre resta tagliato in fondo. */
@Composable
internal fun ExportSheet(project: VideoProject, document: Boolean, editor: VideoEditor, sources: Sources, close: () -> Unit, ready: ExportPlan? = null) {
    var light by remember { mutableStateOf(false) }
    val plan by produceState(ready, light, project) { value = withContext(Dispatchers.IO) { ExportPlan.of(project, sources::info, light) } }
    Title(stringResource(R.string.studio_export_title))
    Text(stringResource(R.string.studio_quality), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Segments(listOf(stringResource(R.string.studio_same), stringResource(R.string.studio_lighter)), if (light) 1 else 0) { light = it == 1 }
    // quello che si è spento nelle strisce manca anche nel file
    val tracks = (1..Tracks.last(project)).filter { t -> project.overlays.any { it.track == t } || t == Tracks.SECOND && project.clips.any { it.second != null } }
    val hidden = listOfNotNull(0.takeIf { project.hiddenFirst }) + tracks.filter(project::hidden)
    val muted = (listOfNotNull(0.takeIf { project.mutedFirst }) + tracks.filter { t -> t in project.mutedTracks && project.overlays.any { it.track == t } }).map { stringResource(R.string.over_track, shotLetter(it)) } +
        project.mutedSounds.sorted().map { stringResource(R.string.over_track_sound, it) }
    val off = listOfNotNull(if (hidden.isEmpty()) null else stringResource(R.string.over_export_hidden, hidden.map { stringResource(R.string.over_track, shotLetter(it)) }.joinToString(", ")),
        if (muted.isEmpty()) null else stringResource(R.string.over_export_muted, muted.joinToString(", ")))
    for (note in off) Text(note, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
    val p = plan
    if (p != null) {
        Note(stringResource(R.string.studio_export_detail, clock(project.length), Formats.size(p.bytes)))
        if (p.plainCut) Note(stringResource(R.string.studio_export_plain))
        if (p.losesHdr) Text(stringResource(R.string.studio_export_hdr), Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
        Button({
            close()
            editor.export(project, light)
        }, Modifier.heightIn(min = 48.dp), enabled = p != null) { Text(stringResource(R.string.studio_export)) }
    }
    if (!document) SheetRow(Icons.Document, stringResource(R.string.videodoc_save_as), stringResource(R.string.videodoc_save_as_detail)) {
        close()
        editor.saveAsDocument(project)
    }
}
