package net.maxeo.casadoc.ui.camera

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.AudioDeviceInfo
import android.view.View
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.LifecycleResumeEffect
import net.maxeo.casadoc.CameraMaking
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoStudio
import net.maxeo.casadoc.camera.*
import net.maxeo.casadoc.ui.CameraPermission
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.VideoProject
import java.io.File
import kotlinx.coroutines.delay

@Composable
internal fun CameraScreen(studio: VideoStudio, target: CameraTarget, making: CameraMaking? = null, reveal: (File) -> Unit) {
    val photo = target is CameraTarget.Photo
    val project = target as? CameraTarget.Project
    fun leave() {
        if (making != null) making.cancel() else studio.camera = null
    }
    BackHandler { leave() }
    LightSystemIcons()
    CameraPermission {
        val context = LocalContext.current
        val view = LocalView.current
        val activity = LocalActivity.current
        var asked by rememberSaveable { mutableStateOf(false) }
        val controller = remember(studio, project, photo, making) { CameraController(context, studio, target, making, view) }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { controller.permission(it) }
        controller.ask = { request.launch(Manifest.permission.RECORD_AUDIO) }
        LaunchedEffect(controller) {
            controller.load()
            if (!photo && !asked && !context.hasMicPermission()) {
                asked = true
                controller.ask()
            }
        }
        DisposableEffect(controller) {
            val previous = activity?.requestedOrientation
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
            onDispose {
                controller.close()
                if (previous != null) activity.requestedOrientation = previous
            }
        }
        val playback = studio.playback
        LifecycleResumeEffect(controller, playback) {
            if (playback == null) controller.resume()
            onPauseOrDispose { controller.pause() }
        }
        LaunchedEffect(controller, controller.counting) {
            if (controller.counting > 0) {
                delay(1_000)
                controller.tick()
            }
        }
        DisposableEffect(controller.recording) {
            val previous = view.keepScreenOn
            if (controller.recording) view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
        BackHandler { controller.back() }
        if (photo) PhotoCameraContent(controller, making!!)
        else CameraContent(controller) {
            studio.lastTake?.let { take ->
                TakeCard(take, { studio.playback = take.clip.file }, controller::edit, {
                    studio.camera = null
                    reveal(take.clip.file)
                })
            }
        }
        LaunchedEffect(controller) { snapshotFlow { controller.details() }.collect { controller.syncTake() } }
    }
}

private fun Context.hasMicPermission() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal class CameraController(
    private val context: Context,
    private val studio: VideoStudio,
    private val target: CameraTarget,
    private val making: CameraMaking?,
    private val view: View,
) {
    private val exit = studio.cameraExit
    val projectMode = target is CameraTarget.Project
    val photo = target is CameraTarget.Photo
    val burst = making?.request?.burst == true
    private val preferences = context.getSharedPreferences("camera_controls", Context.MODE_PRIVATE)
    var flash by mutableStateOf(Flash.valueOf(preferences.getString("flash", Flash.AUTO.name) ?: Flash.AUTO.name))
        private set
    var format by mutableStateOf(if (burst) PhotoFormat.CLASSIC else PhotoFormat.valueOf(preferences.getString("format", PhotoFormat.CLASSIC.name) ?: PhotoFormat.CLASSIC.name))
        private set
    var grid by mutableStateOf(preferences.getBoolean("grid", false))
        private set
    var timer by mutableIntStateOf(0)
        private set
    var counting by mutableIntStateOf(0)
        private set
    val hasFlash get() = lenses.firstOrNull()?.flash == true
    val saving get() = phase == Phase.SAVING
    val shooting get() = phase == Phase.SHOOTING
    private var plan: CameraPlan? = null
    private var project by mutableStateOf<VideoProject?>(null)
    private var phase by mutableStateOf(Phase.CLOSED)
    private var point: Point? = null
    private val continuousFocus = Runnable {
        if (!locked && point != null) {
            point = null
            adjust()
        }
    }
    private var active by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var closed = false
    private var animation: ValueAnimator? = null
    private val textures = arrayOfNulls<SurfaceTexture>(2)
    var ask: () -> Unit = {}
    var lenses by mutableStateOf(emptyList<Lens>())
        private set
    var pairs by mutableStateOf(emptyList<Duo>())
        private set
    var pair by mutableStateOf<Duo?>(null)
        private set
    var seconds by mutableIntStateOf(0)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var audio by mutableStateOf(!photo && context.hasMicPermission())
        private set
    var devices by mutableStateOf(emptyList<AudioDeviceInfo>())
        private set
    var mic by mutableStateOf<AudioDeviceInfo?>(null)
        private set
    var quality by mutableStateOf(fullHd)
        private set
    var zoom by mutableFloatStateOf(1f)
        private set
    var newProject by mutableStateOf(true)
    var look by mutableStateOf(PairLook())
        private set
    var arranging by mutableStateOf(false)
    var recordingDegrees by mutableStateOf<Int?>(null)
        private set
    var effect by mutableStateOf<EffectKind?>(null)
    var zoomSeconds by mutableIntStateOf(3)
    private var lock by mutableStateOf(false)
    var locked: Boolean
        get() = lock
        set(value) {
            lock = value
            if (!value) point = null
            adjust(value)
        }
    val canRetry get() = active && failed && phase == Phase.CLOSED && lenses.isNotEmpty()
    val ready get() = phase == Phase.PREVIEW || recording
    val recording get() = phase == Phase.RECORDING
    val qualities get() = if (lenses.isEmpty()) emptyList() else qualitiesFor(lenses)
    private val zoomIndex get() = if (pair != null && look.layout == PairLayout.SECOND) 1 else 0
    val zoomButtons get() = lenses.getOrNull(zoomIndex)?.zoomButtons.orEmpty()
    val canFlip get() = pair != null || plan?.singles?.any { it.front != lenses.firstOrNull()?.front } == true
    val projectName get() = project?.name
    val canEdit get() = projectMode && project != null && (phase == Phase.PREVIEW || phase == Phase.CLOSED)

    private val engine = CameraEngine(context, studio.projects, target, (target as? CameraTarget.Video)?.let { making?.recordingFile() }, { catalog, existing ->
        if (closed) return@CameraEngine
        plan = catalog
        project = exit?.newest?.let { studio.projects.load(it) } ?: existing
        newProject = project == null
        pairs = catalog.pairs.keys.toList()
        if (catalog.singles.isEmpty()) {
            if (projectMode) {
                say(R.string.capture_unavailable)
                studio.camera = null
            } else unavailable()
        } else select(listOf(catalog.singles.first()))
    }, { next ->
        phase = next
        if (next == Phase.PREVIEW || next == Phase.CLOSED) recordingDegrees = null
        if (exit?.leaving == true) {
            if (next == Phase.RECORDING) record()
            if (next == Phase.CLOSED) leaveProject()
        }
    }, { peak, elapsed, inputs ->
        level = peak
        seconds = elapsed
        devices = inputs
        if (mic != null && inputs.none { it.id == mic?.id }) mic = null
    }, ::say, { saved, clip, reason ->
        project = saved
        newProject = false
        exit?.saved(saved.id)
        studio.lastTake = SavedTake(saved, clip, reason)
        syncTake()
    }, { making?.recorded(listOf(it)) }, ::unavailable, { reduced ->
        if (reduced) {
            quality = fullHd
            say(R.string.capture_hd)
        } else {
            pairs = pairs - listOfNotNull(pair).toSet()
            phase = Phase.CLOSED
            dual(null)
            say(R.string.capture_single)
        }
    })

    private fun unavailable() {
        if (!closed && active) making?.fallback()
    }

    private fun say(text: Int) {
        if (text == R.string.capture_lost || text == R.string.capture_unavailable) failed = true
        Toast.makeText(context.applicationContext, context.getString(text), Toast.LENGTH_LONG).show()
    }

    fun retry() {
        if (canRetry) preview()
    }

    fun details() = Take(if (newProject) null else project?.id, effect, look)

    fun changeLook(next: PairLook) {
        if (next == look) return
        val index = zoomIndex
        look = next
        syncTake()
        if (recording) engine.pairLook(next)
        if (index != zoomIndex) {
            animation?.cancel()
            zoom = 1f
            adjust()
        }
    }

    fun syncTake() {
        engine.take = details()
    }

    fun load() = engine.load()
    fun resume() {
        active = true
        if (!photo) {
            audio = context.hasMicPermission()
            engine.audio(audio, mic)
        }
        preview()
    }

    fun pause() {
        syncTake()
        active = false
        counting = 0
        animation?.cancel()
        engine.preview(null, Controls())
    }

    fun close() {
        closed = true
        view.removeCallbacks(continuousFocus)
        animation?.cancel()
        engine.close()
    }

    fun permission(granted: Boolean) {
        audio = granted
        engine.audio(granted, mic)
        if (!granted) say(R.string.capture_muted)
    }

    fun microphone(device: AudioDeviceInfo?) {
        if (phase != Phase.PREVIEW) return
        if (!audio) ask() else {
            mic = device
            engine.audio(true, device)
        }
    }

    fun surface(index: Int, texture: SurfaceTexture?) {
        textures[index] = texture
        if (index < lenses.size) preview()
    }

    private fun controls() = Controls(zoom, locked, point, if (hasFlash) flash else Flash.OFF, zoomIndex)
    private fun preview() {
        if (!active || closed || lenses.isEmpty()) return
        failed = false
        val surfaces = textures.take(lenses.size).filterNotNull()
        val config = if (surfaces.size == lenses.size) Setup(lenses, surfaces, quality) else null
        engine.preview(config, controls())
    }

    private fun select(selected: List<Lens>) {
        animation?.cancel()
        point = null
        lock = false
        zoom = 1f
        look = look.copy(swapped = false)
        lenses = selected
        if (!photo && quality !in qualities) quality = qualities.first()
        preview()
    }

    fun dual(value: Duo?) {
        if (recording || phase == Phase.STARTING || phase == Phase.SAVING) return
        val catalog = plan ?: return
        if (value != null && value !in pairs) return
        pair = value
        select(catalog.pairs[value] ?: listOf(catalog.singles.first()))
    }

    fun flip() {
        if (!ready || counting > 0) return
        if (pair != null) changeLook(look.flipped())
        else if (!recording) plan?.singles?.firstOrNull { it.front != lenses.first().front }?.let { select(listOf(it)) }
    }

    fun choose(value: Quality) {
        if (phase == Phase.PREVIEW && value in qualities && value != quality) {
            quality = value
            preview()
        }
    }

    fun record() {
        if (!ready) return
        if (!recording) {
            if (!audio) say(R.string.capture_muted)
            if (projectMode) studio.lastTake = null
        }
        syncTake()
        phase = if (recording) Phase.SAVING else Phase.STARTING
        val degrees = (view.display?.rotation ?: 0) * 90
        if (phase == Phase.STARTING) recordingDegrees = degrees
        engine.record(degrees)
    }

    fun cycleFlash() {
        flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size]
        preferences.edit().putString("flash", flash.name).apply()
        adjust()
    }

    fun cycleFormat() {
        format = PhotoFormat.entries[(format.ordinal + 1) % PhotoFormat.entries.size]
        preferences.edit().putString("format", format.name).apply()
    }

    fun toggleGrid() {
        grid = !grid
        preferences.edit().putBoolean("grid", grid).apply()
    }

    fun cycleTimer() {
        timer = when (timer) { 0 -> 3; 3 -> 10; else -> 0 }
    }

    fun shutter() {
        if (counting > 0) {
            counting = 0
            return
        }
        if (!ready) return
        if (timer > 0) counting = timer else shoot()
    }

    fun tick() {
        if (counting <= 0) return
        counting--
        if (counting == 0) shoot()
    }

    private fun shoot() {
        val file = (making?.request?.target as? CameraTarget.Photo)?.file ?: return
        val look = effect
        val shape = format
        phase = Phase.SHOOTING
        engine.shoot(file, (view.display?.rotation ?: 0) * 90) { making.photographed(file, shape, look) }
    }

    fun edit() {
        if (canEdit) openEditor(project?.id, exit?.newest)
    }

    private fun openEditor(id: String?, newest: String?) {
        if (id != null) {
            studio.capturedProject = newest
            studio.open = id
        }
        studio.camera = null
    }

    private fun leaveProject() = openEditor(exit?.project, exit?.newest)

    fun back() {
        if (counting > 0) {
            counting = 0
            return
        }
        if (projectMode) {
            exit?.leave()
            if (recording) record()
            else if (!saving && phase != Phase.STARTING) leaveProject()
        } else if (recording) record()
        else if (!saving && phase != Phase.STARTING) making?.cancel()
    }

    fun focus(index: Int, x: Float, y: Float) {
        if (locked || shooting) return
        point = Point(index, x, y)
        adjust(true)
        view.removeCallbacks(continuousFocus)
        view.postDelayed(continuousFocus, 3000)
    }

    private fun adjust(trigger: Boolean = false) = engine.adjust(controls(), trigger)
    fun pinch(factor: Float) {
        animation?.cancel()
        val limits = lenses.getOrNull(zoomIndex)?.zoomRange ?: return
        zoom = (zoom * factor).coerceIn(limits)
        adjust()
    }

    fun zoomTo(value: Float) {
        animation?.cancel()
        animation = ValueAnimator.ofFloat(zoom, value).apply {
            duration = if (photo) 0 else zoomSeconds * 1000L
            addUpdateListener {
                zoom = it.animatedValue as Float
                adjust()
            }
            start()
        }
    }
}
