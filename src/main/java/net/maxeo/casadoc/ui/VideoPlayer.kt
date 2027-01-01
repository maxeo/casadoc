@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package net.maxeo.casadoc.ui

import android.content.pm.ActivityInfo
import android.view.SurfaceView
import android.view.accessibility.AccessibilityManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.ui.SubtitleView
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.R
import net.maxeo.casadoc.audio.sound
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.leavesTraces
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.media.HoldSpeed

/**
 * Un video a tutto schermo coi suoi comandi. Suona solo quando [playing] è vero (è la pagina che si guarda): allora parte da dove
 * si era rimasti, e quando torna falso il lettore si libera e resta il fotogramma di copertina. [bars] sono i comandi, che
 * spariscono da soli dopo tre secondi. [onLock] avvisa quando lo scorrimento fra le pagine va fermato; [openWith] è la voce
 * «Apri con un'altra app», in evidenza quando il telefono non sa leggere il video.
 */
@Composable
fun VideoPlayer(file: Content, title: String, playing: Boolean, bars: Boolean, onBars: (Boolean) -> Unit, onLock: (Boolean) -> Unit = {}, openWith: MenuAction? = null) {
    // sopra il nero del video i colori sono sempre quelli del tema scuro
    CasadocTheme(dark = true) {
        Box(Modifier.fillMaxSize().background(Color.Black), Alignment.Center) {
            if (playing) ActiveVideo(file, title, bars, onBars, onLock, openWith) else Poster(file)
        }
    }
}

@Composable
private fun Poster(file: Content) {
    val poster by rememberPicture(file, 1280, video = true)
    poster?.bitmap?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
}

private const val HOLD_TIME = 450L

/** Quello che un gesto sta cambiando, scritto grande in mezzo allo schermo. */
sealed interface Flash {
    class Level(val brightness: Boolean, val value: Float) : Flash
    class Jump(val seconds: Int) : Flash
    class Speed(val value: Float) : Flash
    class Message(val text: UiText) : Flash
}

