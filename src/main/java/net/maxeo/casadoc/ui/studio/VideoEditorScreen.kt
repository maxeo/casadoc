@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui.studio

import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.media.AudioManager
import android.view.SurfaceView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.withResumed
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Tool
import net.maxeo.casadoc.VideoEditor
import net.maxeo.casadoc.files.PickKind
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.studio.DuckCurves
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.ui.LocalRaised
import net.maxeo.casadoc.ui.CasadocTheme
import net.maxeo.casadoc.ui.IconAction
import net.maxeo.casadoc.ui.Icons
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.ui.LocalReserved
import net.maxeo.casadoc.ui.NameDialog
import net.maxeo.casadoc.ui.developer.PreviewDataLine
import net.maxeo.casadoc.ui.edit.TopBackHandler
import net.maxeo.casadoc.ui.rememberMicrophone
import net.maxeo.casadoc.ui.files.FilePickerActivity
import net.maxeo.casadoc.ui.files.JobCard
import net.maxeo.casadoc.ui.files.PickFiles
import net.maxeo.casadoc.ui.files.PickRequest
import net.maxeo.casadoc.video.Captions
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.Tracks
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.PatchEdits
import net.maxeo.casadoc.video.ZoneEdits
import java.io.File
import kotlin.math.roundToInt

/** Che cosa si sta scegliendo col selettore di file. */
private enum class Picking { VIDEO, PHOTO, AUDIO, FIND, CAPTIONS }

/** I fogli dal basso dell'editor. */
internal sealed interface Sheet {
    data object Zoom : Sheet
    data object Shape : Sheet
    /** Come comincia e come finisce il video. */
    data object Ends : Sheet
    data class Cut(val clip: Int) : Sheet
    data class Text(val id: String?) : Sheet
    data object Audio : Sheet
    data class Music(val id: String) : Sheet
    data class OverSound(val id: String) : Sheet
    data class Move(val held: Held) : Sheet
    /** «Modifica», sul pezzo [id]. */
    data class Clip(val id: String) : Sheet
    /** Il ritocco [patch] del pezzo [clip]. */
    data class Frame(val clip: String, val patch: String) : Sheet
    data object Add : Sheet
    data object Export : Sheet
}

/** L'editor video, sopra tutte le schermate, finché c'è un progetto aperto. */
@Composable
fun VideoEditorScreen(model: AppViewModel) {
    val editor = model.videoEditor
    val studio = model.studio
    LaunchedEffect(studio.open) { editor.follow(studio.open) }
    // la fotocamera, chiudendosi, può aver aggiunto una ripresa
    var cameraWasOpen by remember { mutableStateOf(false) }
    LaunchedEffect(studio.camera) {
        if (studio.camera != null) cameraWasOpen = true
        else if (cameraWasOpen) {
            cameraWasOpen = false
            editor.reload()
        }
    }
    val session = editor.session ?: return
    if (studio.open != session.project.id) return
    // con la fotocamera sopra l'anteprima si chiude, così lascia liberi i decodificatori; si riapre nello stesso punto
    if (studio.camera != null) return
    // lo stesso con l'editor di foto: quando ha finito si torna qui, e l'anteprima legge la foto nuova
    if (model.photoEditor.session != null) return
    CasadocTheme(dark = true) { Editor(model, editor, session) }
}

