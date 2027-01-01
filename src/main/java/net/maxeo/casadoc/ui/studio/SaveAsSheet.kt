package net.maxeo.casadoc.ui.studio

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.studio.SaveEstimate
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.studio.abilities
import net.maxeo.casadoc.ui.window.ModalBottomSheet
import net.maxeo.casadoc.video.SaveAbilities
import net.maxeo.casadoc.video.SaveChoice
import net.maxeo.casadoc.video.SaveFormat
import net.maxeo.casadoc.video.SaveGroup
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoCodec
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneEdits
import net.maxeo.casadoc.video.exchange.LossKind

private val SaveGroup.label get() = when (this) {
    SaveGroup.VIDEO -> R.string.saveas_video
    SaveGroup.SOUND -> R.string.saveas_sound
    SaveGroup.PROJECT -> R.string.saveas_project
}

/** Le sigle sono uguali in tutte le lingue. */
private val SaveFormat.label get() = when (this) {
    SaveFormat.MP4_SMALL -> R.string.saveas_mp4_small
    SaveFormat.CASADOC -> R.string.videodoc_name
    SaveFormat.XMEML -> R.string.saveas_xmeml
    SaveFormat.FCPXML -> R.string.saveas_fcpxml
    SaveFormat.OTIO -> R.string.saveas_otio
    else -> null
}

internal val SaveFormat.detail get() = when (this) {
    SaveFormat.MP4 -> R.string.saveas_mp4_detail
    SaveFormat.MP4_SMALL -> R.string.saveas_mp4_small_detail
    SaveFormat.MKV -> R.string.saveas_mkv_detail
    SaveFormat.WEBM -> R.string.saveas_webm_detail
    SaveFormat.GIF -> R.string.saveas_gif_detail
    SaveFormat.M4A -> R.string.saveas_m4a_detail
    SaveFormat.MP3 -> R.string.saveas_mp3_detail
    SaveFormat.OPUS -> R.string.saveas_opus_detail
    SaveFormat.FLAC -> R.string.saveas_flac_detail
    SaveFormat.WAV -> R.string.saveas_wav_detail
    SaveFormat.CASADOC -> R.string.videodoc_save_as_detail
    SaveFormat.XMEML -> R.string.saveas_xmeml_detail
    SaveFormat.FCPXML -> R.string.saveas_fcpxml_detail
    SaveFormat.OTIO -> R.string.saveas_otio_detail
}

internal val LossKind.label get() = when (this) {
    LossKind.EFFECTS -> R.string.saveas_loss_effects
    LossKind.COLORS -> R.string.saveas_loss_colors
    LossKind.GREEN_SCREEN -> R.string.saveas_loss_green_screen
    LossKind.KEEP -> R.string.keep_loss
    LossKind.MOVES -> R.string.saveas_loss_moves
    LossKind.FRAME_STYLE -> R.string.saveas_loss_frame_style
    LossKind.SLANTED_SPLIT -> R.string.saveas_loss_slanted_split
    LossKind.COMPOSITE -> R.string.saveas_loss_composite
    LossKind.TURN -> R.string.saveas_loss_turn
    LossKind.SPEED -> R.string.saveas_loss_speed
    LossKind.FADES -> R.string.saveas_loss_fades
    LossKind.FRAME_EDITS -> R.string.saveas_loss_frame_edits
    LossKind.TEXT_STYLE -> R.string.saveas_loss_text_style
    LossKind.TRANSITION_KIND -> R.string.saveas_loss_transition_kind
    LossKind.TRANSITION_SHORTENED -> R.string.saveas_loss_transition_shortened
    LossKind.TRANSITION_DROPPED -> R.string.saveas_loss_transition_dropped
    LossKind.VOICE -> R.string.saveas_loss_voice
    LossKind.DUCKING -> R.string.saveas_loss_ducking
    LossKind.VOLUME_LIMITED -> R.string.saveas_loss_volume_limited
    LossKind.VOLUME -> R.string.saveas_loss_volume
    LossKind.POSITION -> R.string.saveas_loss_position
    LossKind.TITLES -> R.string.saveas_loss_titles
    LossKind.VARIABLE_RATE -> R.string.saveas_loss_variable_rate
    LossKind.MISSING_FILES -> R.string.saveas_loss_missing_files
}