@Composable
private fun ActiveVideo(file: Content, title: String, bars: Boolean, onBars: (Boolean) -> Unit, onLock: (Boolean) -> Unit, openWith: MenuAction?) {
    val context = LocalContext.current
    val activity = LocalActivity.current as? ComponentActivity
    val view = LocalView.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val settings = (context.applicationContext as CasadocApp).settings
    var paused by rememberSaveable { mutableStateOf(false) }   // fermato da chi guarda: ricreando la schermata non riparte
    val video = remember(file) { VideoState(context.applicationContext, file, title, (context.applicationContext as CasadocApp).positions, scope, settings.resumeVideo, context.sound()::mayPlay) }
    LaunchedEffect(video) { video.open(play = !paused && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(video) { onDispose { video.close() } }
    DisposableEffect(video, owner) {
        // in secondo piano un video si ferma; nella finestra piccola no, perché lì l'app si vede ancora
        val watch = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) video.leave() else if (e == Lifecycle.Event.ON_START) video.back() }
        owner.lifecycle.addObserver(watch)
        onDispose { owner.lifecycle.removeObserver(watch) }
    }

    var position by remember { mutableDoubleStateOf(0.0) }
    var dragging by remember { mutableStateOf<Double?>(null) }
    LaunchedEffect(video) {
        var saved = 0
        while (true) {
            position = video.position()
            delay(200)
            if (++saved % 25 == 0 && video.playing) video.remember()
        }
    }

    var locked by rememberSaveable { mutableStateOf(false) }
    var peek by remember { mutableStateOf(false) }        // coi comandi bloccati si vede solo il pulsante per sbloccarli
    var full by rememberSaveable { mutableStateOf(false) }
    var fill by rememberSaveable { mutableStateOf(false) }
    var small by remember { mutableStateOf(activity?.isInPictureInPictureMode == true) }
    var sheet by remember { mutableStateOf<VideoSheet?>(null) }
    var touched by remember { mutableIntStateOf(0) }      // ogni comando usato fa ripartire i tre secondi
    var flash by remember { mutableStateOf<Flash?>(null) }
    val show by rememberUpdatedState(onBars)
    val lock by rememberUpdatedState(onLock)
    LaunchedEffect(locked, full) { lock(locked || full) }
    DisposableEffect(Unit) { onDispose { lock(false) } }

    // chi usa il lettore dello schermo deve poter cercare i comandi con calma
    val exploring = remember { context.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true }
    LaunchedEffect(peek, touched) {
        if (peek && !exploring) {
            delay(3_000)
            peek = false
        }
    }
    // se immagini non ce ne sono i comandi restano: sotto non c'è niente da vedere
    LaunchedEffect(bars, video.playing, video.shown, touched, sheet, dragging, video.held == null) {
        if (bars && video.playing && video.shown && sheet == null && dragging == null && video.held == null && !exploring) {
            delay(3_000)
            show(false)
        }
    }
    LaunchedEffect(flash) {
        if (flash != null) {
            delay(if (flash is Flash.Message) 2_500 else 800)
            flash = null
        }
    }

    BackHandler(full && !locked) { full = false }
    BackHandler(locked) { peek = true }

    PictureInPicture(activity) {
        small = it
        show(!it)
    }
    Immersive(activity, hide = small || video.problem == null && (full || !bars && video.playing || locked))
    LaunchedEffect(locked, full, video.ratio >= 1f) {
        activity?.requestedOrientation = when {
            locked -> ActivityInfo.SCREEN_ORIENTATION_LOCKED   // coi comandi si ferma anche lo schermo, com'è adesso
            !full -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            video.ratio >= 1f -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        }
    }
    DisposableEffect(activity) {
        onDispose { activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
    DisposableEffect(video.playing) {
        view.keepScreenOn = video.playing
        onDispose { view.keepScreenOn = false }
    }

    val surface = remember { SurfaceView(context) }
    val levels = remember { ScreenLevels(context, activity) }
    DisposableEffect(Unit) { onDispose { levels.release() } }
    var lastJump by remember { mutableLongStateOf(0L) }
    fun jump(seconds: Int) {
        if (!video.seekable) return
        val now = System.currentTimeMillis()
        val before = (flash as? Flash.Jump)?.seconds?.takeIf { now - lastJump < 900 && it > 0 == seconds > 0 } ?: 0
        lastJump = now
        video.seek(video.position() + seconds)
        flash = Flash.Jump(before + seconds)
        touched++
    }

    val barsNow by rememberUpdatedState(bars)
    BoxWithConstraints(
        Modifier.fillMaxSize().clipToBounds()
            .semantics { onClick(tr(if (bars) R.string.video_hide_controls else R.string.video_show_controls)) { if (locked) peek = !peek else show(!barsNow); true } }
            .pointerInput(video, locked) {
                detectTapGestures(
                    onDoubleTap = if (locked) null else { at ->
                        when {
                            at.x < size.width * 0.4f -> jump(-settings.videoJump)
                            at.x > size.width * 0.6f -> jump(settings.videoJump)
                            else -> video.toggle()
                        }
                    },
                    onTap = { if (locked) peek = !peek else show(!barsNow) },
                )
            }
            .pointerInput(video, locked) {
                if (locked) return@pointerInput
                var brightness: Boolean? = null
                var value = 0f
                detectVerticalDragGestures(
                    onDragStart = { at ->
                        // dai bordi in alto e in basso il gesto è di Android; in mezzo non cambia niente
                        val inside = at.y in size.height * 0.08f..size.height * 0.92f
                        brightness = if (!inside) null else if (at.x < size.width * 0.4f) true else if (at.x > size.width * 0.6f) false else null
                        brightness?.let { value = levels.get(it) }
                    },
                    onVerticalDrag = { change, dy ->
                        brightness?.let {
                            change.consume()
                            // due terzi dello schermo vanno da zero al massimo
                            value = (value - dy / (size.height * 0.66f)).coerceIn(0f, 1f)
                            levels.set(it, value)
                            flash = Flash.Level(it, value)
                        }
                    },
                )
            }
            // l'ultimo della fila vede il dito per primo: quando il gesto è suo, tocchi e scorrimenti non partono più
            .pointerInput(video, locked) {
                if (locked) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown()
                    if (!video.playing || !heldStill(down)) return@awaitEachGesture
                    val start = settings.holdSpeed
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    try {
                        video.hold(start)
                        while (true) {
                            val event = awaitPointerEvent()
                            val finger = event.changes.firstOrNull { it.id == down.id }
                            event.changes.forEach { it.consume() }
                            if (finger?.pressed != true) break
                            val x = HoldSpeed.at((finger.position.x - down.position.x).toDp().value, start)
                            if (x != start) show(true)   // cambiando velocità servono la barra e il tempo
                            video.hold(x)
                        }
                    } finally {
                        video.release()
                    }
                }
            },
        Alignment.Center,
    ) {
        val r = video.ratio.takeIf { it > 0 } ?: (16f / 9f)
        val wide = maxWidth / maxHeight > r
        // «adatta» tocca due bordi, «riempi» tutti e quattro tagliando quello che avanza
        val size = if (wide != (fill && !small)) Modifier.requiredSize(maxHeight * r, maxHeight) else Modifier.requiredSize(maxWidth, maxWidth / r)
        AndroidView({ surface.also(video.player::setVideoSurfaceView) }, size)
        if (!video.shown && video.notice == null) Poster(file)
        AndroidView({ SubtitleView(it).apply { setUserDefaultStyle(); setUserDefaultTextSize() } }, if (fill) Modifier.fillMaxSize() else size) { it.setCues(video.cues) }

        val problem = video.problem
        when {
            small -> Unit
            problem != null -> ProblemNote(problem.toString(), openWith)
            locked -> if (peek || exploring) UnlockButton(Modifier.align(Alignment.BottomCenter)) { locked = false; show(true) }
            else -> {
                if (video.loading && video.wanted && !bars && video.held == null) CircularProgressIndicator(color = Color.White)
                if (bars) VideoControls(video, settings.videoJump, position, dragging, flash == null && video.held == null, full, fill, onDrag = { dragging = it }, onSeek = { position = it; touched++ }, onUse = { touched++; paused = !video.wanted }, onJump = ::jump,
                    onLock = { locked = true; peek = true; show(false) }, onFill = { fill = !fill; touched++ }, onFull = { full = !full; touched++ }, onSheet = { sheet = it })
                video.notice?.let { NoticeBar(it, openWith, Modifier.align(Alignment.TopCenter), bars) }
            }
        }
        val held = video.held
        if (!small && held != null) FlashView(Flash.Speed(held), Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 72.dp))
        else if (!small) flash?.let { FlashView(it) }
    }

    sheet?.let { s ->
        VideoSheets(video, s, onSheet = { sheet = it }, onSubtitles = { ok -> flash = Flash.Message(UiText(if (ok) R.string.video_subtitles_added else R.string.video_subtitles_none)) },
            // di quello che non lascia tracce niente finestra sopra le altre app, e niente fotogrammi nella galleria
            onSmall = if (!file.leavesTraces) null else ({
                sheet = null
                show(false)
                if (activity?.enterSmall(video.ratio) != true) flash = Flash.Message(UiText(R.string.video_no_small_window))
            }),
            onFrame = if (!file.leavesTraces) null else ({
                sheet = null
                scope.launch { flash = Flash.Message(UiText(if (saveFrame(context, surface, video.pixels, title, video.position())) R.string.video_frame_saved else R.string.video_frame_not_saved)) }
            }))
    }
}

