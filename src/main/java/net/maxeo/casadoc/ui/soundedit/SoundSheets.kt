package net.maxeo.casadoc.ui.soundedit

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.SoundDesk
import net.maxeo.casadoc.SoundSession
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.soundedit.SoundChapters
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundCommands.CLEAN
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_IN
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_OUT
import net.maxeo.casadoc.soundedit.SoundCommands.GAIN
import net.maxeo.casadoc.soundedit.SoundCommands.INDEX
import net.maxeo.casadoc.soundedit.SoundCommands.PIECE
import net.maxeo.casadoc.soundedit.SoundCommands.VOICE
import net.maxeo.casadoc.soundedit.SoundEdits
import net.maxeo.casadoc.soundedit.SoundExport
import net.maxeo.casadoc.soundedit.SoundPiece
import net.maxeo.casadoc.ui.studio.DarkSheetIcons
import net.maxeo.casadoc.ui.studio.FadeRows
import net.maxeo.casadoc.ui.studio.Note
import net.maxeo.casadoc.ui.studio.Switch
import net.maxeo.casadoc.ui.studio.Title
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.ui.studio.detail
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import net.maxeo.casadoc.video.SaveFormat
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(close: () -> Unit, content: @Composable () -> Unit) =
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        DarkSheetIcons()
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) { content() }
    }

/** Un pezzo: dove sta, il volume, le sfumature e i filtri. */
@Composable
internal fun PieceSheet(s: SoundSession, piece: SoundPiece, close: () -> Unit) = Sheet(close) {
    val index = s.project.pieces.indexOfFirst { it.id == piece.id }
    Title(stringResource(R.string.sound_piece_of, index + 1, s.project.pieces.size))
    Note(stringResource(R.string.sound_piece_source, if (piece.file == s.work.file) s.work.title else piece.file.name, clock(piece.start), clock(piece.end)))
    if (s.project.pieces.size > 1) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ s.run(SoundCommands.move(PIECE of piece.id, INDEX of index - 1)) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = index > 0) { Text(stringResource(R.string.sound_move_before)) }
        OutlinedButton({ s.run(SoundCommands.move(PIECE of piece.id, INDEX of index + 1)) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = index < s.project.pieces.lastIndex) { Text(stringResource(R.string.sound_move_after)) }
    }
    var gain by remember(piece.id, piece.gain) { mutableFloatStateOf(piece.gain) }
    val db = gain.roundToInt()
    val volume = stringResource(R.string.studio_volume)
    Text(volume + "  " + stringResource(R.string.studio_db, (if (db > 0) "+" else "") + db), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
    Slider(gain, { gain = it.roundToInt().toFloat() }, Modifier.padding(horizontal = 24.dp).semantics { contentDescription = volume }, valueRange = SoundEdits.GAIN, steps = 31,
        onValueChangeFinished = { s.run(SoundCommands.volume(PIECE of piece.id, GAIN of gain)) })
    FadeRows(stringResource(R.string.video_fade_in), null, piece.fadeIn) { s.run(SoundCommands.fades(PIECE of piece.id, FADE_IN of it)) }
    FadeRows(stringResource(R.string.video_fade_out), null, piece.fadeOut) { s.run(SoundCommands.fades(PIECE of piece.id, FADE_OUT of it)) }
    Switch(stringResource(R.string.studio_clean), stringResource(R.string.studio_clean_detail), piece.clean) { s.run(SoundCommands.filters(PIECE of piece.id, CLEAN of it)) }
    Switch(stringResource(R.string.studio_voice), stringResource(R.string.studio_voice_detail), piece.voice) { s.run(SoundCommands.filters(PIECE of piece.id, VOICE of it)) }
}

/** Com'è fatto il file nuovo: il formato, il nome, quanto pesa, e che cosa dell'originale non ci sta. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SaveSoundSheet(s: SoundSession, desk: SoundDesk, close: () -> Unit, save: (SaveFormat, String?) -> Unit) = Sheet(close) {
    val formats = remember { SoundExport.formats() }
    var format by remember { mutableStateOf(SoundExport.like(s.work.file)) }
    val project = s.project
    val proposed by produceState<String?>(null, format) { value = withContext(Dispatchers.IO) { runCatching { desk.named(s.work, format) }.getOrDefault(s.work.title) } }
    var typed by remember { mutableStateOf<String?>(null) }
    val bytes by produceState<Long?>(null, format, project) {
        value = null
        value = withContext(Dispatchers.IO) { runCatching { desk.mix(project, exact = false).let { SoundExport.bytes(format, project.length, it.rate, it.channels) } }.getOrNull() }
    }
    val chapters = remember(project) { SoundChapters.of(project, s.work.chapters).isNotEmpty() }

    Title(stringResource(R.string.saveas_title))
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) {
        for (f in formats) FilterChip(f == format, { format = f }, { Text(f.extension.uppercase()) }, Modifier.heightIn(min = 48.dp))
    }
    Note(stringResource(format.detail))
    OutlinedTextField(typed ?: proposed.orEmpty(), { typed = it.take(CasadocFormat.MAX_TITLE) }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), label = { Text(stringResource(R.string.common_name)) }, suffix = { Text(".${format.extension}") }, singleLine = true)
    Note(bytes?.let { stringResource(R.string.sound_save_detail, clock(project.length), Formats.size(it)) } ?: stringResource(R.string.photoedit_weighing))
    if (format == SaveFormat.WAV) Note(stringResource(R.string.sound_wav_plain)) else if (chapters) Note(stringResource(if (format == SaveFormat.M4A) R.string.sound_chapters_kept else R.string.sound_chapters_elsewhere))
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.End) {
        Button({ save(format, typed?.trim()?.takeIf { it.isNotEmpty() && it != proposed }) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.common_save)) }
    }
}