/** «Salva come…» aperto da un menu, sopra qualunque schermata. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SaveAsHost(model: AppViewModel) {
    val editor = model.videoEditor
    val asked = editor.savingAs ?: return
    // il documento può essere tornato sotto chiave
    if (asked.document && model.closed(asked.folder)) return LaunchedEffect(asked) { editor.savingAs = null }
    val close = { editor.savingAs = null }
    ModalBottomSheet(close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 16.dp)) { SaveAsSheet(asked.project, asked.document, editor, asked.sources, close, asked.ready) }
    }
}

/** Che cosa fare del montaggio: un video, il suo audio o il progetto. [ready] è la stima già fatta: un foglio che cresce mentre si apre resta tagliato in fondo. */
@Composable
internal fun SaveAsSheet(project: VideoProject, document: Boolean, editor: VideoEditor, sources: Sources, close: () -> Unit, ready: SaveEstimate? = null) {
    val context = LocalContext.current.applicationContext
    var choice by remember { mutableStateOf(ready?.choice ?: SaveChoice()) }
    val known by produceState(ready, choice, project) { if (value?.choice != choice) value = withContext(Dispatchers.IO) { SaveEstimate.of(context, project, choice, sources) } }
    val estimate = known?.takeIf { it.choice == choice }
    val heard = known?.heard == true
    val format = choice.format
    fun choose(f: SaveFormat) {
        // dall'MP4 compatto all'MKV si resta compatti
        choice = choice.copy(format = f, compact = if (f == SaveFormat.MP4_SMALL) true else if (f == SaveFormat.MP4) false else choice.compact)
    }

    Title(stringResource(R.string.saveas_title))
    val groups = SaveGroup.entries.filter { it != SaveGroup.SOUND || heard }
    fun open(g: SaveGroup) { if (g != format.group) choose(abilities.formats(g, heard, document).first()) }
    // coi caratteri grandi in un terzo di riga una parola si spezzerebbe
    if (LocalDensity.current.fontScale > 1.3f) Chips { for (g in groups) FilterChip(g == format.group, { open(g) }, { Text(stringResource(g.label)) }, Modifier.heightIn(min = 48.dp)) }
    else Segments(groups.map { stringResource(it.label) }, groups.indexOf(format.group)) { open(groups[it]) }
    val formats = abilities.formats(format.group, heard, document)
    Chips {
        for (f in formats) FilterChip(f == format, { choose(f) }, { Text(f.label?.let { stringResource(it) } ?: f.extension.uppercase()) }, Modifier.heightIn(min = 48.dp), enabled = SaveAbilities.fits(f, project))
    }
    if (formats.any { !SaveAbilities.fits(it, project) }) Note(stringResource(R.string.saveas_gif_long, clock(SaveFormat.GIF_LONGEST)))
    Note(stringResource(format.detail))
    if (format.played) {
        if (format == SaveFormat.MKV && VideoCodec.H265 in abilities.codecs) Switch(stringResource(R.string.saveas_compact), stringResource(R.string.saveas_mp4_small_detail), choice.compact) { choice = choice.copy(compact = it) }
        Text(stringResource(R.string.studio_quality), Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
        Segments(listOf(stringResource(R.string.studio_same), stringResource(R.string.studio_lighter)), if (choice.light) 1 else 0) { choice = choice.copy(light = it == 1) }
    }
    if (format.group != SaveGroup.PROJECT) for (note in turnedOff(project, format)) Warning(note)

    if (ZoneEdits.any(project)) {
        if (format.exchange != null) Warning(stringResource(R.string.zones_exchange)) else if (format == SaveFormat.CASADOC) Warning(stringResource(R.string.zones_document))
    }

    // il foglio non deve cambiare altezza a ogni scelta: finché si rifanno i conti il posto resta
    val plan = estimate?.plan
    val size = if (estimate == null) stringResource(R.string.photoedit_weighing) else if (format.exchange != null) stringResource(R.string.saveas_zip, Formats.size(estimate.bytes))
        else stringResource(R.string.studio_export_detail, clock(project.length), Formats.size(estimate.bytes))
    if (estimate?.possible == false) Warning(stringResource(R.string.studio_export_failed)) else Text(size, Modifier.padding(horizontal = 24.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (plan?.plainCut == true) Note(stringResource(R.string.studio_export_plain))
    estimate?.shrunk?.let { (w, h) -> Warning(stringResource(R.string.saveas_smaller, "$w × $h")) }
    if (plan?.losesHdr == true) Warning(stringResource(R.string.studio_export_hdr))
    val losses = estimate?.exchange?.losses.orEmpty()
    if (losses.isNotEmpty()) {
        Text(stringResource(R.string.saveas_losses), Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp), style = MaterialTheme.typography.titleSmall)
        for (l in losses) Text("• " + stringResource(l.kind.label) + if (l.count > 1) " (${Formats.number(l.count.toLong())})" else "", Modifier.padding(horizontal = 24.dp, vertical = 3.dp), style = MaterialTheme.typography.bodyMedium)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
        Button({
            close()
            editor.save(project, choice)
        }, Modifier.heightIn(min = 48.dp), enabled = estimate?.possible == true) { Text(stringResource(R.string.common_save)) }
    }
}

/** Pulsanti uno dopo l'altro, che vanno a capo. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(content: @Composable () -> Unit) = FlowRow(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(8.dp), Arrangement.spacedBy(8.dp)) { content() }

@Composable
private fun Warning(text: String) = Text(text, Modifier.padding(horizontal = 24.dp, vertical = 6.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)

/** Quello che si è spento nelle strisce manca anche nel file. */
@Composable
private fun turnedOff(project: VideoProject, format: SaveFormat): List<String> {
    val tracks = (1..Tracks.last(project)).filter { t -> project.overlays.any { it.track == t } || t == Tracks.SECOND && project.clips.any { it.second != null } }
    val hidden = if (format.group == SaveGroup.SOUND) emptyList() else listOfNotNull(0.takeIf { project.hiddenFirst }) + tracks.filter(project::hidden)
    val muted = if (format == SaveFormat.GIF) emptyList() else (listOfNotNull(0.takeIf { project.mutedFirst }) + tracks.filter { t -> t in project.mutedTracks && project.overlays.any { it.track == t } }).map { stringResource(R.string.over_track, shotLetter(it)) } +
        project.mutedSounds.sorted().map { stringResource(R.string.over_track_sound, it) }
    return listOfNotNull(if (hidden.isEmpty()) null else stringResource(R.string.over_export_hidden, hidden.map { stringResource(R.string.over_track, shotLetter(it)) }.joinToString(", ")),
        if (muted.isEmpty()) null else stringResource(R.string.over_export_muted, muted.joinToString(", ")))
}
