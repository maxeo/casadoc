package net.maxeo.casadoc.ui.camera

import android.Manifest
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.SurfaceTexture
import android.media.AudioDeviceInfo
import android.hardware.SensorManager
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
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.VideoStudio
import net.maxeo.casadoc.camera.*
import net.maxeo.casadoc.ui.CameraPermission
import net.maxeo.casadoc.ui.LightSystemIcons
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.pages.Appearance
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.ui.edit.appearanceName
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import android.os.SystemClock
import net.maxeo.casadoc.camera.recordingRotation
import net.maxeo.casadoc.video.FaceFollow
import net.maxeo.casadoc.video.PairGeometry
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.turned

@Composable
internal fun CameraScreen(reserved: Reserved, studio: VideoStudio, target: CameraTarget, making: CameraMaking? = null, guided: Boolean = false, guide: () -> Unit = {}, reveal: (File) -> Unit) {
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
        val controller = remember(studio, project, photo, making) { CameraController(reserved, context, studio, target, making, view) }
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
        val hidden = guided || studio.playback != null
        LifecycleResumeEffect(controller, hidden) {
            if (!hidden) controller.resume()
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
        if (!hidden) VolumeKeys(controller::shutter)
        BackHandler { controller.back() }
        if (photo) PhotoCameraContent(controller, making!!, guide)
        else CameraContent(controller, guide) {
            studio.lastTake?.let { take ->
                TakeCard(take, { studio.lastTake = null }, { studio.playback = take.file }, controller::edit, {
                    studio.camera = null
                    reveal(take.file)
                })
            }
        }
        LaunchedEffect(controller) { snapshotFlow { controller.details() }.collect { controller.syncTake() } }
    }
}

/** I tasti del volume scattano e avviano la ripresa. Coi fogli aperti sono di nuovo del volume: quelli hanno una finestra loro. */
@Composable
private fun VolumeKeys(press: () -> Unit) {
    val activity = LocalActivity.current as? MainActivity ?: return
    val current by rememberUpdatedState(press)
    DisposableEffect(activity) {
        activity.volumeKeys = { current() }
        onDispose { activity.volumeKeys = null }
    }
}

private fun Context.hasMicPermission() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

internal enum class SecondButton { OFF, ON, LIMITED, NOT_READY, UNAVAILABLE }

/** Quello che si dice per un attimo al centro: un oggetto nuovo ogni volta, anche se le parole sono le stesse. */
internal class Said(val text: String)