/** Vero se il dito di [down] resta fermo e da solo abbastanza da essere una pressione lunga. */
private suspend fun AwaitPointerEventScope.heldStill(down: PointerInputChange): Boolean = withTimeoutOrNull(HOLD_TIME) {
    while (true) {
        val event = awaitPointerEvent()
        val finger = event.changes.singleOrNull()
        if (finger == null || !finger.pressed || finger.isConsumed || (finger.position - down.position).getDistance() > viewConfiguration.touchSlop) break
    }
} == null

@Composable
private fun PictureInPicture(activity: ComponentActivity?, onChange: (Boolean) -> Unit) {
    val change by rememberUpdatedState(onChange)
    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { change(it.isInPictureInPictureMode) }
        activity?.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity?.removeOnPictureInPictureModeChangedListener(listener) }
    }
}

/** Toglie le barre di Android finché [hide] è vero; scorrendo dal bordo tornano per un momento. */
@Composable
private fun Immersive(activity: ComponentActivity?, hide: Boolean) {
    val view = LocalView.current
    val control = remember(activity) { activity?.window?.let { WindowCompat.getInsetsController(it, view) } } ?: return
    DisposableEffect(hide) {
        control.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        if (hide) control.hide(WindowInsetsCompat.Type.systemBars())
        onDispose { control.show(WindowInsetsCompat.Type.systemBars()) }
    }
}
