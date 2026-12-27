package net.maxeo.casadoc.studio

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Debug
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.view.FrameMetrics
import android.view.MotionEvent
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.Window
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.developer.DeveloperTool
import net.maxeo.casadoc.developer.DeveloperTools
import net.maxeo.casadoc.developer.PreviewData
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Le misure dell'editor video, sull'app vera: si lanciano da `tools/video-speed/speed.py`, che alterna due versioni e fa le mediane. Coi campioni inventati
 * messi in `files/studio-samples`. Ogni misura è una riga `SpeedTest` nel registro. Senza l'argomento `speed` non fanno niente.
 */
@RunWith(AndroidJUnit4::class)
class EditorSpeedTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val arguments = InstrumentationRegistry.getArguments()
    private val context = instrumentation.targetContext
    private val app = context.applicationContext as CasadocApp
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val s = 1_000_000L
    private val kind = arguments.getString("project") ?: "plain"
    private val rounds = arguments.getString("rounds")?.toInt() ?: 1
    private lateinit var activity: Activity
    private lateinit var model: AppViewModel
    private lateinit var project: VideoProject

    private fun <T> main(run: () -> T): T {
        var made: Result<T>? = null
        instrumentation.runOnMainSync { made = runCatching(run) }
        return made!!.getOrThrow()
    }

    private fun f(name: String) = File(samples, name).also { assumeTrue("manca $name", it.canRead()) }

    private fun clips(n: Int, length: Long, transition: TransitionKind? = null) = List(n) { i ->
        val from = i / 5 * 137_000L % (11 * s)
        Clip("c$i", f("V${i % 5 + 1}.mp4"), from, from + length, transition = transition?.takeIf { i > 0 }?.let { Transition(it, s / 2) })
    }

    /** I progetti inventati: tre pezzi, un video lungo, un 4K, tanti tagli, tante dissolvenze, cinque tracce con effetti. */
    private fun made(): VideoProject {
        val id = "5eed-" + Integer.toHexString(kind.hashCode())
        return when (kind) {
            "plain" -> VideoProject(id, kind, clips(3, 8 * s))
            "long" -> VideoProject(id, kind, listOf(Clip("a", f("LONG.mp4"), 0, 60 * s)))
            "k4" -> VideoProject(id, kind, listOf(Clip("a", f("K4.mp4"), 0, 12 * s)))
            "cuts" -> VideoProject(id, kind, clips(120, s))
            // ognuno dal suo file, come chi monta tanti video corti
            "files" -> VideoProject(id, kind, List(120) { i -> Clip("c$i", File(samples, "many-$i.mp4").also { if (!it.isFile) f("V2.mp4").copyTo(it) }, 0, s) })
            "dissolves" -> VideoProject(id, kind, clips(arguments.getString("clips")?.toInt() ?: 20, 2 * s, TransitionKind.DISSOLVE))
            "tracks" -> VideoProject(id, kind, clips(2, 6 * s).map { it.copy(effects = listOf(Effect(EffectKind.FILM, 0, 12 * s))) },
                titles = listOf(Title("t", "Titolo inventato", s, 9 * s, .5f, .85f)), sounds = List(3) { Sound("s$it", f("S${it + 1}.m4a"), 0, 0, 12 * s, duck = false, track = it + 1) },
                overlays = List(4) { i ->
                    Overlay("o$i", f("V${i + 2}.mp4"), 0, 0, 12 * s, look = PairLook(size = .35f, x = if (i % 2 == 0) .25f else .75f, y = if (i < 2) .25f else .7f),
                        effects = listOf(Effect(listOf(EffectKind.SEPIA, EffectKind.VIGNETTE, EffectKind.MOSAIC, EffectKind.GRAY)[i], 0, 12 * s, .8f)), track = i + 1)
                })
            else -> error(kind)
        }
    }

    @Before fun start() {
        assumeTrue("solo misurando", arguments.getString("speed") != null)
        project = made()
        app.settings.introSeen()
        context.getSharedPreferences("video-editor", Context.MODE_PRIVATE).edit().clear().commit()
        activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        main {
            model = ViewModelProvider(activity as MainActivity)[AppViewModel::class.java]
            model.closeIntro()
            app.settings.showDeveloper(true)
            DeveloperTools.set(DeveloperTool.PREVIEW_DATA, true)
        }
        model.studio.projects.save(project)
        SystemClock.sleep(1500)
    }

    @After fun stop() {
        if (!::activity.isInitialized) return
        close()
        model.studio.projects.delete(project.id)
        main {
            app.settings.showDeveloper(false)
            activity.finish()
        }
        copier.quitSafely()
    }

    private fun say(what: String, vararg values: Pair<String, Number>) =
        values.forEach { (name, value) -> Log.i("SpeedTest", "$kind $what $name ${if (value is Double) "%.2f".format(java.util.Locale.ROOT, value) else value}") }

    private fun until(what: String, seconds: Int = 60, pause: Long = 4, done: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!done()) {
            check(SystemClock.elapsedRealtime() < end) { "non arriva: $what" }
            SystemClock.sleep(pause)
        }
    }

    // ---- quello che si legge del processo

    private val mainThread = Process.myPid()

    /** Il tempo di processore di un thread, in millesimi: conta il lavoro fatto, non l'attesa di un PC occupato. */
    private fun cpu(thread: Int) = runCatching { File("/proc/self/task/$thread/schedstat").readText().substringBefore(' ').toLong() / 1e6 }.getOrDefault(0.0)

    private fun threads() = File("/proc/self/task").listFiles().orEmpty()

    private fun stat(name: String) = Debug.getRuntimeStat(name).toLong()

    private inner class Work {
        private val from = SystemClock.elapsedRealtimeNanos()
        private val main = cpu(mainThread)
        private val all = Process.getElapsedCpuTime()
        private val bytes = stat("art.gc.bytes-allocated")
        private val gcs = stat("art.gc.gc-count")

        fun wall() = (SystemClock.elapsedRealtimeNanos() - from) / 1e6

        fun done() = arrayOf<Pair<String, Number>>("wall_ms" to wall(), "main_cpu_ms" to cpu(mainThread) - main, "process_cpu_ms" to Process.getElapsedCpuTime() - all,
            "allocated_kb" to (stat("art.gc.bytes-allocated") - bytes) / 1024, "gc" to stat("art.gc.gc-count") - gcs)
    }

    /** I fotogrammi della finestra, col lavoro del thread principale per ognuno. */
    private fun frames(run: () -> Unit): Array<Pair<String, Number>> {
        val thread = HandlerThread("speed-frames").apply { start() }
        val took = ArrayList<Double>()
        val listener = Window.OnFrameMetricsAvailableListener { _, m, _ ->
            synchronized(took) { took += listOf(FrameMetrics.INPUT_HANDLING_DURATION, FrameMetrics.ANIMATION_DURATION, FrameMetrics.LAYOUT_MEASURE_DURATION, FrameMetrics.DRAW_DURATION).sumOf { m.getMetric(it) } / 1e6 }
        }
        main { activity.window.addOnFrameMetricsAvailableListener(listener, Handler(thread.looper)) }
        try {
            run()
            SystemClock.sleep(100)
        } finally {
            main { activity.window.removeOnFrameMetricsAvailableListener(listener) }
            thread.quitSafely()
        }
        val all = synchronized(took) { took.sorted() }
        if (all.isEmpty()) return arrayOf("frames" to 0)
        return arrayOf("frames" to all.size, "ui_p50_ms" to all[all.size / 2], "ui_p90_ms" to all[all.size * 9 / 10], "ui_late" to all.count { it > 16.7 })
    }

    private fun memory(): Array<Pair<String, Number>> {
        repeat(2) {
            Runtime.getRuntime().gc()
            System.runFinalization()
            SystemClock.sleep(150)
        }
        val i = Debug.MemoryInfo().also(Debug::getMemoryInfo)
        fun part(name: String) = i.getMemoryStat("summary.$name").toLong()
        return arrayOf("java_kb" to part("java-heap"), "native_kb" to part("native-heap"), "graphics_kb" to part("graphics"), "pss_kb" to part("total-pss"),
            "threads" to threads().size, "files" to File("/proc/self/fd").list().orEmpty().size)
    }

    // ---- l'app, usata come la usa un dito

    private fun views(v: View): Sequence<View> = sequenceOf(v) + if (v is ViewGroup) (0 until v.childCount).asSequence().flatMap { views(v.getChildAt(it)) } else emptySequence()

    private fun nodes(n: SemanticsNode): Sequence<SemanticsNode> = sequenceOf(n) + n.children.asSequence().flatMap(::nodes)

    /** Senza i servizi di accessibilità, che farebbero lavorare Compose di più. */
    private fun node(text: Int): SemanticsNode? {
        val name = activity.getString(text)
        return views(activity.window.decorView).filterIsInstance<RootForTest>().flatMap { nodes(it.semanticsOwner.unmergedRootSemanticsNode) }
            .firstOrNull { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    }

    private fun scrub(to: Long) = main { checkNotNull(node(R.string.studio_timeline)).config[SemanticsActions.SetProgress].action!!(to.toFloat()) }

    private fun picture() = main { views(activity.window.decorView).filterIsInstance<SurfaceView>().firstOrNull()?.takeIf { it.holder.surface.isValid && it.width > 0 } }

    private val copier = HandlerThread("speed-copy").apply { start() }

    /** Quello che si vede nell'anteprima, piccolo: null se è nera o non c'è ancora. Non passa dal thread principale, che si sta misurando. */
    private fun seen(view: SurfaceView): Int? {
        if (!view.holder.surface.isValid) return null
        val b = Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888)
        val done = CountDownLatch(1)
        var good = false
        try {
            PixelCopy.request(view, b, { good = it == PixelCopy.SUCCESS; done.countDown() }, Handler(copier.looper))
        } catch (e: IllegalArgumentException) {
            return null // la superficie se n'è appena andata
        }
        done.await(5, TimeUnit.SECONDS)
        if (!good) return null
        val pixels = IntArray(64 * 36).also { b.getPixels(it, 0, 64, 0, 0, 64, 36) }
        return if (pixels.all { it and 0xFFFFFF == 0 }) null else pixels.contentHashCode()
    }

    /** I dati dell'anteprima arrivano solo riproducendo: da fermi si guarda lo schermo. */
    private fun open(): Array<Pair<String, Number>> {
        val work = Work()
        main { model.studio.open = project.id }
        until("l'editor") { model.videoEditor.session != null }
        var view: SurfaceView? = null
        until("la superficie") { picture()?.also { view = it } != null }
        val ready = work.wall()
        until("il primo fotogramma", pause = 10) { seen(view!!) != null }
        return arrayOf<Pair<String, Number>>("screen_ms" to ready) + work.done()
    }

    private fun close() {
        main { if (model.videoEditor.session != null) model.videoEditor.close() }
        until("la chiusura") { model.studio.open == null && model.videoEditor.session == null }
        SystemClock.sleep(400)
    }

    /** Aspetta che nessuno lavori più: le miniature della striscia sono arrivate. */
    private fun quiet(most: Long = 20_000) {
        val end = SystemClock.elapsedRealtime() + most
        var last = Process.getElapsedCpuTime()
        while (SystemClock.elapsedRealtime() < end) {
            SystemClock.sleep(400)
            val now = Process.getElapsedCpuTime()
            if (now - last < 40) return
            last = now
        }
    }

    /** Un gesto a [steps] passi, uno per fotogramma: il lavoro è lo stesso in ogni versione. [at] dà i punti delle dita, in pixel. */
    private fun gesture(steps: Int, fingers: Int, at: (step: Int, finger: Int) -> Pair<Float, Float>) {
        val done = CountDownLatch(1)
        val decor = activity.window.decorView
        val from = SystemClock.uptimeMillis()
        fun event(action: Int, step: Int, n: Int) = MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, n,
            Array(n) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } },
            Array(n) { i -> MotionEvent.PointerCoords().apply { val (a, b) = at(step, i); x = a; y = b; pressure = 1f; size = 1f } }, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0)
        fun send(e: MotionEvent) {
            decor.dispatchTouchEvent(e)
            e.recycle()
        }
        main {
            send(event(MotionEvent.ACTION_DOWN, 0, 1))
            if (fingers == 2) send(event(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 0, 2))
            var step = 0
            Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
                override fun doFrame(time: Long) {
                    if (++step < steps) {
                        send(event(MotionEvent.ACTION_MOVE, step, fingers))
                        Choreographer.getInstance().postFrameCallback(this)
                    } else {
                        if (fingers == 2) send(event(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), step, 2))
                        send(event(MotionEvent.ACTION_UP, step, 1))
                        done.countDown()
                    }
                }
            })
        }
        check(done.await(120, TimeUnit.SECONDS)) { "gesto fermo" }
    }

    private fun strip() = main { checkNotNull(node(R.string.studio_timeline)).boundsInWindow }

    // ---- le misure

    /** Dal tocco al primo fotogramma; la prima apertura, a freddo, si dice a parte. */
    @Test fun opening() = repeat(rounds + 1) { i ->
        say(if (i == 0) "open_cold" else "open", *open())
        quiet()
        close()
    }

    /** La striscia trascinata avanti e indietro, con le miniature da leggere e poi già pronte, e ingrandita con due dita. */
    @Test fun strip_() = repeat(rounds) {
        open()
        quiet()
        val box = strip()
        // sul righello, dove non ci sono bordi da prendere
        val y = box.top + 8
        fun drag(sign: Int) = gesture(STEPS, 1) { step, _ -> box.center.x + sign * box.width * .45f * (1 - 2f * step / STEPS) to y }
        fun phase(name: String, run: () -> Unit) {
            val work = Work()
            val drawn = frames(run)
            say(name, *work.done(), *drawn)
            quiet(8_000)
        }
        phase("scroll") { drag(1) }
        phase("scroll_back") { drag(-1) }
        phase("zoom") { gesture(STEPS, 2) { step, finger ->
            val wide = box.width * (.12f + .3f * kotlin.math.abs(1 - 2f * step / STEPS))
            box.center.x + (if (finger == 0) -wide else wide) to y
        } }
        close()
    }

    /** Quattro secondi di riproduzione dopo il primo di avvio. */
    @Test fun playing() = repeat(rounds) {
        open()
        quiet()
        main { checkNotNull(node(R.string.common_play)).let { n -> generateSequence(n) { it.parent }.first { SemanticsActions.OnClick in it.config }.config[SemanticsActions.OnClick].action!!() } }
        SystemClock.sleep(1000)
        val from = model.videoEditor.session!!.position
        val work = Work()
        val lost = PreviewData.read().lost
        val shown = AtomicInteger()
        val drawn = frames { repeat(4) { SystemClock.sleep(1000); shown.addAndGet(PreviewData.read().fps) } }
        say("play", *work.done(), *drawn, "preview_frames" to shown.get(), "preview_lost" to PreviewData.read().lost - lost, "video_ms" to (model.videoEditor.session!!.position - from) / 1000)
        close()
    }

    /** Dal salto al fotogramma nuovo, in punti sparsi ma sempre gli stessi. */
    @Test fun seeking() {
        open()
        quiet()
        val random = java.util.Random(7)
        repeat(rounds * 2) {
            val view = checkNotNull(picture())
            val before = seen(view)
            val to = (random.nextDouble() * (project.length - s)).toLong()
            val work = Work()
            scrub(to)
            until("il fotogramma", 30, 5) { seen(view).let { it != null && it != before } }
            say("seek", "wall_ms" to work.wall(), "main_cpu_ms" to work.done()[1].second)
            quiet(4_000)
        }
    }

    /** Quanto resta in memoria aprendo e chiudendo molte volte. */
    @Test fun reopening() {
        open()
        quiet(6_000)
        say("memory_open", *memory())
        close()
        // chiudere cinque decodificatori prende qualche secondo
        quiet()
        say("memory_closed_1", *memory())
        repeat(rounds) {
            open()
            quiet(5_000)
            close()
        }
        quiet()
        say("memory_closed_n", *memory())
        say("memory_closed_n", "peak_rss_kb" to File("/proc/self/status").readLines().first { it.startsWith("VmHWM") }.filter(Char::isDigit).toLong())
    }

    /** L'esportazione dei primi secondi; il file resta in `files/studio-out`, da confrontare. */
    @Test fun exporting() = repeat(rounds) {
        val p = project.copy(name = "speed-$kind", clips = project.clips.take(3).map { it.copy(end = minOf(it.end, it.start + s)) }, sounds = project.sounds.map { it.copy(end = it.start + 2 * s) },
            overlays = project.overlays.map { it.copy(end = it.start + 2 * s) }, titles = project.titles.map { it.copy(start = 0, end = 2 * s) })
        File(out, "speed-$kind.mp4").delete()
        val work = Work()
        MontageExport(context, Sources(context), p, false, out).run(Progress { _, _, _ -> })
        say("export", *work.done())
    }

    private companion object {
        /** I passi di un gesto: sull'emulatore, che disegna via software, un fotogramma può prendere mezzo secondo. */
        const val STEPS = 30
    }
}
