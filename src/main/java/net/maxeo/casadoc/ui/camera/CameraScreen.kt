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
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoStudio
import net.maxeo.casadoc.camera.*
import net.maxeo.casadoc.ui.CameraPermission
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.VideoProject

@Composable
internal fun CameraScreen(studio: VideoStudio, target: CameraTarget) {
    BackHandler { studio.camera = null }
    CameraPermission {
        val context = LocalContext.current
        val view = LocalView.current
        val activity = LocalActivity.current
        var asked by rememberSaveable { mutableStateOf(false) }
        val controller = remember(studio, target) { CameraController(context, studio, view) }
        val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { controller.permission(it) }
        controller.ask = { request.launch(Manifest.permission.RECORD_AUDIO) }
        LaunchedEffect(controller) {
            controller.load(target.project)
            if (!asked && !context.hasMicPermission()) {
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
        LifecycleResumeEffect(controller) {
            controller.resume()
            onPauseOrDispose { controller.pause() }
        }
        DisposableEffect(controller.recording) {
            val previous = view.keepScreenOn
            if (controller.recording) view.keepScreenOn = true
            onDispose { view.keepScreenOn = previous }
        }
        BackHandler { controller.back() }
        CameraContent(controller)
        LaunchedEffect(controller) { snapshotFlow { controller.details() }.collect { controller.syncTake() } }
    }
}

private fun Context.hasMicPermission() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal class CameraController(private val context: Context, private val studio: VideoStudio, private val view: View) {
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
    var audio by mutableStateOf(context.hasMicPermission())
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
    val canEdit get() = project != null && phase == Phase.PREVIEW

    private val engine = CameraEngine(context, studio.projects, { catalog, existing ->
        plan = catalog
        project = existing
        newProject = existing == null
        pairs = catalog.pairs.keys.toList()
        if (catalog.singles.isEmpty()) {
            say(R.string.capture_unavailable)
            if (!closed) studio.camera = null
        } else select(listOf(catalog.singles.first()))
    }, {
        phase = it
        if (it == Phase.PREVIEW || it == Phase.CLOSED) recordingDegrees = null
    }, { peak, elapsed, inputs ->
        level = peak
        seconds = elapsed
        devices = inputs
        if (mic != null && inputs.none { it.id == mic?.id }) mic = null
    }, ::say, {
        project = it
        newProject = false
        syncTake()
    }, { reduced ->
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

    fun load(id: String?) = engine.load(id)
    fun resume() {
        active = true
        audio = context.hasMicPermission()
        engine.audio(audio, mic)
        preview()
    }

    fun pause() {
        syncTake()
        active = false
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

    private fun controls() = Controls(zoom, locked, point, zoomIndex)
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
        if (quality !in qualities) quality = qualities.first()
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
        if (!ready) return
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
        if (!audio && !recording) say(R.string.capture_muted)
        syncTake()
        phase = if (recording) Phase.SAVING else Phase.STARTING
        val degrees = (view.display?.rotation ?: 0) * 90
        if (phase == Phase.STARTING) recordingDegrees = degrees
        engine.record(degrees)
    }

    fun edit() {
        if (canEdit) {
            studio.open = project?.id
            studio.camera = null
        }
    }

    fun back() {
        if (recording) record()
        else if (phase != Phase.SAVING && phase != Phase.STARTING) studio.camera = null
    }

    fun focus(index: Int, x: Float, y: Float) {
        if (locked) return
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
            duration = zoomSeconds * 1000L
            addUpdateListener {
                zoom = it.animatedValue as Float
                adjust()
            }
            start()
        }
    }
}
