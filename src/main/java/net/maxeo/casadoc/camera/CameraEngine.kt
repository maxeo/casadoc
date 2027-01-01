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
import net.maxeo.casadoc.ui.Reserved
import net.maxeo.casadoc.video.*
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Con due fotocamere, [on] dice se la seconda è accesa o soltanto pronta. [company] è la coppia possibile, anche se non si apre adesso. */
internal data class Setup(
    val lenses: List<Lens>, val textures: List<SurfaceTexture>, val quality: Quality, val on: Boolean = false, val company: List<Lens> = emptyList(),
    val speed: Speed = Speed.Normal, val snap: FrameSize? = null,
) {
    val waiting get() = lenses.size > 1 && !on
    fun alone() = copy(lenses = lenses.take(1), textures = textures.take(1), on = false)
}
internal data class Take(val project: String?, val filter: CameraFilter?, val look: PairLook)

/** Una coda per tutti i cambi di stato. Anche quando scompare la schermata la coda termina il salvataggio. */
internal class CameraEngine(
    private val reserved: Reserved,
    context: Context,
    private val projects: VideoProjects,
    private val target: CameraTarget,
    /** Dove registrare, dato il progetto a cui si aggiunge; null è la galleria. */
    private val output: (String?) -> File?,
    private val onPlan: (CameraPlan, VideoProject?) -> Unit,
    private val onPhase: (Phase) -> Unit,
    private val onMeter: (Float, Int, List<AudioDeviceInfo>) -> Unit,
    private val onMessage: (Int) -> Unit,
    private val onSaved: (VideoProject, List<Clip>, Int?) -> Unit,
    private val onRecorded: (List<Clip>) -> Unit,
    private val onUnavailable: () -> Unit,
    private val onFallback: (Boolean) -> Unit,
    private val onSecond: (Second, List<Lens>) -> Unit,
    private val onAlone: (List<Lens>) -> Unit,
    private val onLimits: (List<Lens>, Set<Quality>) -> Unit,
    private val onFace: (Lens, PairPoint) -> Unit = { _, _ -> },
    private val onPaused: (Boolean) -> Unit = {},
    /** Registrando si possono anche scattare foto. */
    private val onSnap: (Boolean) -> Unit = {},
    /** L'elaborazione o la risoluzione scelta non è partita: si torna alla foto di sempre. */
    private val onPlain: () -> Unit = {},
) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(CameraManager::class.java)
    private val audioManager = app.getSystemService(AudioManager::class.java)
    private val power = app.getSystemService(PowerManager::class.java)
    private val worker = HandlerThread("Camera").apply { start() }
    private val events = HandlerThread("Camera2").apply { start() }
    private val callbacks = Handler(events.looper)
    private val queue = Handler(worker.looper)
    // Aprire e chiudere i filmati della seconda può durare: non deve far aspettare la prima.
    private val aside = Executors.newSingleThreadExecutor()
    private val second = SecondState()
    @Volatile private var secondSince = 0L
    /** Dove va la ripresa in corso, se non nella galleria. */
    private var own: File? = null
    private val asked = mutableSetOf<List<Lens>>()
    private val main = Handler(Looper.getMainLooper())
    private val state = CaptureState()
    private val microphones = Microphones(reserved, app)
    private var setup: Setup? = null
    private var session: CameraSession? = null
    private var movie: Recording? = null
    private var controls = Controls()
    private var measured: Exposure? = null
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
    private var clock = TakeClock(0)
    private val pauseWish = PauseWish()
    private var generation = 0
    @Volatile var take = Take(null, null, PairLook())
    private var pairCapture: PairCapture? = null

    fun pairLook(look: PairLook) {
        queue.post { sampleLook(look) }
    }

    private fun sampleLook(look: PairLook) {
        if (state.phase != Phase.RECORDING) return
        val source = session ?: return
        pairCapture?.sample(source.firstNs(0), movie?.pauses?.recorded(source.latestNs(0)) ?: return, look)
    }

    @Suppress("DEPRECATION")
    fun load() {
        app.registerReceiver(storage, IntentFilter(Intent.ACTION_DEVICE_STORAGE_LOW).apply {
            addAction(Intent.ACTION_DEVICE_STORAGE_OK)
        })
        val before = closing
        queue.post {
            // passando da foto a video la fotocamera di prima si sta ancora chiudendo
            runCatching { before?.get(10, TimeUnit.SECONDS) }
            val plan = runCatching { catalogSource(manager, target is CameraTarget.Photo) }.getOrElse { CameraPlan(emptyList(), emptyList(), emptySet()) }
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
        if (!tryPreview(config)) {
            if (config.waiting) {
                val alone = config.alone()
                setup = alone
                if (move(Phase.OPENING) && tryPreview(alone)) {
                    leftAlone(config)
                    return
                }
            }
            if (config.on) main.post { onFallback(false) }
            else if (config.lenses.first().let { it.mode != PhotoMode.NORMAL || it.atFull }) main.post(onPlain)
            else if (target is CameraTarget.Project) message(R.string.capture_unavailable)
            else main.post(onUnavailable)
        }
    }

    private fun leftAlone(config: Setup) {
        main.post { onAlone(config.lenses) }
        message(R.string.capture_second_unavailable)
    }

    private fun tryPreview(config: Setup): Boolean {
        try {
            connect(config, emptyList())
            session!!.update(controls, controls.locked || controls.point != null)
            if (sound) microphones.start(mic)
            move(Phase.PREVIEW)
            announce(config)
            if (target !is CameraTarget.Photo) queue.post(meter)
            queue.post { ask(config) }
            queue.post { seekSnap(config) }
            return true
        } catch (e: Exception) {
            AppLog.warning("Camera2", LogEvent.RECORDER_START, e)
            release()
            return false
        }
    }

    private fun announce(config: Setup) {
        second.reset(if (config.lenses.size < 2) Second.GONE else if (config.on) Second.ON else Second.OFF)
        val state = second.now
        main.post { onSecond(state, config.lenses) }
    }

    private fun turn(next: Second): Boolean {
        if (!second.move(next)) return false
        val lenses = setup?.lenses.orEmpty()
        main.post { onSecond(next, lenses) }
        return true
    }

    /** Una volta sola per coppia, con la prima fotocamera già aperta: così si può chiedere anche di grandangolo e zoom. */
    private fun ask(config: Setup) {
        val company = config.company
        if (company.size < 2 || state.phase != Phase.PREVIEW) return
        val device = session?.device(company.first().id) ?: return
        if (!asked.add(company)) return
        val accepted = qualitiesFor(company).filterTo(mutableSetOf()) { manager.accepts(company, it, device) != false }
        main.post { onLimits(company, accepted) }
    }

    /** Quanto grande può essere una foto scattata mentre si registra così, se questo telefono ci riesce. */
    private fun seekSnap(config: Setup) {
        if (target is CameraTarget.Photo || config.speed is Speed.Slow || state.phase != Phase.PREVIEW || setup != config) return
        val lens = config.lenses.first()
        if (lens.physical != null) return
        val device = session?.device(lens.id) ?: return
        val size = snapSizes(lens.snaps, config.quality).firstOrNull { manager.accepts(config.lenses, config.quality, device, it) == true }
        setup = config.copy(snap = size)
    }

    private fun connect(config: Setup, outputs: List<android.view.Surface>) {
        val token = ++generation
        session = CameraSession(reserved, manager, callbacks, config.lenses, config.quality.fps, config.on,
            config.quality.takeIf { config.speed is Speed.Slow && outputs.isNotEmpty() }, config.snap.takeIf { outputs.isNotEmpty() },
            config.speed is Speed.Fast && outputs.isNotEmpty(), measured, { index, face -> main.post { onFace(config.lenses[index], face) } }) { secondOnly ->
            if (secondOnly) secondFailed(token, gone = true) else interrupted(token)
        }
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

    fun second(on: Boolean) {
        queue.post {
            val live = session ?: return@post
            when (state.phase) {
                Phase.PREVIEW -> {
                    if (!turn(if (on) Second.ON else Second.OFF)) return@post
                    setup = setup?.copy(on = on)
                    try {
                        live.second(on, controls)
                    } catch (_: Exception) {
                        secondFailed(generation, gone = true)
                    }
                }
                // in pausa si aspetta di riprendere: i filmati devono cominciare insieme
                Phase.RECORDING -> if (clock.paused) Unit else if (on) startSecond(live) else stopSecond(live)
                else -> Unit
            }
        }
    }

    private fun startSecond(live: CameraSession) {
        if (!turn(Second.STARTING)) return
        val token = generation
        val recording = movie ?: return
        aside.execute {
            val error = runCatching { recording.startSecond() }.exceptionOrNull()
            queue.post {
                if (token != generation || second.now != Second.STARTING) return@post
                if (error != null) {
                    AppLog.warning("Camera2", LogEvent.RECORDER_START, error)
                    turn(Second.OFF)
                    message(R.string.capture_second_lost)
                    return@post
                }
                try {
                    live.second(true, controls)
                    secondSince = SystemClock.elapsedRealtime()
                    setup = setup?.copy(on = true)
                    turn(Second.ON)
                } catch (_: Exception) {
                    secondFailed(token, gone = true)
                }
            }
        }
    }

    /** Il suo filmato si chiude quando la fotocamera ha consegnato gli ultimi fotogrammi. Con [gone] non si può riaccendere. */
    private fun stopSecond(live: CameraSession, gone: Boolean = false) {
        if (!turn(Second.STOPPING)) return
        val token = generation
        val recording = movie ?: return
        setup = setup?.copy(on = false)
        runCatching { live.second(false, controls) }
        aside.execute {
            if (!gone) live.drain()
            val on = SystemClock.elapsedRealtime() - secondSince
            if (!recording.stopSecond(live.firstNs(1), live.latestNs(1)) && !gone && on > BRIEF) message(R.string.capture_second_empty)
            queue.post { if (token == generation) turn(if (gone) Second.GONE else Second.OFF) }
        }
    }

    private fun secondFailed(token: Int, gone: Boolean) {
        queue.post {
            if (token != generation) return@post
            if (state.phase == Phase.PREVIEW) {
                val config = setup ?: return@post
                release()
                setup = config.alone()
                openPreview()
                if (state.phase == Phase.PREVIEW) leftAlone(config)
                return@post
            }
            if (state.phase != Phase.RECORDING) return@post
            when (second.now) {
                Second.ON, Second.STARTING -> {
                    message(R.string.capture_second_lost)
                    session?.let { stopSecond(it, gone) }
                }
                Second.OFF -> if (gone) turn(Second.GONE)
                Second.STOPPING, Second.GONE -> Unit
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

    /** Sotto questo tempo (ms) un'accensione della seconda è un tocco per sbaglio: se non lascia niente non si dice. */
    private val BRIEF = 1500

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
            val elapsed = if (movie == null) 0 else (clock.elapsed(SystemClock.elapsedRealtime()) / 1000).toInt()
            val level = runCatching { movie?.level() ?: microphones.level() }.getOrDefault(0f)
            val devices = runCatching { microphones.devices() }.getOrDefault(emptyList())
            if (mic != null && devices.none { it.id == mic?.id }) {
                mic = null
                if (sound && movie == null) microphones.start(null)
            }
            main.post { onMeter(level, elapsed, devices) }
            if (movie != null) {
                val now = SystemClock.elapsedRealtime()
                val stalled = session?.stalled(0, since, now) == true
                if (second.now == Second.ON && session?.stalled(1, secondSince, now) == true) secondFailed(generation, gone = true)
                val why = reason() ?: R.string.capture_lost.takeIf { stalled }
                if (why != null) {
                    val saved = save(why)
                    if (!stalled && (!saved || target is CameraTarget.Project)) openPreview()
                    return
                }
                settlePause()
            }
            queue.postDelayed(this, 160)
        }
    }

    /** Un fotogramma a ogni intervallo: il registratore da solo li terrebbe tutti, stretti in un attimo. */
    private val pacer = object : Runnable {
        override fun run() {
            val every = (setup?.speed as? Speed.Fast)?.everyMs ?: return
            if (state.phase != Phase.RECORDING) return
            try {
                session?.frame(controls)
            } catch (_: Exception) {
                interrupted(generation)
                return
            }
            next += every
            queue.postAtTime(this, next)
        }
    }
    private var next = 0L

    /**
     * Ferma e riprende la ripresa senza chiuderla. Se la seconda si sta accendendo o spegnendo si aspetta che finisca, e vale l'ultimo
     * tocco. Se il telefono non ci riesce, si salva quello che c'è.
     */
    fun pause(on: Boolean) {
        queue.post {
            if (state.phase != Phase.RECORDING) return@post
            pauseWish.ask(on)
            settlePause()
        }
    }

    /** Chiamata anche da [meter], così un tocco rimasto in sospeso si applica appena si può. */
    private fun settlePause() {
        val live = session ?: return
        val recording = movie ?: return
        if (state.phase != Phase.RECORDING) return
        val on = pauseWish.take(clock.paused, second.now, live.firstNs(0) > 0, live.firstNs(1) > 0) ?: return
        try {
            if (on) recording.pause(live::nowNs) else recording.resume(live::nowNs)
            val now = SystemClock.elapsedRealtime()
            if (on) clock.pause(now) else clock.resume(now)
            main.post { onPaused(on) }
        } catch (e: Exception) {
            AppLog.warning("Camera2", LogEvent.RECORDER_START, e)
            interrupted(generation)
        }
    }

    fun shoot(file: File, rotation: Int, mirror: Boolean, complete: () -> Unit) {
        queue.post {
            if (!move(Phase.SHOOTING)) return@post
            try {
                checkNotNull(session).shoot(controls, rotation, file)
                session!!.update(controls)
                if (mirror) try {
                    finishPhoto(file, null, null, app.freeMemory(), mirror = true)
                    publishCapture(file)
                } finally {
                    captureAside(file).delete()
                }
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

    /** Una raffica finché [stop] non diventa vero; [taken] dice via via quante sono. */
    fun burst(file: File, rotation: Int, most: Int, stop: AtomicBoolean, taken: (Int) -> Unit, complete: (List<File>) -> Unit) {
        queue.post {
            if (!move(Phase.SHOOTING)) return@post
            val done = mutableListOf<File>()
            try {
                val room = burstRoom(file.parentFile!!.usableSpace).coerceIn(1, most)
                checkNotNull(session).burst(controls, rotation, room, stop::get, { burstFile(file, it) }) {
                    done += it
                    val count = done.size
                    main.post { taken(count) }
                }
                check(done.isNotEmpty())
                main.post { complete(done) }
                move(Phase.PREVIEW)
            } catch (e: Exception) {
                AppLog.warning("Camera2", LogEvent.FILE_IO, e)
                if (done.isEmpty()) message(R.string.cam_photo_error) else main.post { complete(done) }
                release()
                openPreview()
            }
        }
    }

    /** Una foto senza fermare la ripresa. [keep] la mette al suo posto, fuori dalla coda. */
    fun snap(rotation: Int, file: () -> File, keep: (File) -> Unit, done: (Boolean) -> Unit) {
        queue.post {
            val live = session
            val settings = controls
            if (live == null || state.phase != Phase.RECORDING || setup?.snap == null) {
                main.post { done(false) }
                return@post
            }
            aside.execute {
                val saved = runCatching {
                    val shot = file()
                    try {
                        live.snap(settings, rotation, shot)
                        keep(shot)
                    } finally {
                        shot.delete()
                    }
                }.onFailure {
                    AppLog.warning("Camera2", LogEvent.FILE_IO, it)
                    message(R.string.cam_photo_error)
                }.isSuccess
                main.post { done(saved) }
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
            // la foto durante la ripresa è un di più: se non parte così, si riprova senza
            if (config.snap != null && start(config.copy(snap = null), rotation)) return@post
            if (config.waiting) {
                val alone = config.alone()
                if (start(alone, rotation)) {
                    setup = alone
                    leftAlone(config)
                    return@post
                }
            }
            if (config.on && config.quality != fullHd && config.lenses.all { fullHd in it.qualities }) {
                val reduced = config.copy(quality = fullHd)
                if (start(reduced, rotation)) {
                    setup = reduced
                    main.post { onFallback(true) }
                    return@post
                }
            }
            release()
            if (config.on) main.post { onFallback(false) }
            else {
                message(R.string.capture_error)
                openPreview()
            }
        }
    }

    private fun start(config: Setup, rotation: Int): Boolean {
        try {
            val rate = config.speed.rate
            val tracks = (if (config.speed is Speed.Slow) listOf(config.quality) else tracksFor(config.lenses, config.quality)).mapIndexed { i, quality ->
                val lens = config.lenses[i]
                Track(quality.width, quality.height, if (rate == null) quality.fps else PLAYED_FPS, recordingRotation(lens.orientation, rotation, lens.front))
            }
            own = output(take.project)
            val token = generation + 1
            val recording = Recording(reserved, app, tracks, sound && rate == null, mic, own, config.on, rate, { secondFailed(token, gone = false) }) { interrupted(token) }
            movie = recording
            connect(config, recording.surfaces)
            val aimed = controls.locked || controls.point != null
            val slow = config.speed is Speed.Slow
            if (slow) session!!.settle(controls, aimed)
            recording.start()
            pairCapture = if (tracks.size == 2) PairCapture(take.look) else null
            session!!.update(controls, aimed && !slow)
            since = SystemClock.elapsedRealtime()
            clock = TakeClock(since)
            secondSince = since
            move(Phase.RECORDING)
            announce(config)
            main.post { onSnap(config.snap != null) }
            queue.post(meter)
            if (config.speed is Speed.Fast) {
                next = SystemClock.uptimeMillis()
                queue.post(pacer)
            }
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
        movie!!.halt()
        // Un'accensione o uno spegnimento cominciati finiscono prima di chiudere i file.
        runCatching { aside.submit {}.get(10, TimeUnit.SECONDS) }
        disconnect()
        try {
            val seconds = if (second.now == Second.ON) source.firstNs(1) to source.latestNs(1) else 0L to 0L
            val clips = movie!!.finish(source.firstNs(0), seconds, details.filter, details.look, pairCapture)
            val empty = movie!!.emptySecond && SystemClock.elapsedRealtime() - secondSince > BRIEF
            if (target is CameraTarget.Video) {
                main.post { onRecorded(clips) }
                (why ?: R.string.capture_second_empty.takeIf { empty })?.let(::message)
                return true
            }
            try {
                val project = details.project?.let { projects.append(it, clips) }
                    ?: if (own != null) error("document") else projects.create(tr(R.string.capture_project, DateFormat.getDateTimeInstance().format(Date())), clips)
                // in un documento i filmati sono stati copiati: i suoi sono gli ultimi pezzi, e quelli di partenza non servono più
                if (own != null) clips.flatMap { listOfNotNull(it.file, it.second?.file) }.filterNot { it in project.files }.forEach { it.delete() }
                main.post { onSaved(project, project.clips.takeLast(clips.size), why) }
                return true
            } catch (e: Exception) {
                AppLog.error("Camera2", LogEvent.FILE_IO, e)
                if (own != null) clips.flatMap { listOfNotNull(it.file, it.second?.file) }.distinct().forEach { toGallery(app, it) }
                message(R.string.capture_detached)
            }
        } catch (e: Exception) {
            AppLog.error("Camera2", LogEvent.RECORDING_SAVE, e)
            // accelerando, nei primi secondi non c'è ancora un secondo fotogramma
            message(if (setup?.speed is Speed.Fast) R.string.cam_too_short else R.string.capture_error)
        } finally {
            release()
        }
        return false
    }

    private fun disconnect() {
        generation++
        pauseWish.forget()
        queue.removeCallbacks(meter)
        queue.removeCallbacks(pacer)
        microphones.stop()
        session?.measured?.let { measured = it }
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
        val done = CompletableFuture<Unit>()
        closing = done
        queue.post {
            try {
                if (state.phase == Phase.RECORDING) save()
                release()
            } finally {
                done.complete(Unit)
            }
            aside.shutdown()
            events.quitSafely()
            worker.quitSafely()
        }
    }

    private companion object {
        /** Finisce quando l'ultima fotocamera chiusa si è fermata davvero. */
        @Volatile var closing: CompletableFuture<Unit>? = null
    }
}