@Composable
private fun Editor(model: AppViewModel, editor: VideoEditor, s: EditorSession) {
    val context = LocalContext.current
    val app = model.app
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val sources = remember { Sources(context.applicationContext) }
    val preview = remember { MontagePreview(context.applicationContext, sources, scope) }
    val frames = remember { FrameCache(96, sources::aspect) }
    var sheet by remember { mutableStateOf<Sheet?>(null) }
    val pair = remember(s, preview) { PairEditing(s, preview) }
    val effects = remember(s, preview) { EffectEditing(s, preview) }
    val voice = remember(s, preview) { VoiceOver(model, s, preview, sources, scope) }
    val zones = remember(s, preview) { ZoneEditing(s, preview, sources, scope, model::say) }
    var renaming by remember { mutableStateOf(false) }
    val project = s.project
    // disegnando le zone nascoste si vede solo il loro pezzo
    val shown = zones.project ?: voice.project
    LightSystemIcons()
    val raised = LocalRaised.current
    val density = LocalDensity.current
    DisposableEffect(Unit) { onDispose { raised.value = 0.dp } }

    // i file che mancano: il pezzo si vede come mancante e non si esporta
    var missing by remember { mutableStateOf(emptySet<File>()) }
    LaunchedEffect(project) {
        missing = withContext(Dispatchers.IO) { project.media.filterTo(HashSet()) { !it.isFile } }
    }
    LaunchedEffect(shown, missing) { preview.show(shown, if (zones.open) zones.start else s.position, missing) }
    // la musica che si abbassa ha bisogno di ascoltare le voci: in disparte, senza fermare niente
    val voices = remember(project) { DuckCurves.voices(project) }
    LaunchedEffect(voices, project.sounds.map { it.ducks }) {
        if (project.sounds.none { it.ducks }) return@LaunchedEffect
        delay(600)
        val curves = withContext(Dispatchers.IO) { runCatching { DuckCurves.compute(app, project) { } }.getOrNull() } ?: return@LaunchedEffect
        // mentre si registra il video non si ferma
        snapshotFlow { voice.busy || zones.open }.first { !it }
        preview.curves = curves
        preview.rebuild(voice.project, s.position, missing)
    }
    DisposableEffect(frames) { onDispose(frames::close) }
    DisposableEffect(owner, preview) {
        val watch = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_STOP) {
                voice.interrupt()
                preview.pause()
                editor.remember(s.position)
            }
        }
        owner.lifecycle.addObserver(watch)
        onDispose {
            owner.lifecycle.removeObserver(watch)
            voice.close()
            editor.remember(s.position)
            preview.release()
        }
    }

    // riproducendo, la posizione segue il lettore; il doppio tocco su play torna dov'era
    var reviewEnd by remember { mutableStateOf<Long?>(null) }
    var reviewBack by remember { mutableLongStateOf(0L) }
    LaunchedEffect(preview.playing) {
        while (preview.playing) {
            if (zones.open) zones.follow(preview.position) else s.position = preview.position.coerceIn(0, s.project.length)
            reviewEnd?.let { end ->
                if (s.position >= end) {
                    preview.pause()
                    reviewEnd = null
                    s.position = reviewBack
                    preview.seek(reviewBack)
                }
            }
            delay(40)
        }
    }
    // guardando il montaggio lo schermo non si spegne
    val view = LocalView.current
    DisposableEffect(preview.playing) {
        view.keepScreenOn = preview.playing
        // cuffie staccate: si ferma, non parte dall'altoparlante
        val noisy = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = preview.pause()
        }
        if (preview.playing) ContextCompat.registerReceiver(app, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        val listening = preview.playing
        onDispose {
            view.keepScreenOn = false
            if (listening) app.unregisterReceiver(noisy)
        }
    }
    var lastTap by remember { mutableLongStateOf(0L) }
    fun say(text: UiText) = model.say(text)
    val microphone = rememberMicrophone(model) { voice.enter(it) }
    LaunchedEffect(voice.notice) {
        val text = voice.notice ?: return@LaunchedEffect
        // fermata con l'app in secondo piano: si dice quando si torna
        owner.lifecycle.withResumed { say(text) }
        voice.notice = null
    }
    LaunchedEffect(voice.phase) { owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { voice.listen() } }
    fun seek(to: Long) {
        if (zones.open) return zones.seek(to)
        s.position = to.coerceIn(0, s.project.length)
        preview.seek(s.position)
    }
    fun play() {
        val piece = zones.piece
        if (piece != null) {
            reviewEnd = null
            if (preview.playing) {
                preview.pause()
                zones.land()
            } else {
                zones.settle(commit = true)
                if (zones.position >= piece.length - 50_000) zones.seek(0, moving = true)
                preview.play()
            }
            return
        }
        val now = System.currentTimeMillis()
        if (now - lastTap < 350) {
            // due tocchi: due secondi prima e due dopo il punto dov'era, poi si torna lì
            reviewEnd = minOf(s.project.length, reviewBack + 2_000_000)
            seek(maxOf(0, reviewBack - 2_000_000))
            preview.play()
            say(UiText(R.string.studio_review))
        } else if (preview.playing) {
            preview.pause()
            reviewEnd = null
        } else {
            reviewBack = s.position
            reviewEnd = null
            if (s.position >= s.project.length - 50_000) seek(0)
            preview.play()
        }
        lastTap = now
    }

    fun record() {
        reviewEnd = null
        voice.record(::seek)
    }
    // la registrazione appena fatta, dall'inizio alla fine
    fun replay(sound: Sound) {
        if (preview.playing) {
            preview.pause()
            reviewEnd = null
            return
        }
        reviewBack = sound.at
        reviewEnd = minOf(sound.until, s.project.length - 60_000)
        seek(sound.at)
        preview.play()
    }

    // un fotogramma appena ritoccato: si riguarda il suo tratto, così si vede che il ritocco resta fermo
    fun retouched(r: VideoEditor.Retouched) {
        if (editor.firstRetouch()) say(UiText(R.string.video_frame_still))
        val piece = PatchEdits.find(s.project, r.clip) ?: return
        val span = piece.patches.find { it.id == r.patch }?.let(piece::shown) ?: return
        val end = minOf(span.last, s.project.length - 60_000)
        if (end <= span.first) return
        scope.launch {
            if (!preview.settled() || preview.playing) return@launch
            reviewBack = s.position
            reviewEnd = end
            seek(span.first)
            preview.play()
        }
    }
    LaunchedEffect(editor.retouched) {
        val r = editor.retouched?.takeIf { !it.whole } ?: return@LaunchedEffect
        // prima deve partire l'anteprima del montaggio nuovo
        delay(200)
        retouched(r)
        // per ultimo: cambiandolo prima, quest'attesa si annullerebbe da sola
        editor.retouched = null
    }

    val tools = OverlayTools(s, pair, ::say, ::seek) { preview.pause(); sheet = it }
    // il risultato a schermo intero, senza niente intorno
    var watching by remember { mutableStateOf(false) }

    var picking by remember { mutableStateOf<Picking?>(null) }
    var findFor by remember { mutableStateOf<File?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val what = picking
        picking = null
        val file = result.data?.takeIf { result.resultCode == android.app.Activity.RESULT_OK }?.let(PickFiles::read).orEmpty().firstOrNull()?.path?.let(::File)
        if (what == null || file == null) return@rememberLauncherForActivityResult
        scope.launch {
            when (what) {
                Picking.FIND -> findFor?.let { old ->
                    val length = withContext(Dispatchers.IO) { sources.length(file) }
                    val good = withContext(Dispatchers.IO) { Edits.replaces(s.project, old, sources.info(file), length, Sources.isPhoto(file)) }
                    if (good) {
                        s.step(Edits.relink(s.project, old, file, length))
                        // nel file nuovo il volto può stare altrove
                        if (ZoneEdits.on(s.project, file)) say(UiText(R.string.zones_check))
                    } else say(UiText(R.string.studio_cannot_replace, file.name))
                }
                Picking.AUDIO -> {
                    val length = withContext(Dispatchers.IO) { sources.length(file) }
                    if (length <= 0 || withContext(Dispatchers.IO) { sources.info(file) }?.audio != true) return@launch say(UiText(R.string.studio_no_audio, file.name))
                    val at = s.position.coerceAtMost(maxOf(0, s.project.length - Edits.SHORTEST))
                    val sound = Sound(VideoProjects.newId(), file, at, 0, minOf(length, s.project.length - at).coerceAtLeast(Edits.SHORTEST))
                    s.step(SoundEdits.add(s.project, sound))
                    s.clear()
                    s.selectedSound = sound.id
                    sheet = Sheet.Music(sound.id)
                }
                Picking.CAPTIONS -> {
                    val cues = withContext(Dispatchers.IO) { Captions.read(file) }
                    val made = Captions.from(s.project, cues) { VideoProjects.newId() }
                    if (made.isEmpty()) return@launch say(UiText(R.string.studio_captions_none))
                    val next = s.project.copy(titles = s.project.titles + made)
                    // si chiede prima: se non ci stanno non ne entra nessuno
                    if (!withContext(Dispatchers.Default) { Captions.fits(next) }) return@launch say(UiText(R.string.studio_captions_too_many))
                    s.step(next)
                    say(UiText.plural(R.plurals.studio_captions_added, made.size, made.size))
                }
                else -> {
                    val clip = withContext(Dispatchers.IO) { VideoEditor.clipOf(file) { sources.length(it) }?.takeIf { sources.info(file) != null } }
                    if (clip == null) return@launch say(UiText(R.string.studio_cannot_use, file.name))
                    s.step(Edits.append(s.project, clip))
                    seek(s.project.starts.last())
                    say(UiText(R.string.studio_added))
                }
            }
        }
    }
    fun pick(what: Picking) {
        picking = what
        sheet = null
        preview.pause()
        val request = when (what) {
            Picking.VIDEO -> PickRequest(PickKind.MEDIA, false, tool = Tool.EDITOR)
            Picking.PHOTO -> PickRequest(PickKind.PHOTOS, false)
            Picking.AUDIO -> PickRequest(PickKind.FILES, false, tool = Tool.AUDIO)
            Picking.FIND -> PickRequest(PickKind.FILES, false)
            Picking.CAPTIONS -> PickRequest(PickKind.SUBTITLES, false)
        }
        picker.launch(request.into(Intent(context, FilePickerActivity::class.java)))
    }

    TopBackHandler(model) {
        if (sheet != null) sheet = null
        else if (watching) watching = false
        else if (voice.phase == VoiceOver.Phase.RECORDING) voice.stop()
        else if (voice.open) voice.cancel()
        else if (voice.reviewed != null) voice.done()
        else if (pair.styling) pair.styling = false
        else if (pair.open) pair.leave()
        else if (effects.open) effects.leave()
        else if (zones.redrawing) zones.stopDrawing()
        else if (zones.open) zones.leave()
        else if (s.span != null || s.markStart != null || s.selectedOver != null || s.selectedSound != null) s.clear()
        else {
            say(UiText(closeNote(s)))
            editor.close()
        }
    }

    val window = androidx.compose.ui.platform.LocalConfiguration.current
    val wide = window.screenWidthDp > window.screenHeightDp && window.screenWidthDp >= 600
    val low = window.screenHeightDp < 600
    // gli effetti e le due camere prendono il posto delle strisce e della barra, e il video resta intero
    val space = pair.open || effects.open || zones.open
    // questo spazio sta di fianco al video anche sui tablet in piedi e sui telefoni piccoli coricati
    val beside = if (watching) false else if (space) window.screenWidthDp >= 600 || window.screenWidthDp > window.screenHeightDp && window.screenWidthDp >= 536 else wide
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // senza la tastiera: chi scrive sta nei fogli e nelle finestre, e qui sotto l'anteprima si restringerebbe per niente
        Column(if (watching) Modifier.fillMaxSize() else Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))) {
            if (watching) WatchingWindow()
            else if (voice.open) VoiceTitle()
            else if (pair.open) PairBar(s, pair)
            else if (effects.open) EffectBar(s, effects)
            else if (zones.open) ZoneBar(s, zones)
            else TopBar(s, editor, preview, missing, onClose = { say(UiText(closeNote(s))) }, onRename = { renaming = true }, onShape = { preview.pause(); sheet = Sheet.Shape }, onEnds = { preview.pause(); sheet = Sheet.Ends }, onExport = {
                preview.pause()
                val gap = Edits.firstMissing(s.project, missing)
                if (gap == null) sheet = Sheet.Export
                else {
                    // si va dove manca il file: lì c'è la scheda per cercarlo o farne a meno
                    seek(gap)
                    say(UiText(R.string.studio_missing_export))
                }
            })
            // un file nuovo entra nel documento: se è grande ci vuole un po'
            model.studio.copying?.takeIf { s.document && !watching }?.let { LinearProgressIndicator({ it }, Modifier.fillMaxWidth()) }
            // il video resta la stessa vista cambiando disposizione: rifacendola si vedrebbe un lampo nero
            EditorFrame(beside, space, Modifier.weight(1f).fillMaxWidth(), {
                Column(Modifier.fillMaxSize()) {
                    LocalReserved.current?.PreviewDataLine()
                    Picture(s, preview, sources, missing, pair, effects, zones, voice, watching, { f -> findFor = f; pick(Picking.FIND) }, Modifier.fillMaxWidth().weight(1f))
                    if (beside && space) Controls(s, preview, zones, ::seek, ::play) { watching = true }
                }
            }) {
                if (watching) return@EditorFrame
                if (!(beside && space)) Controls(s, preview, zones, ::seek, ::play, !voice.busy) { watching = true }
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    if (pair.open) {
                        val place = pair.place
                        PairStripes(s, preview, frames, missing, PairStrip(place?.takeIf { !preview.playing }?.let { it.shown(it.span) }, if (low) 28 else 40, place?.lower ?: 0, place?.upper ?: Tracks.SECOND), ::seek)
                        PairPanel(s, pair, sources, preview.playing, Edits.missingAt(s.project, s.position, missing) != null, ::say) { tools.toFirst(it) }
                    } else if (effects.open) EffectPanel(s, effects, sources, missing, preview.size.let { (w, h) -> w.toFloat() / h.coerceAtLeast(1) }, preview.playing, ::seek)
                    else if (zones.open) {
                        ZoneStripe(s, zones, preview, frames, missing, if (low) 28 else 40)
                        ZonePanel(zones, preview.playing) { id -> tools.above(id, zones::leave) }
                    } else if (voice.open) VoiceStrip(s, voice, preview, frames, missing, low, ::seek)
                    else Strip(s, editor, preview, frames, missing, pair, tools, low, { effects.enter(it, ::seek) }, ::seek) { sheet = it }
                }
            }
            // l'esportazione in corso, da seguire e fermare senza uscire
            val job by model.app.files.state.collectAsState()
            // gli avvisi stanno sopra la barra, non sui suoi pulsanti
            if (!watching) Column(Modifier.onSizeChanged { raised.value = with(density) { it.height.toDp() } }) {
                job?.let { JobCard(it, model.app.files::cancel, Modifier) }
                val reviewed = voice.reviewed
                if (voice.open) VoiceBar(voice, ::record)
                else if (reviewed != null) VoiceReviewBar(voice, reviewed, preview.playing, { replay(reviewed) }) {
                    reviewEnd = null
                    voice.redo(::seek)
                }
                else if (!space) ToolBar(s, editor, tools, ::say, ::seek, { effects.enter(null, ::seek) }) { preview.pause(); sheet = it }
            }
        }
        if (watching) WatchingControls(if (zones.open) zones.position else s.position, shown.length, preview.playing, ::play, { preview.pause(); seek(it) }) { watching = false }
    }
    sheet?.let { open ->
        EditorSheet(open, s, editor, model.photoEditor, preview, sources, ::say, ::seek, { sheet = it }, { pick(it.let { w -> when (w) { 0 -> Picking.VIDEO; 1 -> Picking.PHOTO; 3 -> Picking.CAPTIONS; else -> Picking.AUDIO } }) }, tools::move, { sheet = null; microphone() },
            // finito di guardare si aprono i cursori della luce, da correggere
            // col file che manca non c'è niente su cui disegnarle
            { id -> if (ZoneEdits.file(s.project, id) in missing) say(UiText(R.string.common_file_gone)) else zones.enter(id) },
            { id -> if (ZoneEdits.file(s.project, id) in missing) say(UiText(R.string.common_file_gone)) else zones.enter(id, keep = true) },
            { id -> model.improving.video(s, id) { run -> preview.pause(); effects.enter(run, ::seek); effects.picked = net.maxeo.casadoc.photoedit.Light::class.java; effects.reveal = true } },
        ) { sheet = null }
    }
    editor.retouched?.takeIf { it.whole }?.let { r ->
        WholeFrameDialog({ editor.retouched = null; retouched(r) }) {
            editor.retouched = null
            // il ritocco non serve più: il colore vale per tutto il pezzo
            s.undo()
            val index = s.project.clips.indexOfFirst { it.id == r.clip }
            if (index >= 0) s.selected = index else s.selectedOver = r.clip
            effects.enter(null, ::seek)
        }
    }
    if (renaming) NameDialog(stringResource(R.string.common_rename), stringResource(R.string.common_name), s.project.name, stringResource(R.string.common_rename), { renaming = false }) {
        s.step(s.project.copy(name = it))
    }
}

