package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.PairLookOptions
import net.maxeo.casadoc.ui.SheetRow
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.ExportPlan
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProjects
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditorSheet(
    sheet: Sheet, s: EditorSession, editor: VideoEditor, preview: MontagePreview, sources: Sources, say: (UiText) -> Unit, seek: (Long) -> Unit,
    open: (Sheet) -> Unit, pick: (Int) -> Unit, close: () -> Unit,
) = ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
    DarkSheetIcons()
    Column(Modifier.then(if (sheet is Sheet.Pair) Modifier.fillMaxHeight(.60f) else Modifier)
        .verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) {
        when (sheet) {
            Sheet.Zoom -> ZoomSheet(s, close)
            is Sheet.Effects -> EffectsSheet(sheet, s, close)
            is Sheet.Cut -> CutSheet(sheet.clip, s, say, close)
            is Sheet.Text -> TextSheet(sheet.id, s, say, close)
            is Sheet.Pair -> PairSheet(sheet.clip, s, sources, say, close)
            Sheet.Audio -> AudioSheet(s, open, pick)
            is Sheet.Music -> MusicSheet(sheet.id, s, sources, close)
            Sheet.Add -> AddSheet(editor, pick, close)
            Sheet.Export -> ExportSheet(s, editor, sources, close)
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
private fun Tile(label: String, on: Boolean, tint: Color, modifier: Modifier, picture: @Composable () -> Unit = {}, onClick: () -> Unit) =
    Surface(onClick, modifier.heightIn(min = 88.dp).then(if (on) Modifier.border(3.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp)) else Modifier),
        shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Surface(Modifier.fillMaxWidth().height(44.dp), color = tint, content = picture)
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

/** Un colore che ricorda l'effetto, per la casella. */
private fun EffectKind.tint() = when (this) {
    EffectKind.GRAY -> Color(0xFF8A8A8A)
    EffectKind.SEPIA -> Color(0xFFA9845A)
    EffectKind.BRIGHTER -> Color(0xFFE9E1B8)
    EffectKind.VIVID -> Color(0xFF2FA86B)
    EffectKind.FILM -> Color(0xFF8D7B62)
    EffectKind.BLUR -> Color(0xFF9CB7C9)
}

@Composable
private fun EffectsSheet(sheet: Sheet.Effects, s: EditorSession, close: () -> Unit) {
    val run = sheet.run
    val target = run?.let { it.start..it.end } ?: s.target
    Title(stringResource(R.string.studio_effects))
    Note(stringResource(R.string.studio_applies, range(target)))
    Grid(EffectKind.entries, 3) { k, m ->
        Tile(stringResource(effectName(k)), run?.kind == k, k.tint(), m) {
            if (run != null) s.step(Edits.changeEffect(s.project, run, k))
            else {
                s.step(Edits.effect(s.project, target.first, target.last, k))
                s.position = s.position.coerceIn(target.first, maxOf(target.first, target.last - 100_000))
            }
            s.clear()
            close()
        }
    }
    if (run != null) SheetRow(Icons.Trash, stringResource(R.string.studio_fx_remove)) {
        s.step(Edits.changeEffect(s.project, run, null))
        close()
    }
}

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
private fun PairSheet(clip: Int, s: EditorSession, sources: Sources, say: (UiText) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val second = s.project.clips.getOrNull(clip)?.second ?: return
    val adjust = remember(s, clip) { PairAdjustment(s, clip) }
    val look = adjust.current ?: return
    DisposableEffect(adjust) { onDispose { adjust.finish() } }
    Title(stringResource(R.string.studio_two_views))
    if (second.moves.isNotEmpty()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(stringResource(R.string.pair_recorded_moves), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            TextButton(
                onClick = {
                    adjust.finish()
                    s.step(Edits.second(s.project, clip) { it.copy(look = look, moves = emptyList()) })
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.pair_remove_moves)) }
        }
    }
    Note(stringResource(R.string.studio_pair_note))
    val names = mapOf(PairLayout.INSET to R.string.studio_pair_inset, PairLayout.HALVES to R.string.studio_pair_halves, PairLayout.FIRST to R.string.studio_pair_first, PairLayout.SECOND to R.string.studio_pair_second)
    Grid(PairLayout.entries, 4) { l, m ->
        Tile(stringResource(names.getValue(l)), look.layout == l, MaterialTheme.colorScheme.surfaceContainer, m, { LayoutPicture(l) }) {
            adjust.apply(look.copy(layout = l))
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        PairLookOptions(look, { adjust.apply(it) }, { adjust.apply(it, live = true) }, { adjust.finish() })
    }
    SheetRow(FlipIcon, stringResource(R.string.studio_swap), stringResource(R.string.studio_swap_detail)) {
        adjust.flip()
    }
    SheetRow(SplitIcon, stringResource(R.string.studio_separate), stringResource(R.string.studio_separate_detail)) {
        scope.launch {
            val file = s.project.clips.getOrNull(clip)?.second?.file ?: return@launch
            val length = withContext(Dispatchers.IO) { sources.length(file) }
            val next = Edits.separate(s.project, clip, length) { VideoProjects.newId() }
            if (next == s.project) say(UiText(R.string.studio_cannot_separate))
            else {
                s.step(next)
                say(UiText(R.string.studio_separated))
            }
            close()
        }
    }
    Note(stringResource(R.string.studio_pair_split_note))
}

/** La disposizione in piccolo, con un colore per ripresa. */
@Composable
private fun LayoutPicture(layout: PairLayout) {
    val first = MaterialTheme.colorScheme.primary
    val second = MaterialTheme.colorScheme.tertiary
    Canvas(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 6.dp)) {
        drawRect(if (layout == PairLayout.SECOND) second else first)
        when (layout) {
            PairLayout.HALVES -> drawRect(second, Offset(size.width / 2, 0f), Size(size.width / 2, size.height))
            PairLayout.INSET -> drawRect(second, Offset(size.width * .60f, size.height * .12f), Size(size.width * .32f, size.height * .45f))
            else -> Unit
        }
    }
}

@Composable
private fun AudioSheet(s: EditorSession, open: (Sheet) -> Unit, pick: (Int) -> Unit) {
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
    var gain by remember { mutableFloatStateOf(sound.gain) }
    val db = gain.roundToInt()
    Text(stringResource(R.string.studio_volume) + "  " + stringResource(R.string.studio_db, (if (db > 0) "+" else "") + db), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Slider(gain, { gain = it.roundToInt().toFloat() }, Modifier.padding(horizontal = 24.dp), valueRange = -20f..12f, steps = 31,
        onValueChangeFinished = { change { it.copy(gain = gain) } })
    Switch(stringResource(R.string.studio_clean), stringResource(R.string.studio_clean_detail), sound.clean) { on -> change { it.copy(clean = on) } }
    Switch(stringResource(R.string.studio_voice), stringResource(R.string.studio_voice_detail), sound.voice) { on -> change { it.copy(voice = on) } }
    Switch(stringResource(R.string.studio_mute), stringResource(R.string.studio_mute_detail), sound.muted) { on -> change { it.copy(muted = on) } }
    val music = s.project.sounds
    if (music.isEmpty()) SheetRow(Icons.Music, stringResource(R.string.studio_music), stringResource(R.string.studio_music_detail)) { pick(2) }
    else for (m in music) SheetRow(Icons.Music, stringResource(R.string.studio_music), s.nameOf(m.file)) { open(Sheet.Music(m.id)) }
}

@Composable
private fun MusicSheet(id: String, s: EditorSession, sources: Sources, close: () -> Unit) {
    val m = s.project.sounds.find { it.id == id } ?: return
    Title(stringResource(R.string.studio_music))
    Note(s.nameOf(m.file) + " · " + range(m.at..m.at + m.end - m.start))
    var gain by remember(id) { mutableFloatStateOf(m.gain) }
    val db = gain.roundToInt()
    Text(stringResource(R.string.studio_music_volume) + "  " + stringResource(R.string.studio_db, (if (db > 0) "+" else "") + db), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Slider(gain, { gain = it.roundToInt().toFloat() }, Modifier.padding(horizontal = 24.dp), valueRange = -20f..12f, steps = 31,
        onValueChangeFinished = { s.step(Edits.changeSound(s.project, id) { it.copy(gain = gain) }) })
    Switch(stringResource(R.string.studio_music_duck), null, m.duck) { on -> s.step(Edits.changeSound(s.project, id) { it.copy(duck = on) }) }
    val length by produceState(0L, m.file) { value = withContext(Dispatchers.IO) { sources.length(m.file) } }
    for ((label, at) in listOf(R.string.studio_music_from_start to 0L, R.string.studio_music_from_here to s.position)) {
        val placed = Edits.placeSound(s.project, id, at, length)
        if (placed != s.project && (at == 0L || s.position > Edits.SHORTEST)) SheetRow(Icons.Music, stringResource(label), range(placed.sounds.first { it.id == id }.let { it.at..it.at + it.end - it.start })) { s.step(placed) }
    }
    SheetRow(Icons.Trash, stringResource(R.string.studio_music_remove)) {
        s.step(Edits.removeSound(s.project, id))
        close()
    }
}

@Composable
private fun AddSheet(editor: VideoEditor, pick: (Int) -> Unit, close: () -> Unit) {
    Title(stringResource(R.string.studio_add))
    SheetRow(Icons.Photo, stringResource(R.string.studio_record_now), stringResource(R.string.studio_record_detail)) {
        close()
        editor.record()
    }
    SheetRow(Icons.Film, stringResource(R.string.studio_from_phone), stringResource(R.string.studio_from_phone_detail)) { pick(0) }
    SheetRow(Icons.Gallery, stringResource(R.string.studio_add_photo), stringResource(R.string.studio_add_photo_detail)) { pick(1) }
    SheetRow(Icons.Music, stringResource(R.string.studio_add_audio), stringResource(R.string.studio_add_audio_detail)) { pick(2) }
}

@Composable
private fun ExportSheet(s: EditorSession, editor: VideoEditor, sources: Sources, close: () -> Unit) {
    var light by remember { mutableStateOf(false) }
    val plan by produceState<ExportPlan?>(null, light, s.project) { value = withContext(Dispatchers.IO) { ExportPlan.of(s.project, sources::info, light) } }
    val context = LocalContext.current
    Title(stringResource(R.string.studio_export_title))
    Text(stringResource(R.string.studio_quality), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Segments(listOf(stringResource(R.string.studio_same), stringResource(R.string.studio_lighter)), if (light) 1 else 0) { light = it == 1 }
    val p = plan
    if (p != null) {
        Note(stringResource(R.string.studio_export_detail, clock(s.project.length), Formats.size(p.bytes)))
        if (p.plainCut) Note(stringResource(R.string.studio_export_plain))
        if (p.losesHdr) Text(stringResource(R.string.studio_export_hdr), Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
        Button({
            close()
            editor.export(context, light)
        }, Modifier.heightIn(min = 48.dp), enabled = p != null) { Text(stringResource(R.string.studio_export)) }
    }
    if (!s.document) SheetRow(Icons.Document, stringResource(R.string.videodoc_save_as), stringResource(R.string.videodoc_save_as_detail)) {
        close()
        editor.saveAsDocument()
    }
}
