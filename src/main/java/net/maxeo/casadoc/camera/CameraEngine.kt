package net.maxeo.casadoc.camera

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.*
import net.maxeo.casadoc.R
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.log.AppLog
import net.maxeo.casadoc.log.LogEvent
import net.maxeo.casadoc.video.*
import java.io.File
import java.text.DateFormat
import java.util.Date

internal data class Setup(val lenses: List<Lens>, val textures: List<SurfaceTexture>, val quality: Quality)
internal data class Take(val project: String?, val effect: EffectKind?, val look: PairLook)

/** Una coda per tutti i cambi di stato. Anche quando scompare la schermata la coda termina il salvataggio. */
internal class CameraEngine(
    context: Context,
    private val projects: VideoProjects,
    private val target: CameraTarget,
    private val output: File?,
    private val onPlan: (CameraPlan, VideoProject?) -> Unit,
    private val onPhase: (Phase) -> Unit,
    private val onMeter: (Float, Int, List<AudioDeviceInfo>) -> Unit,
    private val onMessage: (Int) -> Unit,
    private val onSaved: (VideoProject, Clip, Int?) -> Unit,
    private val onRecorded: (Clip) -> Unit,
    private val onUnavailable: () -> Unit,
    private val onFallback: (Boolean) -> Unit,
) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(CameraManager::class.java)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val worker = HandlerThread("Camera").apply { start() }
    private val events = HandlerThread("Camera2").apply { start() }
    private val callbacks = Handler(events.looper)
    private val queue = Handler(worker.looper)
    private val main = Handler(Looper.getMainLooper())
    private val state = CaptureState()
    private val microphones = Microphones(app)
    private var setup: Setup? = null
    private var session: CameraSession? = null
    private var movie: Recording? = null
    private var controls = Controls()
    private var mic: AudioDeviceInfo? = null
    private var sound = false
    // Android può chiedere di liberare spazio prima della soglia per chiudere gli MP4.
    @Volatile private var lowStorage = false
    @Suppress("DEPRECATION")
    private val storage = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            lowStorage = intent.action == Intent.ACTION_DEVICE_STORAGE_LOW
        }
    }
    private var since = 0L
    private var generation = 0
    @Volatile var take = Take(null, null, PairLook())
    private var pairCapture: PairCapture? = null

    fun pairLook(look: PairLook) {
        queue.post { sampleLook(look) }
    }

    private fun sampleLook(look: PairLook) {
        if (state.phase != Phase.RECORDING) return
        val source = session ?: return
        pairCapture?.sample(source.firstVideoNs, source.latestVideoNs, look)
    }

    @Suppress("DEPRECATION")
    fun load() {
        app.registerReceiver(storage, IntentFilter(Intent.ACTION_DEVICE_STORAGE_LOW).apply {
            addAction(Intent.ACTION_DEVICE_STORAGE_OK)
        })
        queue.post {
            val plan = runCatching { manager.catalog(target is CameraTarget.Photo) }.getOrElse { CameraPlan(emptyList(), emptyList(), emptySet()) }
            val project = (target as? CameraTarget.Project)?.id?.let { projects.load(it) }
            main.post { onPlan(plan, project) }
        }
    }

    private fun message(id: Int) { main.post { onMessage(id) } }

    private fun move(phase: Phase): Boolean {
        if (!state.move(phase)) return false
        main.post { onPhase(phase) }
        return true
    }

    fun preview(config: Setup?, settings: Controls) {
        queue.post {
            if (state.phase == Phase.RECORDING) save(reason())
            release()
            setup = config
            controls = settings
            if (config != null) openPreview()
        }
    }

    private fun openPreview() {
        val config = setup ?: return
        if (!move(Phase.OPENING)) return
        try {
            connect(config, emptyList())
            session!!.update(controls, controls.locked || controls.point != null)
            if (sound) microphones.start(mic)
            move(Phase.PREVIEW)
            if (target !is CameraTarget.Photo) queue.post(meter)
        } catch (e: Exception) {
            AppLog.warning("Camera2", LogEvent.RECORDER_START, e)
            release()
            if (config.lenses.size > 1) main.post { onFallback(false) }
            else if (target is CameraTarget.Project) message(R.string.capture_unavailable)
            else main.post(onUnavailable)
        }
    }

    private fun connect(config: Setup, outputs: List<android.view.Surface>) {
        val token = ++generation
        session = CameraSession(manager, callbacks, config.lenses, config.quality.fps) { interrupted(token) }
        session!!.configure(config.textures, outputs)
    }

    private fun interrupted(token: Int) {
        queue.post {
            if (token == generation) {
                if (state.phase == Phase.RECORDING) save(reason() ?: R.string.capture_lost)
                else {
                    release()
                    message(R.string.capture_lost)
                }
            }
        }
    }

    fun audio(enabled: Boolean, device: AudioDeviceInfo?) {
        queue.post {
            sound = enabled
            mic = device
            if (state.phase == Phase.PREVIEW && sound) microphones.start(mic) else microphones.stop()
        }
    }

    fun adjust(settings: Controls, trigger: Boolean) {
        // Se lo zoom cambia più in fretta della camera scartiamo i valori superati.
        if (!trigger) queue.removeCallbacksAndMessages(zoomUpdates)
        queue.postDelayed({
            controls = settings
            try {
                session?.update(settings, trigger)
            } catch (_: Exception) {
                interrupted(generation)
            }
        }, if (trigger) null else zoomUpdates, 0)
    }

    private val zoomUpdates = Any()

    private fun reason(): Int? {
        val hot = power.currentThermalStatus >= PowerManager.THERMAL_STATUS_SEVERE
        val call = when (audioManager.mode) {
            AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION, AudioManager.MODE_RINGTONE -> true
            else -> false
        }
        val free = if (lowStorage) 0L else Environment.getExternalStorageDirectory().usableSpace
        return when (interruption(hot, call, free)) {
            Interruption.HEAT -> R.string.capture_heat
            Interruption.CALL -> R.string.capture_call
            Interruption.SPACE -> R.string.capture_space
            null -> null
        }
    }

    private val meter = object : Runnable {
        override fun run() {
            if (state.phase != Phase.PREVIEW && state.phase != Phase.RECORDING) return
            val elapsed = if (movie == null) 0 else ((SystemClock.elapsedRealtime() - since) / 1000).toInt()
            val level = runCatching { movie?.level() ?: microphones.level() }.getOrDefault(0f)
            val devices = runCatching { microphones.devices() }.getOrDefault(emptyList())
            if (mic != null && devices.none { it.id == mic?.id }) {
                mic = null
                if (sound && movie == null) microphones.start(null)
            }
            main.post { onMeter(level, elapsed, devices) }
            if (movie != null) {
                val stalled = session?.stalled(since, SystemClock.elapsedRealtime()) == true
                val why = reason() ?: R.string.capture_lost.takeIf { stalled }
                if (why != null) {
                    val saved = save(why)
                    if (!stalled && (!saved || target is CameraTarget.Project)) openPreview()
                    return
                }
            }
            queue.postDelayed(this, 160)
        }
    }

    fun shoot(file: File, rotation: Int, complete: () -> Unit) {
        queue.post {
            if (!move(Phase.SHOOTING)) return@post
            try {
                checkNotNull(session).shoot(controls, rotation, file)
                session!!.update(controls)
                main.post(complete)
                move(Phase.PREVIEW)
            } catch (e: Exception) {
                AppLog.warning("Camera2", LogEvent.FILE_IO, e)
                file.delete()
                message(R.string.cam_photo_error)
                release()
                openPreview()
            }
        }
    }

    fun record(rotation: Int) {
        val requested = take
        queue.post {
            val config = setup ?: return@post
            if (state.phase == Phase.RECORDING) {
                val saved = save(details = requested)
                if (!saved || target is CameraTarget.Project) openPreview()
                return@post
            }
            reason()?.let {
                message(it)
                main.post { onPhase(Phase.PREVIEW) }
                return@post
            }
            if (!move(Phase.STARTING)) return@post
            disconnect()
            if (start(config, rotation)) return@post
            if (config.lenses.size > 1 && config.quality != fullHd && config.lenses.all { fullHd in it.qualities }) {
                val reduced = config.copy(quality = fullHd)
                if (start(reduced, rotation)) {
                    setup = reduced
                    main.post { onFallback(true) }
                    return@post
                }
            }
            release()
            if (config.lenses.size > 1) main.post { onFallback(false) }
            else {
                message(R.string.capture_error)
                openPreview()
            }
        }
    }

    private fun start(config: Setup, rotation: Int): Boolean {
        try {
            val tracks = tracksFor(config.lenses, config.quality).mapIndexed { i, quality ->
                val lens = config.lenses[i]
                Track(quality.width, quality.height, quality.fps, recordingRotation(lens.orientation, rotation, lens.front))
            }
            val token = generation + 1
            val recording = Recording(app, tracks, sound, mic, output) { interrupted(token) }
            movie = recording
            connect(config, recording.surfaces)
            recording.start()
            pairCapture = if (tracks.size == 2) PairCapture(take.look) else null
            session!!.update(controls, controls.locked || controls.point != null)
            since = SystemClock.elapsedRealtime()
            move(Phase.RECORDING)
            queue.post(meter)
            return true
        } catch (e: Exception) {
            AppLog.warning("Camera2", LogEvent.RECORDER_START, e)
            disconnect()
            movie?.close()
            movie = null
            return false
        }
    }

    private fun save(why: Int? = null, details: Take = take): Boolean {
        sampleLook(details.look)
        if (!move(Phase.SAVING)) return false
        val source = session!!
        movie!!.pause()
        disconnect()
        try {
            val clip = movie!!.finish(source.firstNs, details.effect, details.look, pairCapture)
            if (target is CameraTarget.Video) {
                main.post { onRecorded(clip) }
                why?.let(::message)
                return true
            }
            try {
                val project = details.project?.let { projects.append(it, clip) }
                    ?: projects.create(tr(R.string.capture_project, DateFormat.getDateTimeInstance().format(Date())), listOf(clip))
                main.post { onSaved(project, clip, why) }
                return true
            } catch (e: Exception) {
                AppLog.error("Camera2", LogEvent.FILE_IO, e)
                message(R.string.capture_detached)
            }
        } catch (e: Exception) {
            AppLog.error("Camera2", LogEvent.RECORDING_SAVE, e)
            message(R.string.capture_error)
        } finally {
            release()
        }
        return false
    }

    private fun disconnect() {
        generation++
        queue.removeCallbacks(meter)
        microphones.stop()
        session?.close()
        session = null
    }

    private fun release() {
        disconnect()
        movie?.close()
        movie = null
        pairCapture = null
        move(Phase.CLOSED)
    }

    fun close() {
        runCatching { app.unregisterReceiver(storage) }
        queue.post {
            if (state.phase == Phase.RECORDING) save()
            release()
            events.quitSafely()
            worker.quitSafely()
        }
    }
}