/**
 * Il video e, sotto o di fianco, il resto. Sotto, il resto prende l'altezza che gli serve e al video ne resta almeno una parte; [space] è lo spazio
 * delle due camere o degli effetti, dove il video conta di più.
 */
@Composable
private fun EditorFrame(beside: Boolean, space: Boolean, modifier: Modifier, picture: @Composable () -> Unit, rest: @Composable ColumnScope.() -> Unit) =
    Layout({
        Box { picture() }
        Column(content = rest)
    }, modifier) { (video, others), c ->
        if (beside) {
            val side = if (space) (c.maxWidth * 45 / 100).coerceIn(256.dp.roundToPx(), 400.dp.roundToPx()) else c.maxWidth / 2
            val right = others.measure(Constraints(side, side, 0, c.maxHeight))
            val left = video.measure(Constraints.fixed(c.maxWidth - side, c.maxHeight))
            layout(c.maxWidth, c.maxHeight) {
                left.place(0, 0)
                right.place(c.maxWidth - side, 0)
            }
        } else {
            val least = if (space) maxOf(144.dp.roundToPx(), c.maxHeight * 2 / 5) else 160.dp.roundToPx()
            val below = others.measure(Constraints(c.maxWidth, c.maxWidth, 0, maxOf(0, c.maxHeight - least)))
            val above = video.measure(Constraints.fixed(c.maxWidth, c.maxHeight - below.height))
            layout(c.maxWidth, c.maxHeight) {
                above.place(0, 0)
                below.place(0, above.height)
            }
        }
    }

