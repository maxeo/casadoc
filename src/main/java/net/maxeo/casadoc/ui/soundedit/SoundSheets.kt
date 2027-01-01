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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.R
import net.maxeo.casadoc.SoundDesk
import net.maxeo.casadoc.SoundSession
import net.maxeo.casadoc.commands.Command
import net.maxeo.casadoc.commands.Given
import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.soundedit.SoundBed
import net.maxeo.casadoc.soundedit.SoundChapters
import net.maxeo.casadoc.soundedit.SoundCommands
import net.maxeo.casadoc.soundedit.SoundCommands.BASS
import net.maxeo.casadoc.soundedit.SoundCommands.CLEAN
import net.maxeo.casadoc.soundedit.SoundCommands.DUCK
import net.maxeo.casadoc.soundedit.SoundCommands.END
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_IN
import net.maxeo.casadoc.soundedit.SoundCommands.FADE_OUT
import net.maxeo.casadoc.soundedit.SoundCommands.GAIN
import net.maxeo.casadoc.soundedit.SoundCommands.INDEX
import net.maxeo.casadoc.soundedit.SoundCommands.LEVEL
import net.maxeo.casadoc.soundedit.SoundCommands.LOUD
import net.maxeo.casadoc.soundedit.SoundCommands.MID
import net.maxeo.casadoc.soundedit.SoundCommands.PIECE
import net.maxeo.casadoc.soundedit.SoundCommands.PLACE
import net.maxeo.casadoc.soundedit.SoundCommands.REPEAT
import net.maxeo.casadoc.soundedit.SoundCommands.SKIP
import net.maxeo.casadoc.soundedit.SoundCommands.SPEED
import net.maxeo.casadoc.soundedit.SoundCommands.TREBLE
import net.maxeo.casadoc.soundedit.SoundCommands.VOICE
import net.maxeo.casadoc.soundedit.SoundCommands.WHERE
import net.maxeo.casadoc.soundedit.SoundEdits
import net.maxeo.casadoc.soundedit.SoundExport
import net.maxeo.casadoc.soundedit.SoundPiece
import net.maxeo.casadoc.soundedit.SoundWork
import net.maxeo.casadoc.ui.studio.DarkSheetIcons
import net.maxeo.casadoc.ui.studio.Note
import net.maxeo.casadoc.ui.studio.Switch
import net.maxeo.casadoc.ui.studio.Title
import net.maxeo.casadoc.ui.studio.clock
import net.maxeo.casadoc.ui.studio.detail
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import net.maxeo.casadoc.video.Fades
import net.maxeo.casadoc.video.SaveFormat
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Sheet(close: () -> Unit, content: @Composable () -> Unit) =
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        DarkSheetIcons()
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) { content() }
    }

/** Un pezzo: dove sta, e com'è regolato. Con [piece] null è tutto l'audio. */
@Composable
internal fun PieceSheet(s: SoundSession, piece: SoundPiece?, close: () -> Unit) = Sheet(close) {
    val pieces = s.project.pieces
    val all = if (piece != null) listOf(piece) else pieces.filterNot { it.quiet }
    val one = all.first()
    val index = pieces.indexOf(piece)
    fun set(command: Command<SoundWork>, vararg given: Given) = s.run(if (piece == null) command(*given) else command(WHERE of piece.id, *given))
    if (piece == null) {
        Title(stringResource(R.string.sound_overview))
        if (pieces.size > 1) Note(stringResource(R.string.sound_whole_detail))
        if (all.any { !it.like(one) }) Note(stringResource(R.string.sound_mixed))
    } else {
        Title(stringResource(R.string.sound_piece_of, index + 1, pieces.size))
        Note(if (piece.quiet) stringResource(R.string.sound_quiet) else stringResource(R.string.sound_piece_source, if (piece.file == s.work.file) s.work.title else piece.file.name, clock(piece.start), clock(piece.end)))
        if (pieces.size > 1) Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ s.run(SoundCommands.move(PIECE of piece.id, INDEX of index - 1)) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = index > 0) { Text(stringResource(R.string.sound_move_before)) }
            OutlinedButton({ s.run(SoundCommands.move(PIECE of piece.id, INDEX of index + 1)) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = index < pieces.lastIndex) { Text(stringResource(R.string.sound_move_after)) }
        }
        if (piece.quiet) {
            Dial(stringResource(R.string.studio_duration), piece.length / 1e6f, .1f..maxOf(10f, piece.length / 1e6f), .1f, seconds) { s.run(SoundCommands.trim(PIECE of piece.id, END of piece.start + micros(it))) }
            return@Sheet
        }
    }
    Dial(stringResource(R.string.audio_speed), one.speed, SoundEdits.SPEED, .05f, { figure(it) + "×" }) { set(SoundCommands.speed, SPEED of it) }
    Dial(stringResource(R.string.studio_volume), one.gain, SoundEdits.GAIN, 1f, decibels) { set(SoundCommands.volume, GAIN of it) }
    Switch(stringResource(R.string.sound_level), stringResource(R.string.sound_level_detail), one.level) { set(SoundCommands.filters, LEVEL of it) }
    Dial(stringResource(R.string.sound_bass), one.bass, SoundEdits.TONE, 1f, decibels) { set(SoundCommands.tone, BASS of it) }
    Dial(stringResource(R.string.sound_mid), one.mid, SoundEdits.TONE, 1f, decibels) { set(SoundCommands.tone, MID of it) }
    Dial(stringResource(R.string.sound_treble), one.treble, SoundEdits.TONE, 1f, decibels) { set(SoundCommands.tone, TREBLE of it) }
    val last = piece ?: pieces.last()
    val longest = Fades.MAX / 1e6f
    Dial(stringResource(R.string.video_fade_in), (piece ?: pieces.first()).fadeIn / 1e6f, 0f..longest, .1f, seconds) { set(SoundCommands.fades, FADE_IN of micros(it)) }
    Dial(stringResource(R.string.video_fade_out), last.fadeOut / 1e6f, 0f..longest, .1f, seconds) { set(SoundCommands.fades, FADE_OUT of micros(it)) }
    Switch(stringResource(R.string.studio_clean), stringResource(R.string.studio_clean_detail), one.clean) { set(SoundCommands.filters, CLEAN of it) }
    Switch(stringResource(R.string.studio_voice), stringResource(R.string.studio_voice_detail), one.voice) { set(SoundCommands.filters, VOICE of it) }
}