internal class CameraController(
    reserved: Reserved,
    private val context: Context,
    private val studio: VideoStudio,
    private val target: CameraTarget,
    private val making: CameraMaking?,
    private val view: View,
) {
    private val exit = studio.cameraExit
    val projectMode = target is CameraTarget.Project
    val photo = target is CameraTarget.Photo
    private val twoCameras = target.twoCameras
    val burst = making?.request?.burst == true
    private val preferences = context.getSharedPreferences("camera_controls", Context.MODE_PRIVATE)
    var flash by mutableStateOf(Flash.valueOf(preferences.getString("flash", Flash.AUTO.name) ?: Flash.AUTO.name))
        private set
    var format by mutableStateOf(if (burst) PhotoFormat.CLASSIC else PhotoFormat.valueOf(preferences.getString("format", PhotoFormat.CLASSIC.name) ?: PhotoFormat.CLASSIC.name))
        private set
    var grid by mutableStateOf(preferences.getBoolean("grid", false))
        private set
    var level by mutableStateOf(preferences.getBoolean("level", false))
        private set
    var mirror by mutableStateOf(preferences.getBoolean("mirror", false))
        private set
    var steady by mutableStateOf(Steady.valueOf(preferences.getString("steady", Steady.ON.name) ?: Steady.ON.name))
        private set
    /** In passi della fotocamera; [exposed] è quella su cui si è toccato. */
    var exposure by mutableIntStateOf(0)
        private set
    private var exposed by mutableIntStateOf(0)
    var paused by mutableStateOf(false)
        private set
    var said by mutableStateOf<Said?>(null)
    var timer by mutableIntStateOf(0)
        private set
    var counting by mutableIntStateOf(0)
        private set
    val hasFlash get() = lenses.firstOrNull()?.flash == true
    /** Nei video il flash è una luce che resta accesa: vale anche se ce l'ha solo la seconda, finché è accesa. */
    var torch by mutableStateOf(false)
        private set
    val hasTorch get() = !photo && (hasFlash || pair != null && company.any { it.flash })
    val saving get() = phase == Phase.SAVING
    val shooting get() = phase == Phase.SHOOTING
    private var plan by mutableStateOf<CameraPlan?>(null)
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
    /** La coppia che si sta usando; null con una fotocamera sola, anche se la seconda è pronta. */
    var pair by mutableStateOf<Duo?>(null)
        private set
    /** La coppia di cui si può accendere la seconda, e le sue fotocamere: la prima è quella di adesso. */
    private var duo by mutableStateOf<Duo?>(null)
    private var company by mutableStateOf(emptyList<Lens>())
    private var second by mutableStateOf(Second.GONE)
    private val limits = mutableStateMapOf<List<Lens>, Set<Quality>>()
    private val unready = mutableSetOf<Duo>()
    /** Una coppia che il telefono non dichiara si apre solo a chi la chiede, finché una ripresa non ha mostrato che funziona. */
    private var proven = preferences.getBoolean("undeclared_pair", false)
    private val unproven get() = if (proven) emptySet() else plan?.guessed.orEmpty()
    var keepReady by mutableStateOf(preferences.getBoolean("second_ready", true))
        private set
    var seconds by mutableIntStateOf(0)
        private set
    var volume by mutableFloatStateOf(0f)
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
    var look by mutableStateOf((VideoProjects.decodeLook(preferences.getString("pair_look", null)) ?: PairLook()).copy(swapped = false))
        private set
    var arranging by mutableStateOf(false)
    /** Mentre si conta non si cambia niente. */
    val free get() = ready && counting == 0
    var recordingDegrees by mutableStateOf<Int?>(null)
        private set
    var filter by mutableStateOf<CameraFilter?>(null)
        private set
    /** La striscia dei filtri e il pannello della luce a mano stanno nello stesso posto: aprendone uno l'altro si chiude. */
    var filtersOpen by mutableStateOf(false)
        private set
    fun toggleFilters() {
        filtersOpen = !filtersOpen
        if (filtersOpen) manualOpen = false
    }
    /** Nelle pagine di un PDF l'aspetto scelto; dal vivo se ne vedono solo i colori. */
    val pageLook get() = making?.takeIf { burst }?.pageLook
    fun name(look: Appearance) = context.getString(appearanceName(look))
    var zoomSeconds by mutableIntStateOf(0)
        private set
    private var lock by mutableStateOf(false)
    var locked: Boolean
        get() = lock
        set(value) {
            lock = value
            if (!value) point = null
            adjust(value)
            say(R.string.cam_tool_lock, onOff(value))
        }

    var mode by mutableStateOf(PhotoMode.NORMAL)
        private set
    var full by mutableStateOf(false)
        private set
    var speed by mutableStateOf<Speed>(Speed.Normal)
        private set
    var manual by mutableStateOf(Manual())
        private set
    private var byHand by mutableStateOf(false)
    var manualOpen
        get() = byHand
        set(value) {
            byHand = value
            if (value) filtersOpen = false
        }
    val manualLimits get() = lenses.firstOrNull()?.manual
    val longestTime get() = if (photo) 4_000_000_000L else 1_000_000_000L / taken.fps
    val photoModes get() = listOf(PhotoMode.NORMAL) + lenses.firstOrNull()?.modes?.keys.orEmpty()
    val speeds get() = speeds(lenses.firstOrNull()?.slow.orEmpty())
    val megapixels get() = ((lenses.firstOrNull()?.fullSize?.size?.pixels ?: 0) / 1_000_000f).roundToInt()
    /** La qualità con cui si registra adesso: il rallentatore ha la sua. */
    val taken get() = lenses.firstOrNull()?.slow?.firstOrNull { it.fps == (speed as? Speed.Slow)?.fps } ?: quality

    fun choose(next: PhotoMode) {
        if (phase != Phase.PREVIEW) return
        mode = next
        full = false
        manual = Manual()
        manualOpen = false
        zoom = 1f
        point = null
        lock = false
        say(R.string.cam_mode, context.getString(next.label))
        preview()
    }

    private fun full(on: Boolean) {
        if (phase != Phase.PREVIEW) return
        full = on
        mode = PhotoMode.NORMAL
        say(R.string.cam_full, onOff(on))
        preview()
    }

    fun choose(next: Speed) {
        if (phase != Phase.PREVIEW) return
        speed = next
        if (next is Speed.Slow) manual = Manual()
        if (next != Speed.Normal) pair = null
        said = Said(name(next))
        preview()
    }

    fun name(speed: Speed): String = when (speed) {
        Speed.Normal -> context.getString(R.string.cam_normal)
        is Speed.Slow -> context.getString(R.string.cam_slow, speed.times)
        is Speed.Fast -> context.getString(R.string.cam_fast, speed.times)
    }

    fun manual(next: Manual) {
        manual = next
        adjust()
    }

    /** Durante la ripresa il timer non ha più niente da contare, e la velocità non si cambia. */
    fun changeable(tool: CameraTool) = !(recording && (tool == CameraTool.TIMER || tool == CameraTool.SPEED))

    /** Tenendo premuto si scatta di fila solo dove si tiene più di una foto. */
    val canBurst get() = photo && making?.request?.owner == CameraOwner.NEW_PHOTO && mode == PhotoMode.NORMAL && !full
    var burstTaken by mutableIntStateOf(0)
        private set
    private var burstStop = AtomicBoolean()

    fun startBurst(most: Int = MOST) {
        if (!canBurst || !free || phase != Phase.PREVIEW) return
        val file = making?.request?.file ?: return
        val look = filter
        val shape = format
        val turned = mirror && CameraTool.MIRROR in marks
        val stop = AtomicBoolean()
        burstStop = stop
        phase = Phase.SHOOTING
        engine.burst(file, (view.display?.rotation ?: 0) * 90, most, stop, { burstTaken = it }) {
            burstTaken = 0
            making.burstTaken(file, it, shape, look, turned)
        }
    }

    fun endBurst() = burstStop.set(true)

    private var canShoot by mutableStateOf(false)
    /** Lo sfocato si vede nel video ma in una foto non si può mettere: finché c'è, durante la ripresa non si scatta. */
    val canSnap get() = canShoot && filter?.takeIf { it.visible }?.onPhotos != false
    var snapping by mutableStateOf(false)
        private set

    /** Una foto senza fermare la ripresa: va subito al suo posto. */
    fun snap() {
        if (!recording || !canSnap || snapping) return
        val snaps = making?.snaps ?: studio.snaps(project?.id)
        snapping = true
        val look = filter?.takeIf { it.visible }
        val both = making?.keepPlain != false
        val keep = { shot: File -> if (!snaps.keep(shot, look, both)) view.post { say(R.string.cam_filter_failed) } }
        engine.snap((view.display?.rotation ?: 0) * 90, snaps::file, { keep(it) }) {
            snapping = false
            if (it) said = Said(context.getString(R.string.cam_snap_saved))
        }
    }

    private val hasLevel = context.getSystemService(SensorManager::class.java).levelSensor() != null
    private val scene get() = ToolScene(photo, burst, lenses.getOrNull(zoomIndex), plan?.singles?.any { it.front } == true, hasLevel)
    val tools get() = cameraTools(scene)
    val marks get() = markedTools(scene, ToolValues(lock, timer.takeIf { !photo } ?: 0, zoomSeconds, mirror, steady, mode, full, speed, manual.any))
    val steadyNow get() = lenses.firstOrNull()?.steady(steady) ?: Steady.ON
    val canSwitch get() = making?.request?.switchable == true
    val canSwitchNow get() = phase == Phase.PREVIEW && counting == 0
    fun switchTo(video: Boolean) { if (canSwitchNow && video == photo) making?.switch(video) }

    /** Tocca un comando del pannello: accende, spegne o passa alla scelta dopo. */
    fun use(tool: CameraTool) {
        when (tool) {
            // queste si aprono dal pannello
            CameraTool.MODE, CameraTool.SPEED, CameraTool.MANUAL -> Unit
            CameraTool.FULL -> full(!full)
            CameraTool.LOCK -> locked = !locked
            CameraTool.TIMER -> cycleTimer()
            CameraTool.GRID -> {
                grid = !grid
                remember("grid", grid)
                say(R.string.cam_grid, onOff(grid))
            }
            CameraTool.LEVEL -> {
                level = !level
                remember("level", level)
                say(R.string.cam_level, onOff(level))
            }
            CameraTool.SLOW_ZOOM -> slowZoom(SLOW_ZOOMS.after(zoomSeconds))
            CameraTool.MIRROR -> {
                mirror = !mirror
                remember("mirror", mirror)
                say(R.string.cam_mirror, onOff(mirror))
            }
            CameraTool.STEADY -> steady(lenses.firstOrNull()?.steady.orEmpty().ifEmpty { return }.after(steadyNow))
        }
    }

    /** Toglie una scelta segnata sull'immagine. */
    fun clear(tool: CameraTool) = when (tool) {
        CameraTool.MODE -> choose(PhotoMode.NORMAL)
        CameraTool.SPEED -> choose(Speed.Normal)
        CameraTool.MANUAL -> manual(Manual())
        CameraTool.SLOW_ZOOM -> slowZoom(0)
        CameraTool.TIMER -> timer(0)
        CameraTool.STEADY -> steady(Steady.ON)
        else -> use(tool)
    }

    private fun slowZoom(seconds: Int) {
        zoomSeconds = seconds
        say(R.string.cam_slow_zoom, seconds(seconds))
    }

    private fun steady(next: Steady) {
        steady = next
        preferences.edit().putString("steady", next.name).apply()
        adjust()
        say(R.string.cam_steady, context.getString(next.label))
    }

    private fun remember(key: String, on: Boolean) = preferences.edit().putBoolean(key, on).apply()
    private fun onOff(on: Boolean) = context.getString(if (on) R.string.office_on else R.string.office_off)
    fun seconds(n: Int) = if (n == 0) onOff(false) else Formats.duration(n.toLong())

    /** Il nome di una scelta e com'è adesso, al centro dello schermo. */
    fun say(name: Int, value: String) {
        said = Said(context.getString(R.string.cam_said, context.getString(name), value))
    }

    val exposureRange get() = lenses.getOrNull(exposed)?.exposure ?: 0..0
    val exposureStops get() = exposure * (lenses.getOrNull(exposed)?.exposureStep ?: 0f)

    fun expose(steps: Int) {
        val next = steps.coerceIn(exposureRange)
        if (next == exposure) return
        exposure = next
        adjust()
        if (point != null) refocusLater()
    }
    val canRetry get() = active && failed && phase == Phase.CLOSED && lenses.isNotEmpty()
    val ready get() = phase == Phase.PREVIEW || recording
    val recording get() = phase == Phase.RECORDING
    val choices get() = lenses.firstOrNull()?.let { qualityChoices(it, company, limits[company]) }.orEmpty()
    private val twoAllowed get() = choices.any { it.quality == quality && it.second != null }
    val secondQuality get() = choices.firstOrNull { it.quality == quality }?.second
    /** Un tocco arrivato mentre la seconda si accende o si spegne vale appena ha finito. */
    private var wanted by mutableStateOf<Boolean?>(null)
    val secondShown get() = wanted ?: (pair != null || second == Second.STARTING)
    val secondButton get() = when {
        pair != null -> SecondButton.ON
        recording && lenses.size < 2 && duo == null && unproven.any { it in pairs } -> SecondButton.NOT_READY
        duo == null || choices.none { it.second != null } -> SecondButton.UNAVAILABLE
        !twoAllowed -> SecondButton.LIMITED
        recording && second == Second.GONE && lenses.size == 2 -> SecondButton.UNAVAILABLE
        recording && lenses.size < 2 -> SecondButton.NOT_READY
        else -> SecondButton.OFF
    }
    private val zoomIndex get() = if (pair != null && look.layout == PairLayout.SECOND) 1 else 0
    val zoomButtons get() = lenses.getOrNull(zoomIndex)?.zoomButtons.orEmpty()
    val canFlip get() = pair != null || plan?.singles?.any { it.front != lenses.firstOrNull()?.front } == true
    val projectName get() = project?.name
    val canEdit get() = projectMode && project != null && (phase == Phase.PREVIEW || phase == Phase.CLOSED)

    private val engine = CameraEngine(reserved, context, studio.projects, target, if (target is CameraTarget.Video) ({ making?.recordingFile() }) else studio::recordingFile, { catalog, existing ->
        if (closed) return@CameraEngine
        plan = catalog
        project = exit?.newest?.let { studio.projects.load(it) } ?: existing
        newProject = project == null
        pairs = if (twoCameras) catalog.pairs.keys.toList() else emptyList()
        // senza una dichiarazione il 4K non si azzarda
        for (duo in catalog.guessed) catalog.pairs.getValue(duo).let { both -> for (order in listOf(both, both.reversed())) limits[order] = setOf(fullHd) }
        if (catalog.singles.isEmpty()) {
            if (projectMode) {
                say(R.string.capture_unavailable)
                studio.camera = null
            } else unavailable()
        } else select(catalog.singles.first())
    }, { next ->
        phase = next
        if (next == Phase.PREVIEW || next == Phase.CLOSED) recordingDegrees = null
        if (next != Phase.RECORDING) {
            paused = false
            canShoot = false
        }
        if (exit?.leaving == true) {
            if (next == Phase.RECORDING) record()
            if (next == Phase.CLOSED) leaveProject()
        }
    }, { peak, elapsed, inputs ->
        volume = peak
        seconds = elapsed
        devices = inputs
        if (mic != null && inputs.none { it.id == mic?.id }) mic = null
    }, ::say, { saved, clips, reason ->
        project = saved
        newProject = false
        prove(clips)
        exit?.saved(saved.id)
        studio.lastTake = SavedTake(saved, clips, reason)
        syncTake()
    }, { prove(it); making?.recorded(it) }, ::unavailable, { reduced ->
        if (reduced) {
            quality = fullHd
            say(R.string.capture_hd)
        } else {
            refuse()
            phase = Phase.CLOSED
            plan?.let { select(it.singles.first()) }
            say(R.string.capture_single)
        }
    }, { state, opened -> if (opened == lenses) secondNow(state) }, { opened ->
        if (opened == lenses) {
            lenses = opened.take(1)
            duo?.let(unready::add)
            duo = null
            company = emptyList()
            secondNow(Second.GONE)
        }
    }, answer@{ asked, accepted ->
        // di una coppia non dichiarata il telefono direbbe sempre di no
        if (plan?.let { p -> p.guessed.any { p.pairs.getValue(it).toSet() == asked.toSet() } } == true) return@answer
        limits[asked] = accepted
        if (asked == company && !twoAllowed) {
            if (pair != null) say(R.string.capture_single)
            if (accepted.isEmpty()) refuse()
            if (phase == Phase.PREVIEW && lenses.size > 1) {
                pair = null
                preview()
            }
        }
    }, ::face, { on ->
        paused = on
        said = Said(context.getString(if (on) R.string.cam_paused else R.string.audio_resume))
        if (!on) wish()
    }, { canShoot = it }, {
        mode = PhotoMode.NORMAL
        full = false
        say(R.string.cam_mode_failed)
        preview()
    })

    fun pauseRecording() {
        if (recording && speed == Speed.Normal) engine.pause(!paused)
    }

    /** Un tocco sulla seconda arrivato mentre non si poteva. */
    private fun wish() {
        val on = wanted ?: return
        if (second == Second.STARTING || second == Second.STOPPING || paused) return
        wanted = null
        if (recording && second != Second.GONE && on != (second == Second.ON)) engine.second(on)
    }

    private fun prove(clips: List<Clip>) {
        if (proven || duo !in plan?.guessed.orEmpty() || clips.none { it.second != null }) return
        proven = true
        preferences.edit().putBoolean("undeclared_pair", true).apply()
    }

    /** Questa coppia non va: se è quella del foglio «Due camere» sparisce anche da lì. */
    private fun refuse() {
        val refused = duo ?: return
        unready += refused
        if (company == plan?.pairs?.get(refused)) pairs = pairs - refused
        duo = null
        company = emptyList()
    }

    private fun secondNow(state: Second) {
        second = state
        val shown = duo.takeIf { state == Second.ON }
        wish()
        if (state == Second.STARTING || shown == pair) return
        val index = zoomIndex
        pair = shown
        if (!hasTorch) torch = false
        if (shown == null) {
            if (point?.index == 1) point = null
            if (exposed == 1) unexpose()
            rememberLook()
        }
        if (index != zoomIndex) {
            animation?.cancel()
            zoom = 1f
        }
        if (phase == Phase.PREVIEW || recording) adjust()
    }

    private fun rememberLook() {
        val index = company.indexOfFirst { it.front }
        val chosen = if (index < 0) look else look.withFraming(index, follow.chosen(look.framing(index)))
        preferences.edit().putString("pair_look", VideoProjects.encode(chosen)).apply()
    }

    private val follow = FaceFollow()
    var following by mutableStateOf(preferences.getBoolean("follow_face", true))
        private set
    val canFollow get() = company.any { it.front && it.faces }

    fun follow(on: Boolean) {
        following = on
        preferences.edit().putBoolean("follow_face", on).apply()
        adjust()
    }

    /** Il volto si segue nel riquadro o nella sua metà; a tutto schermo l'immagine resta ferma. */
    private fun face(lens: Lens, sensor: PairPoint) {
        val index = lenses.indexOf(lens)
        if (closed || !following || pair == null || arranging || index < 0 || look.layout != PairLayout.HALVES && !look.inset(index)) return
        val degrees = recordingDegrees ?: ((view.display?.rotation ?: 0) * 90)
        val geometry = PairGeometry(lenses.first().recordingAspect(degrees))
        val rect = geometry.slot(look, index) ?: return
        val point = sensor.turned(recordingRotation(lens.orientation, degrees, lens.front))
        changeLook(look.withFraming(index, follow.next(geometry, rect, lens.recordingAspect(degrees), look.framing(index), point, SystemClock.uptimeMillis())))
    }

    private fun unavailable() {
        if (!closed && active) making?.fallback()
    }

    private fun say(text: Int) {
        if (text == R.string.capture_lost || text == R.string.capture_unavailable) failed = true
        if (text == R.string.capture_second_lost || text == R.string.capture_second_unavailable) notice = context.getString(text)
        else Toast.makeText(context.applicationContext, context.getString(text), Toast.LENGTH_LONG).show()
    }

    /** Quello che riguarda la seconda fotocamera si legge nella schermata: un avviso di Android taglia dopo due righe. */
    var notice by mutableStateOf<String?>(null)

    fun retry() {
        if (canRetry) preview()
    }

    fun details() = Take(if (newProject) null else project?.id, filter, look)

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
            audio = context.hasMicPermission() && !muted
            engine.audio(audio, mic)
        }
        preview()
    }

    fun pause() {
        syncTake()
        active = false
        endBurst()
        counting = 0
        torch = false
        animation?.cancel()
        rememberLook()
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
        muted = false
        engine.audio(granted, mic)
        if (!granted) say(R.string.capture_muted)
    }

    fun microphone(device: AudioDeviceInfo?) {
        if (phase != Phase.PREVIEW) return
        if (!context.hasMicPermission()) ask() else {
            muted = false
            audio = true
            mic = device
            engine.audio(true, device)
        }
    }

    /** Spento da chi riprende: resta così finché non lo riaccende o chiude la fotocamera. */
    private var muted = false

    fun mute() {
        if (phase != Phase.PREVIEW) return
        muted = true
        audio = false
        engine.audio(false, mic)
    }

    fun surface(index: Int, texture: SurfaceTexture?) {
        textures[index] = texture
        if (index < lenses.size) preview()
    }

    private fun controls() = Controls(zoom, locked, point, if (hasFlash) flash else Flash.OFF, zoomIndex, torch && hasTorch, following && pair != null,
        exposure, exposed, steady, manual)

    private fun unexpose() {
        exposure = 0
        exposed = 0
    }

    private fun preview() {
        if (!active || closed || lenses.isEmpty()) return
        failed = false
        val main = base(lenses.first()).shaped(mode, full, speed)
        // Per accenderla mentre si registra, la seconda va aperta adesso.
        lenses = if (pair != null || twoCameras && keepReady && twoAllowed && speed == Speed.Normal) company else listOf(main)
        val surfaces = textures.take(lenses.size).filterNotNull()
        val config = if (surfaces.size == lenses.size) Setup(lenses, surfaces, taken, pair != null, if (speed == Speed.Normal) company else emptyList(), speed) else null
        engine.preview(config, controls())
    }

    /** La fotocamera com'è, senza la scelta di adesso. */
    private fun base(lens: Lens) = plan?.singles?.firstOrNull { it.id == lens.id && lens.physical == null } ?: lens

    /** Con [with] si accendono subito tutte e due; senza, la seconda resta pronta se si può. */
    private fun select(chosen: Lens, with: Pair<Duo, List<Lens>>? = null) {
        val main = base(chosen)
        mode = PhotoMode.NORMAL
        full = false
        manual = Manual()
        manualOpen = false
        val slow = speed as? Speed.Slow
        if (with != null || slow != null && main.slow.none { it.fps == slow.fps }) speed = Speed.Normal
        val next = with ?: if (twoCameras) plan?.standby(main, duo, unready + unproven + (Duo.entries - pairs.toSet())) else null
        animation?.cancel()
        point = null
        lock = false
        unexpose()
        zoom = 1f
        look = look.copy(swapped = false)
        duo = next?.first
        company = next?.second.orEmpty()
        pair = with?.first
        second = Second.GONE
        wanted = null
        lenses = listOf(main)
        if (!hasTorch) torch = false
        if (!photo && quality !in main.qualities) quality = main.qualities.first()
        if (with != null && !twoAllowed) {
            quality = choices.firstOrNull { it.second != null }?.quality ?: quality
            notice = context.getString(R.string.cam_quality_now, quality.size())
        }
        preview()
    }

    fun dual(value: Duo?) {
        if (recording || phase == Phase.STARTING || phase == Phase.SAVING) return
        val catalog = plan ?: return
        if (value != null && value !in pairs || value == pair) return
        val waiting = lenses.size == 2 && lenses.first().physical == null
        val wanted = catalog.pairs[value]
        when {
            value == null -> if (waiting) toggleSecond() else select(catalog.singles.first())
            waiting && value == duo && lenses.toSet() == wanted?.toSet() -> toggleSecond()
            wanted != null -> select(wanted.first(), value to wanted)
        }
    }

    /** Se la seconda è già pronta cambia solo lei, anche mentre si registra; se non si può lo dice. */
    fun toggleSecond() {
        if (!ready) return
        if (second == Second.STARTING || second == Second.STOPPING || paused) {
            wanted = !secondShown
            return
        }
        when (secondButton) {
            SecondButton.UNAVAILABLE -> {
                notice = context.getString(R.string.capture_second_unavailable)
                return
            }
            SecondButton.NOT_READY -> {
                notice = context.getString(R.string.cam_second_not_ready)
                return
            }
            SecondButton.LIMITED -> {
                val best = bestForTwo(choices, quality) ?: return
                val (now, other) = qualityNames(quality, best)
                notice = context.getString(R.string.cam_second_limit, now, other)
                return
            }
            SecondButton.OFF -> if (look.layout == PairLayout.FIRST || look.layout == PairLayout.SECOND || look.swapped) {
                changeLook(look.copy(layout = if (look.layout == PairLayout.HALVES) PairLayout.HALVES else PairLayout.INSET, swapped = false))
            }
            SecondButton.ON -> Unit
        }
        if (lenses.size == 2) engine.second(pair == null)
        else duo?.let { select(lenses.first(), it to company) }
    }

    fun ready(keep: Boolean) {
        keepReady = keep
        preferences.edit().putBoolean("second_ready", keep).apply()
        if (phase == Phase.PREVIEW && pair == null) preview()
    }

    fun flip() {
        if (!ready || counting > 0) return
        if (pair != null) changeLook(look.flipped())
        else if (!recording) plan?.singles?.firstOrNull { it.front != lenses.first().front }?.let { select(it) }
    }

    fun choose(value: Quality) {
        // si può scegliere anche mentre la fotocamera si sta ancora aprendo
        if (recording || phase == Phase.STARTING || phase == Phase.SAVING || value == quality || choices.none { it.quality == value }) return
        quality = value
        say(R.string.convert_quality, context.getString(R.string.cam_format, value.size(), value.fps))
        if (!twoAllowed) pair = null
        preview()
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

    fun toggleTorch() {
        torch = !torch
        adjust()
        say(R.string.cam_light, onOff(torch))
    }

    fun cycleFlash() {
        flash = Flash.entries[(flash.ordinal + 1) % Flash.entries.size]
        preferences.edit().putString("flash", flash.name).apply()
        adjust()
        said = Said(context.getString(when (flash) {
            Flash.AUTO -> R.string.cam_flash_auto
            Flash.ON -> R.string.cam_flash_on
            Flash.OFF -> R.string.cam_flash_off
        }))
    }

    fun cycleFormat() {
        format = PhotoFormat.entries[(format.ordinal + 1) % PhotoFormat.entries.size]
        preferences.edit().putString("format", format.name).apply()
        say(R.string.model_format, context.getString(format.label))
    }

    fun cycleTimer() = timer(TIMERS.after(timer))

    private fun timer(seconds: Int) {
        timer = seconds
        say(R.string.cam_timer, seconds(seconds))
    }

    fun choose(next: CameraFilter?) {
        filter = next
        say(R.string.cam_effects, context.getString(next.label(R.string.cam_none)))
    }

    /** Lo stesso filtro, più o meno forte. */
    fun strength(value: Float) {
        filter = filter?.copy(strength = value)
    }

    fun shutter() {
        if (counting > 0) {
            counting = 0
            return
        }
        if (!ready) return
        if (timer > 0 && !recording) counting = timer else fire()
    }

    private fun fire() = if (photo) shoot() else record()

    fun tick() {
        if (counting <= 0) return
        counting--
        if (counting == 0) fire()
    }

    private fun shoot() {
        val file = (making?.request?.target as? CameraTarget.Photo)?.file ?: return
        val look = filter
        val shape = format
        phase = Phase.SHOOTING
        engine.shoot(file, (view.display?.rotation ?: 0) * 90, mirror && CameraTool.MIRROR in marks) { making.photographed(file, shape, look) }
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
        // un punto nuovo si misura da capo
        exposure = 0
        exposed = index
        adjust(true)
        refocusLater()
    }

    private fun refocusLater() {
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