private fun closeNote(s: EditorSession) = if (s.document) R.string.videodoc_close_note else R.string.studio_close_note

@Composable
private fun TopBar(s: EditorSession, editor: VideoEditor, preview: MontagePreview, missing: Set<File>, onClose: () -> Unit, onRename: () -> Unit, onShape: () -> Unit, onEnds: () -> Unit, onExport: () -> Unit) =
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 4.dp, end = 8.dp), Arrangement.spacedBy(2.dp), Alignment.CenterVertically) {
        IconAction(Icons.Close, stringResource(R.string.common_close)) {
            preview.pause()
            onClose()
            editor.close()
        }
        // il menu del progetto: si apre toccando il nome
        var menu by remember { mutableStateOf(false) }
        BoxWithConstraints(Modifier.weight(1f)) {
        // la freccetta solo se non ruba il posto al nome: coi caratteri grandi su uno schermo stretto restano pochi dp
        val arrow = maxWidth >= 96.dp
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button) { menu = true }.padding(vertical = 4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.project.name, Modifier.weight(1f, fill = false).semantics { heading() }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (arrow) Icon(Icons.Down, null, Modifier.size(20.dp), MaterialTheme.colorScheme.onSurfaceVariant)
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text(stringResource(R.string.common_rename)) }, { menu = false; onRename() })
                DropdownMenuItem({ Text(stringResource(R.string.studio_shape)) }, { menu = false; onShape() }, enabled = s.project.clips.isNotEmpty())
                DropdownMenuItem({ Text(stringResource(R.string.video_ends)) }, { menu = false; onEnds() }, enabled = s.project.clips.isNotEmpty())
            }
            Text(pluralStringResource(R.plurals.studio_clips, s.project.clips.size, s.project.clips.size) + " · " + stringResource(if (s.saved) R.string.studio_saved else R.string.studio_saving),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = MaterialTheme.typography.bodySmall.copy(hyphens = Hyphens.Auto), color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        }
        IconAction(Icons.Undo, stringResource(R.string.document_undo), enabled = s.history.canUndo) { s.undo() }
        IconAction(Icons.Redo, stringResource(R.string.document_redo), enabled = s.history.canRedo) { s.redo() }
        Button(onExport, Modifier.heightIn(min = 48.dp), enabled = s.project.clips.isNotEmpty()) { Text(stringResource(R.string.studio_export)) }
    }