private val decibels: @Composable (Float) -> String = { v -> stringResource(R.string.studio_db, (if (v.roundToInt() > 0) "+" else "") + v.roundToInt()) }
private val seconds: @Composable (Float) -> String = { stringResource(R.string.studio_seconds, figure(it)) }

/** I secondi di un cursore, che va a decimi, in microsecondi. */
private fun micros(seconds: Float) = (seconds * 10).roundToInt() * 100_000L

/** Quello che si sente sotto a tutto. */
@Composable
internal fun BedSheet(s: SoundSession, bed: SoundBed, close: () -> Unit) = Sheet(close) {
    fun set(vararg given: Given) = s.run(SoundCommands.bedSet(*given))
    Title(stringResource(R.string.sound_bed))
    Note(stringResource(R.string.sound_bed_starts, bed.file.name, clock(bed.at)))
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp)) {
        OutlinedButton({ set(PLACE of 0L) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = bed.at > 0) { Text(stringResource(R.string.studio_music_from_start)) }
        OutlinedButton({ set(PLACE of s.position) }, Modifier.weight(1f).heightIn(min = 48.dp), enabled = bed.at != s.position && s.position < s.project.length) { Text(stringResource(R.string.studio_music_from_here)) }
    }
    Dial(stringResource(R.string.studio_volume), bed.gain, SoundEdits.GAIN, 1f, decibels) { set(LOUD of it) }
    Switch(stringResource(R.string.studio_music_duck), null, bed.duck) { set(DUCK of it) }
    Switch(stringResource(R.string.sound_bed_repeat), null, bed.repeat) { set(REPEAT of it) }
    val longest = Fades.MAX / 1e6f
    Dial(stringResource(R.string.video_fade_in), bed.fadeIn / 1e6f, 0f..longest, .1f, seconds) { set(FADE_IN of micros(it)) }
    Dial(stringResource(R.string.video_fade_out), bed.fadeOut / 1e6f, 0f..longest, .1f, seconds) { set(FADE_OUT of micros(it)) }
    val far = minOf(60L, bed.total / 1_000_000 - 1)
    if (far > 0) Dial(stringResource(R.string.sound_bed_skip), minOf(bed.skip / 1e6f, far.toFloat()), 0f..far.toFloat(), .5f, seconds) { set(SKIP of micros(it)) }
    OutlinedButton({
        close()
        s.run(SoundCommands.bedRemove())
    }, Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp).heightIn(min = 48.dp)) { Text(stringResource(R.string.sound_bed_remove)) }
}

/** Quanto silenzio mettere dov'è l'indicatore. */
@Composable
internal fun SilenceSheet(close: () -> Unit, add: (Long) -> Unit) = Sheet(close) {
    var length by remember { mutableFloatStateOf(1f) }
    Title(stringResource(R.string.sound_quiet_add))
    Note(stringResource(R.string.sound_quiet_detail))
    Dial(stringResource(R.string.studio_duration), length, .1f..10f, .1f, seconds, live = { length = it }) {}
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), Arrangement.End) { Button({ add(micros(length)) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_add)) } }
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