/** L'anteprima: il video, e sopra i testi e il riquadro da trascinare. */
@Composable
private fun Picture(s: EditorSession, preview: MontagePreview, sources: Sources, missing: Set<File>, pair: PairEditing, effects: EffectEditing, zones: ZoneEditing, voice: VoiceOver, watching: Boolean, find: (File) -> Unit, modifier: Modifier) =
    BoxWithConstraints(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        val (w, h) = preview.size
        val ratio = w.toFloat() / h.coerceAtLeast(1)
        val boxRatio = maxWidth / maxHeight
        val vw = if (ratio > boxRatio) maxWidth else maxHeight * ratio
        val vh = if (ratio > boxRatio) maxWidth / ratio else maxHeight
        Box(Modifier.size(vw, vh)) {
            key(preview) {
                AndroidView({ SurfaceView(it).also(preview::attach) }, Modifier.fillMaxSize(), onRelease = preview::detach)
            }
            val density = LocalDensity.current
            val pw = with(density) { vw.toPx() }
            val ph = with(density) { vh.toPx() }
            val place = pair.place
            val hidden = s.project.hiddenFirst || s.project.hiddenSecond
            val keying = effects.current == EffectKind.KEY && effects.at(EffectKind.KEY) != null
            if (keying && !watching && !preview.playing) KeyPicker(s, effects, sources, ratio)
            if (zones.piece != null && !watching && !preview.playing) ZoneTouches(zones, ratio)
            if (place != null && !effects.open && !zones.open && !watching && !hidden && !preview.playing && place.first !in missing && place.other !in missing) {
                key(place.id) { PairPreviewTouches(pair, place, sources, ratio) }
            }
            // i testi, da spostare col dito; negli altri spazi stanno fermi
            for (t in s.project.titles) if (!pair.open && !effects.open && !zones.open && !voice.open && !watching && s.position >= t.start && s.position < t.end && !preview.playing) key(t.id) {
                var drag by remember(t.id) { mutableStateOf<Pair<Float, Float>?>(null) }
                val (x, y) = drag ?: (t.x to t.y)
                val bw = vw * 0.6f
                val bh = vh * 0.18f
                Box(Modifier.offset { IntOffset((x * pw - bw.toPx() / 2).roundToInt(), (y * ph - bh.toPx() / 2).roundToInt()) }.size(bw, bh)
                    .pointerInput(t.id) {
                        detectDragGestures(onDragEnd = {
                            drag?.let { (dx, dy) -> s.step(Edits.changeTitle(s.project, t.id) { it.copy(x = dx, y = dy) }) }
                            drag = null
                        }, onDragCancel = { drag = null }) { change, amount ->
                            change.consume()
                            val (ox, oy) = drag ?: (t.x to t.y)
                            drag = (ox + amount.x / pw).coerceIn(.1f, .9f) to (oy + amount.y / ph).coerceIn(.1f, .9f)
                        }
                    }, contentAlignment = Alignment.Center) {
                    if (drag != null) Text(t.text, color = Color.White, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.border(2.dp, Color.White, RoundedCornerShape(6.dp)).padding(6.dp))
                }
            }
        }
        // discreto, e solo mentre va: nel video esportato non succede
        if (preview.slowed && preview.playing) Text(stringResource(R.string.over_slowed), Modifier.align(Alignment.TopCenter).padding(8.dp).background(Color.Black.copy(alpha = .6f), RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 6.dp).semantics { if (!voice.busy) liveRegion = LiveRegionMode.Polite }, color = Color.White, textAlign = TextAlign.Center, style = MaterialTheme.typography.labelMedium)
        val gone = if (zones.open) null else Edits.missingAt(s.project, s.position, missing)
        if (gone != null && !watching) MissingCard(s, gone, find)
        else if (preview.broken) Text(stringResource(R.string.studio_broken), color = Color.White, modifier = Modifier.padding(24.dp))
        if (voice.phase == VoiceOver.Phase.COUNTING) VoiceCountdown(voice.count, voice::skipCount)
    }

@Composable
private fun MissingCard(s: EditorSession, file: File, find: (File) -> Unit) =
    Surface(Modifier.padding(16.dp), shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.errorContainer) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.studio_missing, s.nameOf(file)), color = MaterialTheme.colorScheme.onErrorContainer, style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ find(file) }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_find)) }
                OutlinedButton({
                    s.step(Edits.removeMissing(s.project, s.position, file) ?: return@OutlinedButton)
                }, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.studio_remove)) }
            }
        }
    }

@Composable
private fun Controls(s: EditorSession, preview: MontagePreview, zones: ZoneEditing, seek: (Long) -> Unit, play: () -> Unit, enabled: Boolean = true, watch: () -> Unit) =
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), Arrangement.Center, Alignment.CenterVertically) {
        val style = MaterialTheme.typography.labelLarge
        val project = zones.project ?: s.project
        val position = if (zones.open) zones.position else s.position
        // coi caratteri molto grandi cresce meno: andrebbe a capo a ogni cifra, e i comandi sotto uscirebbero dallo schermo
        Text("${clock(position)} / ${clock(project.length)}", Modifier.weight(1f), fontSize = style.fontSize * minOf(1f, 1.3f / LocalDensity.current.fontScale), lineHeight = 1.3.em, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant)
        IconAction(PrevIcon, stringResource(R.string.studio_previous_edit), enabled = enabled) {
            preview.pause()
            seek(Edits.previous(project, position))
        }
        FilledIconButton(play, Modifier.size(56.dp), enabled) {
            Icon(if (preview.playing) Icons.Pause else Icons.Play, stringResource(if (preview.playing) R.string.studio_pause else R.string.common_play))
        }
        IconAction(NextIcon, stringResource(R.string.studio_next_edit), enabled = enabled) {
            preview.pause()
            seek(Edits.next(project, position))
        }
        Box(Modifier.weight(1f), Alignment.CenterEnd) { IconAction(FullIcon, stringResource(R.string.over_full), enabled = enabled, onClick = watch) }
    }

@Composable
private fun Strip(s: EditorSession, editor: VideoEditor, preview: MontagePreview, frames: FrameCache, missing: Set<File>, pair: PairEditing, tools: OverlayTools, low: Boolean, effects: (Edits.EffectRun) -> Unit, seek: (Long) -> Unit, open: (Sheet) -> Unit) {
    val p = s.project
    val hold = rememberStripHold()
    // la durata dei file, per sapere fin dove si può riallungare un pezzo
    val lengths = remember { HashMap<File, Long>() }
    val context = LocalContext.current
    LaunchedEffect(p.sounds.map { it.file }) {
        for (m in p.sounds) if (m.file !in lengths) lengths[m.file] = withContext(Dispatchers.IO) { Sources(context).length(m.file) }
    }
    LaunchedEffect(s.selectedOver) {
        val o = OverlayEdits.find(p, s.selectedOver) ?: return@LaunchedEffect
        if (!o.still && o.file !in lengths) lengths[o.file] = withContext(Dispatchers.IO) { Sources(context).length(o.file) }.takeIf { it > 0 } ?: o.end
    }
    LaunchedEffect(s.selected) {
        val c = p.clips.getOrNull(s.selected) ?: return@LaunchedEffect
        if (!c.still && c.file !in lengths) lengths[c.file] = withContext(Dispatchers.IO) { Sources(context).length(c.file) }.takeIf { it > 0 } ?: c.end
    }
    val state = StripState(p, s.position, s.zoom, s.selected, s.span.takeIf { s.markEnd != null }, s.markStart.takeIf { s.markEnd == null }, missing, over = s.selectedOver, sound = s.selectedSound, low = low, held = hold.carried?.held)
    Box {
        Timeline(
            state, frames,
            stringResource(R.string.studio_timeline),
            StripActions(
                scrub = { to, moving ->
                    preview.pause()
                    preview.scrubbing(moving)
                    seek(to)
                },
                select = { i -> if (s.markStart == null) {
                    val same = s.selected == i
                    s.clear()
                    if (!same) s.selected = i
                } },
                trim = trim@{ i, end, time, done ->
                    if (done) s.settle()
                    else {
                        val c = s.base.clips.getOrNull(i) ?: return@trim
                        // finché non si sa quanto dura il file si può solo accorciare
                        val length = if (c.still) 0 else lengths[c.file] ?: c.end
                        s.live(Edits.trim(s.base, i, end, time, length) { lengths[it] ?: 0 })
                    }
                },
                zoom = { s.zoom = it },
                snap = { s.snap },
                second = { at ->
                    preview.pause()
                    seek(at)
                    pair.enter(Tracks.SECOND)
                },
                selectOver = { id ->
                    if (s.markStart != null) return@StripActions
                    // il secondo tocco apre lo spazio delle due camere
                    if (s.selectedOver == id) tools.style(id)
                    else {
                        s.clear()
                        s.selectedOver = id
                    }
                },
                trimOver = trim@{ id, end, time, done ->
                    if (done) s.settle()
                    else {
                        val o = OverlayEdits.find(s.base, id) ?: return@trim
                        s.live(OverlayEdits.trim(s.base, id, end, time, if (o.still) 0 else lengths[o.file] ?: o.end))
                    }
                },
                selectSound = { id ->
                    if (s.markStart != null) return@StripActions
                    // anche qui il secondo tocco apre le sue regolazioni
                    if (s.selectedSound == id) open(Sheet.Music(id))
                    else {
                        s.clear()
                        s.selectedSound = id
                    }
                },
                trimSound = trim@{ id, end, time, done ->
                    if (done) s.settle()
                    else {
                        val m = SoundEdits.find(s.base, id) ?: return@trim
                        s.live(SoundEdits.trim(s.base, id, end, time, lengths[m.file] ?: m.end))
                    }
                },
                drop = { held, track, at ->
                    preview.pause()
                    tools.move(held, track, at)
                },
                spoken = tools.spoken(),
            ),
            hint = stringResource(R.string.over_hint), hold = hold, nameOf = s::nameOf,
        )
        StripHeaders(state, hold) { s.step(it) }
    }
    // che cosa c'è qui
    val here = Edits.here(p, s.position)
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            val colors = MaterialTheme.colorScheme
            for (h in here) when (h) {
                is Edits.Here.Pair -> HereChip(TwoIcon, stringResource(R.string.studio_two_views), colors.primaryContainer, colors.onPrimaryContainer) { pair.enter(Tracks.SECOND) }
                // se sono tanti si dice di quale traccia è ognuno
                is Edits.Here.Over -> HereChip(TwoIcon, stringResource(R.string.studio_two_views), colors.primaryContainer, colors.onPrimaryContainer, h.overlay.track.takeIf { Tracks.last(p) > 1 }) { pair.enter(h.overlay.track) }
                is Edits.Here.Cut -> HereChip(TransIcon, h.transition?.kind?.let { stringResource(transitionName(it)) } ?: stringResource(R.string.studio_add_transition), colors.tertiaryContainer, colors.onTertiaryContainer) { open(Sheet.Cut(h.clip)) }
                is Edits.Here.Look -> HereChip(SparkIcon, stringResource(effectName(h.run.kind)), colors.primaryContainer, colors.onPrimaryContainer, OverlayEdits.find(p, h.run.over)?.track) { effects(h.run) }
                is Edits.Here.Text -> HereChip(Icons.Letter, h.title.text, colors.secondaryContainer, colors.onSecondaryContainer) { open(Sheet.Text(h.title.id)) }
                is Edits.Here.Music -> HereChip(soundIcon(h.sound), stringResource(soundName(h.sound)), colors.secondaryContainer, colors.onSecondaryContainer) { open(Sheet.Music(h.sound.id)) }
            }
        }
        val snapLabel = stringResource(R.string.studio_snap)
        IconToggleButton(s.snap, { s.snap = it }, Modifier.semantics { contentDescription = snapLabel }) {
            Icon(MagnetIcon, null, Modifier.alpha(if (s.snap) 1f else .45f), tint = if (s.snap) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        OutlinedButton({ open(Sheet.Zoom) }, Modifier.heightIn(min = 48.dp), contentPadding = PaddingValues(horizontal = 12.dp)) {
            Text(stringResource(if (s.zoom < 20) R.string.studio_zoom_whole_short else if (s.zoom > 60) R.string.studio_zoom_close else R.string.studio_zoom_normal), maxLines = 1)
        }
    }
    val a = s.markStart
    val b = s.markEnd
    val drag = stringResource(R.string.studio_status_drag)
    val edges = stringResource(R.string.studio_status_clip, s.selected.coerceAtLeast(0) + 1, p.clips.size) + " · " + stringResource(R.string.studio_trim_edges)
    val above = stringResource(R.string.over_status, shotLetter(OverlayEdits.find(p, s.selectedOver)?.track ?: Tracks.last(p)))
    val heard = stringResource(R.string.over_status_sound, SoundEdits.find(p, s.selectedSound)?.track ?: maxOf(1, Tracks.lastSound(p)))
    val spoken = stringResource(R.string.voice_status)
    val status = when {
        a != null && b == null -> stringResource(R.string.studio_status_mark_end)
        a != null && b != null -> stringResource(R.string.studio_status_range, clock(kotlin.math.abs(b - a)))
        s.selected >= 0 -> edges
        s.selectedOver != null -> above
        s.selectedSound != null -> if (SoundEdits.find(p, s.selectedSound)?.recorded == true) spoken else heard
        editor.clipboard != null || editor.overClipboard != null -> stringResource(R.string.studio_status_copied)
        else -> drag
    }
    // alta quanto la frase più lunga: se cambiasse scegliendo un pezzo, le strisce si sposterebbero sotto il dito
    val style = MaterialTheme.typography.bodyMedium
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
        val lines = listOf(drag, edges, above, heard, spoken).maxOf { measurer.measure(it, style, constraints = Constraints(maxWidth = constraints.maxWidth)).lineCount }
        Text(status, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = style, color = MaterialTheme.colorScheme.onSurfaceVariant, minLines = lines)
    }
}

/** Le strisce delle due camere: si scorre e si tocca per spostarsi, ma i bordi dei pezzi non si trascinano. */
@Composable
private fun PairStripes(s: EditorSession, preview: MontagePreview, frames: FrameCache, missing: Set<File>, pair: PairStrip, seek: (Long) -> Unit) = Timeline(
    StripState(s.project, s.position, s.zoom, -1, null, null, missing, pair), frames, stringResource(R.string.studio_timeline),
    StripActions(
        scrub = { to, moving ->
            preview.pause()
            preview.scrubbing(moving)
            seek(to)
        },
        select = {}, trim = { _, _, _, _ -> }, zoom = { s.zoom = it }, snap = { s.snap }, second = {},
    ),
)

/** La striscia del pezzo di cui si disegnano le zone: acceso il tratto di quella scelta, coi suoi punti corretti. */
@Composable
private fun ZoneStripe(s: EditorSession, zones: ZoneEditing, preview: MontagePreview, frames: FrameCache, missing: Set<File>, row: Int) {
    val project = zones.project ?: return
    val piece = project.clips.single()
    val z = zones.current
    fun at(time: Long) = (time - piece.start).coerceIn(0, piece.length)
    Timeline(
        StripState(project, zones.position, s.zoom, -1, null, null, missing, PairStrip(z?.let { at(it.start)..at(it.end) }, row, 0, 0, z?.keys?.map { at(it.at) }.orEmpty())), frames, stringResource(R.string.studio_timeline),
        StripActions(
            scrub = { to, moving ->
                preview.pause()
                preview.scrubbing(moving)
                zones.seek(to, moving)
            },
            select = {}, trim = { _, _, _, _ -> }, zoom = { s.zoom = it }, snap = { false }, second = {},
        ),
    )
}

/** Le strisce mentre si registra la voce: prima ci si sposta, poi si vede crescere la registrazione. */
@Composable
private fun VoiceStrip(s: EditorSession, voice: VoiceOver, preview: MontagePreview, frames: FrameCache, missing: Set<File>, low: Boolean, seek: (Long) -> Unit) = Timeline(
    StripState(voice.strip, s.position, s.zoom, -1, null, null, missing, sound = voice.growingId, low = low), frames, stringResource(R.string.studio_timeline),
    StripActions(
        scrub = { to, moving ->
            if (!voice.busy) {
                preview.pause()
                preview.scrubbing(moving)
                seek(to)
            }
        },
        select = {}, trim = { _, _, _, _ -> }, zoom = { s.zoom = it }, snap = { s.snap }, second = {},
    ),
    nameOf = s::nameOf,
)

@Composable
private fun HereChip(icon: ImageVector, label: String, container: Color, content: Color, /** La traccia, se non è la A. */ track: Int? = null, onClick: () -> Unit) =
    Surface(onClick, Modifier.heightIn(min = 48.dp), shape = RoundedCornerShape(20.dp), color = container, contentColor = content) {
        Row(Modifier.padding(horizontal = 14.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
            Icon(icon, null, Modifier.size(16.dp))
            if (track != null) ShotBadge(track)
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 220.dp))
        }
    }

@Composable
private fun ToolBar(s: EditorSession, editor: VideoEditor, tools: OverlayTools, say: (UiText) -> Unit, seek: (Long) -> Unit, effects: () -> Unit, open: (Sheet) -> Unit) =
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        // i pulsanti si dividono la barra, otto per un pezzo scelto, sette quando c'è «Incolla» e nove per un pezzo delle altre tracce; con parole lunghe o caratteri grandi la barra scorre invece di tagliarle
        BoxWithConstraints(Modifier.fillMaxWidth()) {
        CompositionLocalProvider(LocalToolWidth provides (maxWidth - 4.dp) / if (s.selectedOver != null) 9 else if (s.selectedSound != null) 5 else if (s.selected >= 0) 8 else if (editor.clipboard != null || editor.overClipboard != null) 7 else 6) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 2.dp)) {
            val active = s.markEnd != null || s.selected >= 0
            val over = OverlayEdits.find(s.project, s.selectedOver)
            val sound = SoundEdits.find(s.project, s.selectedSound)
            // il pezzo scelto resta scelto: è la parte prima del taglio, come per voci e pezzi sovrapposti
            fun split() {
                val chosen = s.project.clips.getOrNull(s.selected)
                val next = Edits.split(s.project, s.position) { VideoProjects.newId() } ?: return say(UiText(R.string.studio_split_inside))
                // l'indicatore è su un altro pezzo: tagliare quello sarebbe una sorpresa
                if (chosen != null && chosen in next.clips) return say(UiText(R.string.studio_split_chosen))
                s.step(next)
                s.selected = s.project.clips.indexOfFirst { it.id == chosen?.id }
                say(UiText(R.string.studio_split_done))
            }
            if (sound != null) {
                ToolButton(Icons.Wave, stringResource(R.string.studio_audio)) { open(Sheet.Music(sound.id)) }
                ToolButton(MoveIcon, stringResource(R.string.over_move)) { tools.choose() }
                ToolButton(SplitIcon, stringResource(R.string.studio_split)) {
                    val next = SoundEdits.split(s.project, sound.id, s.position) { VideoProjects.newId() }
                    if (next == null) say(UiText(R.string.studio_split_inside)) else {
                        s.step(next)
                        say(UiText(R.string.studio_split_done))
                    }
                }
                ToolButton(Icons.Trash, stringResource(R.string.studio_remove)) {
                    s.step(SoundEdits.remove(s.project, sound.id))
                    say(UiText(R.string.studio_deleted, clock(sound.length)))
                }
                ToolButton(Icons.Close, stringResource(R.string.studio_leave)) { s.clear() }
            } else if (over != null) {
                ToolButton(TwoIcon, stringResource(R.string.studio_two_views)) { tools.style(over.id) }
                EditButton(over.id, open)
                ToolButton(SparkIcon, stringResource(R.string.studio_effects)) { effects() }
                ToolButton(MoveIcon, stringResource(R.string.over_move)) { tools.choose() }
                ToolButton(SplitIcon, stringResource(R.string.studio_split)) {
                    val next = OverlayEdits.split(s.project, over.id, s.position) { VideoProjects.newId() }
                    if (next == null) say(UiText(R.string.studio_split_inside)) else {
                        s.step(next)
                        say(UiText(R.string.studio_split_done))
                    }
                }
                ToolButton(Icons.Copy, stringResource(R.string.studio_copy)) {
                    editor.overClipboard = over
                    editor.clipboard = null
                    s.clear()
                    say(UiText(R.string.studio_copied))
                }
                ToolButton(Icons.Trash, stringResource(R.string.studio_remove)) {
                    s.step(OverlayEdits.remove(s.project, over.id))
                    say(UiText(R.string.studio_deleted, clock(over.length)))
                }
                ToolButton(Icons.Wave, stringResource(R.string.studio_audio)) { open(Sheet.OverSound(over.id)) }
                ToolButton(Icons.Close, stringResource(R.string.studio_leave)) { s.clear() }
            } else if (active) {
                if (s.markEnd == null) {
                    ToolButton(SplitIcon, stringResource(R.string.studio_split)) { split() }
                    s.project.clips.getOrNull(s.selected)?.let { EditButton(it.id, open) }
                    ToolButton(MoveIcon, stringResource(R.string.over_move)) { tools.choose() }
                }
                ToolButton(Icons.Copy, stringResource(R.string.studio_copy)) {
                    val r = s.span ?: return@ToolButton
                    editor.clipboard = Edits.copy(s.project, r.first, r.last)
                    editor.overClipboard = null
                    s.clear()
                    say(UiText(R.string.studio_copied))
                }
                ToolButton(Icons.Trash, stringResource(R.string.studio_remove)) {
                    val r = s.span ?: return@ToolButton
                    val next = Edits.delete(s.project, r.first, r.last)
                    if (next == null) say(UiText(R.string.studio_delete_all))
                    else {
                        s.step(next)
                        s.clear()
                        seek(r.first)
                        say(UiText(R.string.studio_deleted, clock(r.last - r.first)))
                    }
                }
                ToolButton(SparkIcon, stringResource(R.string.studio_effects)) { effects() }
                ToolButton(Icons.Wave, stringResource(R.string.studio_audio)) { open(Sheet.Audio) }
                ToolButton(Icons.Close, stringResource(R.string.studio_leave)) { s.clear() }
            } else {
                ToolButton(SplitIcon, stringResource(R.string.studio_split)) { split() }
                val marking = s.markStart != null
                ToolButton(RangeIcon, stringResource(if (marking) R.string.studio_mark_end else R.string.studio_mark), color = MaterialTheme.colorScheme.primary) {
                    val a = s.markStart
                    if (a == null) {
                        s.clear()
                        s.markStart = s.position
                    } else if (kotlin.math.abs(s.position - a) < Edits.SHORTEST) say(UiText(R.string.studio_mark_move))
                    else s.markEnd = s.position
                }
                ToolButton(Icons.Letter, stringResource(R.string.studio_text)) { open(Sheet.Text(null)) }
                ToolButton(SparkIcon, stringResource(R.string.studio_effects)) { effects() }
                ToolButton(Icons.Wave, stringResource(R.string.studio_audio)) { open(Sheet.Audio) }
                val copied = editor.clipboard
                if (copied != null) ToolButton(Icons.Copy, stringResource(R.string.studio_paste)) {
                    s.step(Edits.paste(s.project, s.position, copied) { VideoProjects.newId() })
                    editor.clipboard = null
                    say(UiText(R.string.studio_pasted))
                }
                editor.overClipboard?.let { copy ->
                    ToolButton(Icons.Copy, stringResource(R.string.studio_paste)) {
                        val next = OverlayEdits.paste(s.project, copy, s.position) { VideoProjects.newId() } ?: return@ToolButton say(UiText(R.string.over_no_room, shotLetter(copy.track)))
                        s.step(next)
                        editor.overClipboard = null
                        say(UiText(R.string.studio_pasted))
                    }
                }
                ToolButton(Icons.Add, stringResource(R.string.studio_add)) { open(Sheet.Add) }
            }
        }
        }
        }
    }

/** «Modifica», col foglio del pezzo. */
@Composable
private fun EditButton(id: String, open: (Sheet) -> Unit) = ToolButton(Icons.Edit, stringResource(R.string.video_clip_edit)) { open(Sheet.Clip(id)) }

internal val LocalToolWidth = compositionLocalOf { 64.dp }

/** Un pulsante della barra dell'editor: icona sopra, etichetta intera sotto. */
@Composable
internal fun ToolButton(icon: ImageVector, label: String, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) =
    Column(
        Modifier.widthIn(min = LocalToolWidth.current).clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(horizontal = 6.dp, vertical = 8.dp),
        Arrangement.spacedBy(4.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Icon(icon, null, Modifier.size(24.dp), color)
        Text(label, style = MaterialTheme.typography.labelMedium, color = color, maxLines = 1, softWrap = false)
    }

internal fun effectName(k: EffectKind) = when (k) {
    EffectKind.GRAY -> R.string.studio_fx_gray
    EffectKind.SEPIA -> R.string.studio_fx_sepia
    EffectKind.BRIGHTER -> R.string.studio_fx_brighter
    EffectKind.VIVID -> R.string.studio_fx_vivid
    EffectKind.FILM -> R.string.studio_fx_film
    EffectKind.BLUR -> R.string.studio_fx_blur
    EffectKind.COLOR -> R.string.studio_fx_color
    EffectKind.SHARPEN -> R.string.studio_fx_sharpen
    EffectKind.GLOW -> R.string.studio_fx_glow
    EffectKind.VIGNETTE -> R.string.studio_fx_vignette
    EffectKind.MOSAIC -> R.string.studio_fx_mosaic
    EffectKind.GRAIN -> R.string.studio_fx_grain
    EffectKind.SPLIT -> R.string.studio_fx_split
    EffectKind.KEY -> R.string.studio_fx_key
    EffectKind.GRADE -> R.string.studio_fx_colors
    EffectKind.STYLE -> R.string.studio_fx_styles
}

internal fun transitionName(k: net.maxeo.casadoc.video.TransitionKind) = when (k) {
    net.maxeo.casadoc.video.TransitionKind.DISSOLVE -> R.string.studio_tr_dissolve
    net.maxeo.casadoc.video.TransitionKind.BLACK -> R.string.studio_tr_black
    net.maxeo.casadoc.video.TransitionKind.WIPE -> R.string.studio_tr_wipe
    net.maxeo.casadoc.video.TransitionKind.STREAK -> R.string.studio_tr_streak
    net.maxeo.casadoc.video.TransitionKind.FLASH -> R.string.studio_tr_flash
    net.maxeo.casadoc.video.TransitionKind.BLUR -> R.string.studio_tr_blur
}

internal val PrevIcon = Icons.stroke("Prev", "M6 5v14M19 5 9 12l10 7z")
internal val NextIcon = Icons.stroke("Next", "M18 5v14M5 5l10 7-10 7z")
internal val MagnetIcon = Icons.stroke("Mag", "M5 4v8a7 7 0 0 0 14 0V4h-4v8a3 3 0 0 1-6 0V4zM5 8h4M15 8h4")
internal val SplitIcon = Icons.stroke("Split", "M12 3v18M8 8l-4 4 4 4M16 8l4 4-4 4")
internal val RangeIcon = Icons.stroke("Range", "M6 4H4v16h2M18 4h2v16h-2M9 12h6")
internal val SparkIcon = Icons.stroke("Spark", "M12 3l2 6 6 2-6 2-2 6-2-6-6-2 6-2zM19 3v4M17 5h4")
internal val FlipIcon = Icons.stroke("Flip", "M4 9a8 8 0 0 1 14-3l2 2M20 3v5h-5M20 15a8 8 0 0 1-14 3l-2-2M4 21v-5h5")
internal val TwoIcon = Icons.stroke("Two", "M4 4h16v16H4zM12 12h5v5h-5z")
internal val TransIcon = Icons.stroke("Trans", "M3 5h11v14H3zM10 9h11v10M14 5l7 0")
