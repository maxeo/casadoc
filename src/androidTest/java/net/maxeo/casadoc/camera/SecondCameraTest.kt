package net.maxeo.casadoc.camera

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.lookAt
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * La seconda fotocamera accesa e spenta dalle schermate vere, coi file veri. Vuole un emulatore con due fotocamere finte
 * (`-camera-back emulated -camera-front emulated`): lui non le dichiara compatibili, ma allo stesso programma le lascia aprire insieme.
 */
@RunWith(AndroidJUnit4::class)
class SecondCameraTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val app = instrumentation.targetContext.applicationContext as CasadocApp
    private val manager = app.getSystemService(CameraManager::class.java)
    private val uhd = Quality(3840, 2160, 30)
    private lateinit var activity: MainActivity
    private lateinit var model: AppViewModel
    private val made = mutableListOf<File>()

    @Before fun prepare() {
        assumeTrue(android.os.Build.HARDWARE == "ranchu" && manager.cameraIdList.size == 2)
        for (permission in listOf("CAMERA", "RECORD_AUDIO")) {
            instrumentation.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.$permission")
        }
        app.getSharedPreferences("camera_controls", 0).edit().clear().commit()
        // l'app ricorda l'ultima scelta fra i due video, e una voce già scelta non si può premere
        app.getSharedPreferences("camera", 0).edit().remove("videoResult").commit()
    }

    @After fun clean() {
        catalogSource = CameraManager::catalog
        if (::activity.isInitialized) instrumentation.runOnMainSync {
            model.studio.camera = null
            model.camera.cancel()
            activity.finish()
        }
        made.forEach { file ->
            app.contentResolver.delete(videos, "${MediaStore.Video.Media.DATA}=?", arrayOf(file.path))
        }
    }

    private val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI

    /**
     * Le due fotocamere dell'emulatore come se il telefono le dichiarasse compatibili. Quella di dietro in Full HD non registra: lo dice
     * anche il telefono finto, quando glielo si chiede, e per usarne due bisogna scegliere HD.
     */
    private fun open(small: Boolean = true, video: Boolean = false, declared: Boolean = true, change: (List<Lens>) -> List<Lens> = { it }) {
        catalogSource = { m, still ->
            val lenses = change(m.catalog(still).singles.map { it.copy(qualities = listOf(hd, fullHd)) })
            CameraPlan(lenses, emptyList(), if (declared) setOf(lenses.map { it.id }.toSet()) else emptySet(), undeclared = !declared)
        }
        instrumentation.runOnMainSync { app.settings.introSeen() }
        activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        instrumentation.runOnMainSync {
            model = ViewModelProvider(activity)[AppViewModel::class.java]
            if (video) model.camera.start(true, "Prova", NewPlace.Documents(null)) else model.studio.camera = CameraTarget.Project(null)
        }
        find(R.string.document_record)
        if (small) chooseHd()
    }

    private fun chooseHd() {
        press(R.string.cam_quality)
        choose(activity.getString(R.string.cam_format, "HD", 30))
    }

    /** Prima di registrare «Due camere» apre il foglio. */
    private fun twoFromSheet() {
        press(R.string.cam_dual)
        SystemClock.sleep(700)
        press(R.string.cam_both)
        SystemClock.sleep(1000)
        shot("options")
        instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        wait("il foglio si chiude") { true.takeIf { seen(R.string.cam_both) == null } }
    }

    private fun turnOn() { press(R.string.cam_second_on); wait("la seconda accesa") { true.takeIf { seen(R.string.cam_second_off) != null } } }
    private fun turnOff() { press(R.string.cam_second_off); find(R.string.cam_second_on) }

    private fun choose(name: String) {
        SystemClock.sleep(500)
        // mentre il foglio si muove un nodo letto prima può non valere più: si riprova finché il tocco arriva
        wait(name) {
            fresh()
            var row = nodes(instrumentation.uiAutomation.rootInActiveWindow).lastOrNull { it.text?.startsWith(name) == true }
            // la voce già scelta non si può premere: basta chiudere il foglio
            while (row != null && !row.isClickable && !row.isChecked) row = row.parent
            if (row?.isClickable == false) true.takeIf { instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) } else
            true.takeIf { row?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
        }
        SystemClock.sleep(1500)
    }

    private fun nodes(from: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (from == null) return@sequence
        yield(from)
        for (i in 0 until from.childCount) yieldAll(nodes(from.getChild(i)))
    }

    /** La copia dello schermo tenuta da UiAutomation può restare indietro. */
    private fun fresh() {
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
    }

    private fun seen(text: Int): AccessibilityNodeInfo? {
        val wanted = activity.getString(text)
        fresh()
        return nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull {
            it.isEnabled && (it.contentDescription?.toString() == wanted || it.text?.toString() == wanted)
        }
    }

    private fun <T : Any> wait(what: String, seconds: Int = 30, get: () -> T?): T {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (SystemClock.elapsedRealtime() < end) {
            get()?.let { return it }
            SystemClock.sleep(40)
        }
        shot("failed")
        throw AssertionError("non arriva: $what")
    }

    private fun find(text: Int) = wait(activity.getString(text)) { seen(text) }

    private fun press(text: Int) {
        // un nodo letto mentre la schermata cambia può non valere più: si rilegge finché il tocco arriva
        wait(activity.getString(text)) {
            var node = seen(text)
            while (node != null && !node.isClickable) node = node.parent
            true.takeIf { node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
        }
    }

    private fun shot(name: String) {
        val folder = File(app.getExternalFilesDir(null), "shots").apply { mkdirs() }
        val prefix = InstrumentationRegistry.getArguments().getString("look", "it")
        instrumentation.uiAutomation.takeScreenshot()?.let { picture ->
            File(folder, "$prefix-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun record() {
        press(R.string.document_record)
        find(R.string.audio_recording_stop)
    }

    private fun stop(): SavedTake {
        press(R.string.audio_recording_stop)
        val take = wait("la ripresa salvata", 20) { model.studio.lastTake }
        made += (take.clips.map { it.file } + take.clips.mapNotNull { it.second?.file }).distinct()
        return take
    }

    private class Movie(val frames: List<Long>, val length: Long) {
        /** I salti più lunghi fra due fotogrammi: dove cominciano e quanto durano, in millisecondi. */
        val gaps get() = frames.zipWithNext { a, b -> a / 1000 to (b - a) / 1000 }.sortedByDescending { it.second }.take(5)
    }

    private fun movie(file: File): Movie {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(file.path)
            val track = (0 until extractor.trackCount).first { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            extractor.selectTrack(track)
            val frames = buildList {
                while (extractor.sampleTime >= 0) {
                    add(extractor.sampleTime)
                    extractor.advance()
                }
            }.sorted()
            return Movie(frames, extractor.getTrackFormat(track).getLong(MediaFormat.KEY_DURATION))
        } finally {
            extractor.release()
        }
    }

    private fun check(clips: List<Clip>, vararg seconds: Boolean) {
        val file = clips.first().file
        val main = movie(file)
        Log.i("SecondCamera", "prima: ${main.frames.size} fotogrammi, ${main.length / 1000} ms, salti ${main.gaps}, tagli ${clips.map { it.start / 1000 }}")
        assertEquals(seconds.toList(), clips.map { it.second != null })
        assertTrue(clips.all { it.file == file })
        assertEquals(clips.drop(1).map { it.start }, clips.dropLast(1).map { it.end })
        assertEquals(main.length, clips.last().end)
        for (clip in clips) {
            val second = clip.second ?: continue
            val film = movie(second.file)
            val from = clip.start + second.offset
            Log.i("SecondCamera", "${second.file.name}: ${film.frames.size} fotogrammi, primo ${film.frames.first()}, da $from a ${clip.end + second.offset} di ${film.length}")
            assertTrue(film.frames.size > 5)
            // il taglio cade sul primo fotogramma dell'altro file, salvo quando le due cominciano insieme
            if (clip != clips.first()) assertTrue("$from ${film.frames.first()}", abs(from - film.frames.first()) < 2_000)
            assertTrue(clip.end + second.offset <= film.length + 500_000)
            // un fotogramma rimasto dall'accensione di prima allungherebbe il file
            assertTrue(film.length - (clip.end + second.offset) < 500_000)
        }
    }

    private fun check(take: SavedTake, vararg seconds: Boolean) {
        val clips = take.clips
        check(clips, *seconds)
        assertEquals(clips, app.let { model.studio.projects.load(take.project.id)!!.clips.takeLast(clips.size) })
        app.contentResolver.query(videos, arrayOf(MediaStore.Video.Media.DATA), "${MediaStore.Video.Media.DATA} LIKE ?",
            arrayOf("${take.file.path.removeSuffix(".mp4")}%"), null)!!.use { assertEquals("niente file in più", take.videos, it.count) }
    }

    @Test fun microphoneTurnsOffAndOn() {
        open(small = false)
        press(R.string.cam_mic_off)
        find(R.string.cam_silent)
        shot("microphone-off")
        press(R.string.cam_silent)
        find(R.string.cam_mic_off)
    }

    /** Non dichiarata: si accende solo se la si chiede, e non si dà per buona finché una ripresa non è riuscita. */
    @Test fun undeclaredPairOpensOnlyWhenAsked() {
        open(small = false, declared = false)
        val preferences = app.getSharedPreferences("camera_controls", 0)
        SystemClock.sleep(1500)
        shot("undeclared")
        assertFalse(preferences.getBoolean("undeclared_pair", false))
        twoFromSheet()
        wait("due camere in anteprima") { true.takeIf { seen(R.string.document_record) != null } }
        shot("undeclared-two")
        assertFalse(preferences.getBoolean("undeclared_pair", false))
    }

    @Test fun accesaDueVolteMentreSiRegistra() {
        open()
        shot("ready")
        record()
        SystemClock.sleep(1500)
        press(R.string.cam_second_on)
        find(R.string.cam_second_off)
        SystemClock.sleep(2000)
        shot("recording-two")
        press(R.string.cam_second_off)
        find(R.string.cam_second_on)
        SystemClock.sleep(1500)
        press(R.string.cam_second_on)
        find(R.string.cam_second_off)
        SystemClock.sleep(2000)
        check(stop(), false, true, false, true)
        find(R.string.cam_take_saved)
        shot("saved")
    }

    @Test fun laSchedaDellaRipresaSiToglieColDito() {
        open()
        record()
        SystemClock.sleep(1500)
        stop()
        find(R.string.cam_take_saved)
        SystemClock.sleep(1000)
        shot("card")
        val place = Rect().also { find(R.string.cam_take_saved).getBoundsInScreen(it) }
        val high = place.exactCenterY() / activity.windowManager.currentWindowMetrics.bounds.height()
        touch(listOf(List(8) { .2f + it * .1f to high }))
        wait("la scheda tolta", 5) { true.takeIf { model.studio.lastTake == null && seen(R.string.cam_take_saved) == null } }
        shot("card-gone")
        find(R.string.document_record)
    }

    @Test fun partitaConDueESpenta() {
        open()
        twoFromSheet()
        shot("preview-two")
        record()
        SystemClock.sleep(2000)
        press(R.string.cam_second_off)
        find(R.string.cam_second_on)
        SystemClock.sleep(1500)
        check(stop(), true, false)
    }

    @Test fun unAccensioneBreveNonLasciaFile() {
        open()
        record()
        SystemClock.sleep(1000)
        press(R.string.cam_second_on)
        press(R.string.cam_second_off)
        find(R.string.cam_second_on)
        SystemClock.sleep(800)
        val take = stop()
        // sul filo del mezzo secondo può restare: l'importante è che file e progetto dicano la stessa cosa
        if (take.videos == 1) check(take, false) else check(take, false, true, false)
    }

    @SuppressLint("MissingPermission")
    @Test fun seLaSecondaSparisceLaPrimaContinua() {
        open()
        record()
        SystemClock.sleep(1000)
        press(R.string.cam_second_on)
        find(R.string.cam_second_off)
        // il pulsante si accende al tocco, i fotogrammi arrivano dopo
        SystemClock.sleep(4000)
        // riaprirla la toglie a chi la stava usando
        var thief: CameraDevice? = null
        manager.openCamera(manager.cameraIdList[1], object : CameraDevice.StateCallback() {
            override fun onOpened(camera: CameraDevice) { thief = camera }
            override fun onDisconnected(camera: CameraDevice) = camera.close()
            override fun onError(camera: CameraDevice, error: Int) = camera.close()
        }, Handler(Looper.getMainLooper()))
        wait("la seconda si spegne") { true.takeIf { seen(R.string.cam_second_off) == null } }
        shot("second-lost")
        thief?.close()
        SystemClock.sleep(1500)
        assertNotNull(seen(R.string.audio_recording_stop))
        check(stop(), false, true, false)
    }

    @Test fun seLaCoppiaNonSiApreNeRestaUna() {
        open { lenses -> lenses.map { if (it.front) it.copy(id = "99") else it } }
        shot("alone")
        record()
        SystemClock.sleep(1000)
        press(R.string.cam_second_on)
        find(R.string.capture_second_unavailable)
        assertNotNull(seen(R.string.cam_second_on))
        SystemClock.sleep(500)
        check(stop(), false)
    }

    /** Nuovo → Video, registra, e «Due camere» toccato tre volte: accesa, spenta, accesa. */
    private fun newVideo(): VideoProject {
        SystemClock.sleep(500)
        record()
        SystemClock.sleep(1000)
        turnOn()
        SystemClock.sleep(3000)
        shot("video-two")
        turnOff()
        SystemClock.sleep(1000)
        turnOn()
        SystemClock.sleep(3000)
        press(R.string.audio_recording_stop)
        val project = wait("la conferma", 20) { model.camera.review }
        check(project.clips, false, true, false, true)
        assertEquals(3, project.files.size)
        assertEquals(project.files.toSet(), recordingFiles(project.files.first()).toSet())
        find(R.string.cam_retake)
        return project
    }

    @Test fun nuovoVideoRifai() {
        open(video = true)
        val first = newVideo()
        SystemClock.sleep(1500)
        shot("video-review")
        press(R.string.cam_retake)
        press(R.string.common_delete)
        find(R.string.document_record)
        assertTrue(first.files.none { it.exists() })
        instrumentation.runOnMainSync { model.camera.cancel() }
        wait("la fotocamera si chiude") { true.takeIf { model.camera.request == null } }
        assertTrue(recordingFiles(first.files.first()).isEmpty())
    }

    /** «Monta» lascia la ripresa nel suo documento, e anche quella aggiunta dall'editor ci entra senza passare dalla galleria. */
    @Test fun nuovoVideoMonta() {
        // senza accesso ai file l'editor non si apre
        assumeTrue(android.os.Environment.isExternalStorageManager())
        val before = gallery()
        open(video = true)
        val take = newVideo()
        press(R.string.cam_edit_action)
        val id = wait("l'editor", 30) { model.studio.open }
        val project = model.studio.projects.load(id)!!
        assertTrue(model.studio.projects.isDocument(id))
        check(project.clips, false, true, false, true)
        assertEquals(take.length, project.length)
        assertTrue(take.files.none { it.exists() })
        SystemClock.sleep(8000)
        shot("video-editor")
        instrumentation.runOnMainSync { model.videoEditor.record() }
        find(R.string.document_record)
        chooseHd()
        record()
        SystemClock.sleep(3000)
        press(R.string.audio_recording_stop)
        val longer = wait("la ripresa nel documento", 30) { model.studio.projects.load(id)?.takeIf { it.clips.size == project.clips.size + 1 } }
        assertTrue(longer.files.all { app.library.ownerOf(it) == id })
        wait("la ripresa di partenza si toglie") { true.takeIf { File(app.filesDir, "shots/document").list().isNullOrEmpty() } }
        assertEquals(before, gallery())
        instrumentation.runOnMainSync { model.studio.camera = null; model.studio.open = null }
        app.library.delete(id)
    }

    private fun gallery() = app.contentResolver.query(videos, arrayOf(MediaStore.Video.Media.DATA), null, null, null)!!.use { c ->
        buildSet { while (c.moveToNext()) add(c.getString(0)) }
    }

    @Test fun nuovoVideoSemplice() {
        open(video = true)
        val before = app.library.list().map { it.id }.toSet()
        val take = newVideo()
        press(R.string.cam_simple_video)
        press(R.string.common_save)
        val id = wait("il documento", 90) { app.library.list().map { it.id }.firstOrNull { it !in before } }
        val film = movie(app.library.file(id)!!)
        Log.i("SecondCamera", "video semplice: ${film.length / 1000} ms, ripresa ${take.length / 1000} ms")
        assertTrue(abs(film.length - take.length) < 200_000)
        wait("le riprese si cancellano") { true.takeIf { take.files.none { it.exists() } } }
        app.library.file(id)!!.copyTo(File(app.getExternalFilesDir(null), "shots/simple.mp4"), overwrite = true)
    }

    /** Le dita sullo schermo, in parti della finestra: [points] sono le posizioni a ogni passo, un elenco per dito. */
    private fun touch(points: List<List<Pair<Float, Float>>>, held: () -> Unit = {}) {
        val metrics = activity.windowManager.currentWindowMetrics.bounds
        val start = SystemClock.uptimeMillis()
        fun send(action: Int, step: Int, fingers: Int) {
            val properties = Array(fingers) { MotionEvent.PointerProperties().apply { id = it; toolType = MotionEvent.TOOL_TYPE_FINGER } }
            val places = Array(fingers) { MotionEvent.PointerCoords().apply {
                x = points[it][step].first * metrics.width(); y = points[it][step].second * metrics.height(); pressure = 1f; size = 1f
            } }
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, fingers, properties, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            instrumentation.uiAutomation.injectInputEvent(event, true)
            event.recycle()
        }
        val second = MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT)
        send(MotionEvent.ACTION_DOWN, 0, 1)
        SystemClock.sleep(300)
        held()
        if (points.size > 1) send(second, 0, 2)
        for (step in points.first().indices) {
            send(MotionEvent.ACTION_MOVE, step, points.size)
            SystemClock.sleep(30)
        }
        if (points.size > 1) send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), points.first().lastIndex, 2)
        send(MotionEvent.ACTION_UP, points.first().lastIndex, 1)
        SystemClock.sleep(400)
    }

    /** La linea si trascina e si gira mentre si registra, e il video finito la mostra così. */
    @Test fun laLineaSiMuoveMentreSiRegistra() {
        app.getSharedPreferences("camera_controls", 0).edit().putString("pair_look", VideoProjects.encode(PairLook(layout = PairLayout.HALVES))).commit()
        open(video = true)
        val before = app.library.list().map { it.id }.toSet()
        twoFromSheet()
        SystemClock.sleep(1000)
        shot("line")
        record()
        SystemClock.sleep(1000)
        touch(listOf(List(20) { .5f to .5f - it * .008f })) { shot("line-held") }
        shot("line-moved")
        SystemClock.sleep(700)
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        val tall = bounds.height().toFloat() / bounds.width()
        // il primo dito sulla linea, l'altro gli gira attorno per un giro e un quarto
        val at = .5f to .5f - 19 * .008f
        touch(listOf(List(60) { at }, List(60) { step ->
            val angle = Math.toRadians(step * 450.0 / 59)
            at.first + .3f * Math.cos(angle).toFloat() to at.second + .3f / tall * Math.sin(angle).toFloat()
        }))
        shot("line-turned")
        SystemClock.sleep(1200)
        press(R.string.audio_recording_stop)
        val project = wait("la conferma", 20) { model.camera.review }
        val view = project.clips.single().second!!
        val last = view.lookAt(project.clips.single().end)
        Log.i("SecondCamera", "linea: ${view.moves.size} movimenti, prima ${view.look.split}, alla fine ${last.split} e ${last.tilt} gradi")
        assertEquals(450f, last.tilt, 25f)
        assertTrue(view.moves.minOf { it.look.split } < .4f)
        press(R.string.cam_simple_video)
        press(R.string.common_save)
        val id = wait("il documento", 90) { app.library.list().map { it.id }.firstOrNull { it !in before } }
        app.library.file(id)!!.copyTo(File(app.getExternalFilesDir(null), "shots/line.mp4"), overwrite = true)
    }

    /** Il cerchio cresce oltre i bordi e resta il riquadro. */
    @Test fun ilCerchioEsceDalloSchermo() {
        app.getSharedPreferences("camera_controls", 0).edit()
            .putString("pair_look", VideoProjects.encode(PairLook(shape = PairShape.CIRCLE, x = .8f, y = .4f, size = 1.6f))).commit()
        open(video = true)
        twoFromSheet()
        SystemClock.sleep(1000)
        shot("circle")
        touch(listOf(List(20) { .7f to .45f + it * .02f }))
        shot("circle-moved")
    }

    /** Un tocco mentre la seconda si sta accendendo non si perde. */
    @Test fun toccatoDueVolteDiSeguitoRestaSpenta() {
        open()
        record()
        SystemClock.sleep(1000)
        val pill = find(R.string.cam_second_on).let { var n: AccessibilityNodeInfo = it; while (!n.isClickable) n = n.parent; n }
        repeat(2) { pill.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        SystemClock.sleep(2500)
        assertNotNull(seen(R.string.cam_second_on))
        val take = stop()
        if (take.videos == 1) check(take, false) else check(take, false, true, false)
    }

    @Test fun iLimitiSiVedonoPrima() {
        // quella che registra in Full HD fa da prima: con l'altra insieme il telefono finto dice di no
        open(small = false) { lenses ->
            lenses.sortedByDescending { it.front }.map { it.copy(front = !it.front, qualities = if (it.front) it.qualities + uhd else it.qualities) }
        }
        SystemClock.sleep(1500)
        press(R.string.cam_quality)
        find(R.string.cam_quality_one)
        find(R.string.cam_quality_both)
        SystemClock.sleep(700)
        shot("quality")
        choose(activity.getString(R.string.cam_format, "Full HD", 30))
        record()
        SystemClock.sleep(1000)
        press(R.string.cam_second_on)
        val (now, other) = qualityNames(fullHd, hd)
        val why = activity.getString(R.string.cam_second_limit, now, other)
        wait(why) { nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == why } }
        shot("limited")
        assertNull(seen(R.string.cam_second_off))
        check(stop(), false)
    }

    @Test fun senzaTenerlaProntaLoSpiega() {
        app.getSharedPreferences("camera_controls", 0).edit().putBoolean("second_ready", false).commit()
        open()
        record()
        SystemClock.sleep(1000)
        press(R.string.cam_second_on)
        find(R.string.cam_second_not_ready)
        shot("not-ready")
        check(stop(), false)
    }

    /** Due pause con le due fotocamere: il tempo fermo non c'è in nessuno dei due file, e si sovrappongono ancora. */
    @Test fun inPausaIDueFilmatiRestanoAllineati() {
        open()
        twoFromSheet()
        val start = SystemClock.elapsedRealtime()
        var still = 0L
        record()
        SystemClock.sleep(2000)
        repeat(2) {
            press(R.string.audio_pause)
            find(R.string.audio_resume)
            val from = SystemClock.elapsedRealtime()
            SystemClock.sleep(3000)
            if (it == 0) shot("paused")
            still += SystemClock.elapsedRealtime() - from
            press(R.string.audio_resume)
            find(R.string.audio_pause)
            SystemClock.sleep(2000)
        }
        val take = stop()
        val most = SystemClock.elapsedRealtime() - start - still
        val length = take.clips.sumOf { it.length } / 1000
        Log.i("SecondCamera", "ferma per $still ms: $length ms, al massimo $most, salti ${movie(take.file).gaps}")
        assertTrue("$length $most", length in 5000..most)
        // a una pausa la ripresa si può dividere, ma i due filmati sono sempre gli stessi e il punto del secondo va sempre avanti
        val seconds = take.clips.mapNotNull { clip -> clip.second?.let { it.file to clip.start + it.offset } }
        assertEquals(1, seconds.map { it.first }.distinct().size)
        assertEquals(seconds, seconds.sortedBy { it.second })
        val film = movie(seconds.first().first)
        assertTrue("${film.length} $length", abs(film.length / 1000 - length) < 3000)
    }

    /** Toccata in pausa, la seconda si accende quando si riprende. */
    @Test fun accesaInPausaParteAllaRipresa() {
        open()
        record()
        SystemClock.sleep(2000)
        press(R.string.audio_pause)
        find(R.string.audio_resume)
        press(R.string.cam_second_on)
        SystemClock.sleep(1500)
        press(R.string.audio_resume)
        SystemClock.sleep(3500)
        check(stop(), false, true)
    }

    @Test fun fermataInPausaSiSalva() {
        open(video = true)
        val start = SystemClock.elapsedRealtime()
        record()
        SystemClock.sleep(2500)
        press(R.string.audio_pause)
        find(R.string.audio_resume)
        val most = (SystemClock.elapsedRealtime() - start) * 1000
        SystemClock.sleep(4000)
        press(R.string.audio_recording_stop)
        val project = wait("la conferma", 20) { model.camera.review }
        assertTrue("${project.length} $most", project.length in 1_000_000..most)
    }

    /** Da foto a video e ritorno, senza che le due fotocamere si pestino i piedi; poi i tasti del volume registrano e fermano. */
    @Test fun daFotoAVideoEITastiDelVolume() {
        open(video = true)
        repeat(3) {
            press(R.string.common_photo)
            find(R.string.document_take_photo)
            press(R.string.common_video)
            find(R.string.document_record)
        }
        assertTrue(model.camera.request!!.file.name.endsWith(".mp4"))
        chooseHd()
        // cambiando qualità la fotocamera si riapre, e intanto il tasto non registra: deve restare pronta per un po'
        var since = SystemClock.elapsedRealtime()
        wait("la fotocamera pronta") {
            if (seen(R.string.document_record) == null) since = SystemClock.elapsedRealtime()
            true.takeIf { SystemClock.elapsedRealtime() - since > 3000 }
        }
        volume()
        find(R.string.audio_recording_stop)
        SystemClock.sleep(2000)
        volume()
        wait("la conferma", 20) { model.camera.review }
    }

    @Test fun laFotoDavantiEsceSpecchiata() {
        val pictures = listOf(false, true).map { mirror ->
            app.getSharedPreferences("camera_controls", 0).edit().putBoolean("mirror", mirror).commit()
            open(video = true)
            press(R.string.common_photo)
            find(R.string.document_take_photo)
            press(R.string.cam_flip)
            SystemClock.sleep(3000)
            val sign = activity.getString(R.string.cam_remove, activity.getString(R.string.cam_mirror))
            fun signed() = fresh().let { nodes(instrumentation.uiAutomation.rootInActiveWindow).any { it.contentDescription == sign } }
            if (mirror) wait(sign) { true.takeIf { signed() } } else assertFalse(signed())
            volume()
            val file = wait("la foto", 20) { model.camera.request?.takeIf { it.step == CameraStep.REVIEW }?.file }
            android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(file)) { decoder, _, _ -> decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE }.also {
                instrumentation.runOnMainSync { model.camera.cancel(); activity.finish() }
                SystemClock.sleep(1500)
            }
        }
        val (plain, mirrored) = pictures.map { Bitmap.createScaledBitmap(it, 24, 24, true) }
        fun distance(flip: Boolean) = (0 until 24 * 24).sumOf { i ->
            val a = plain.getPixel(i % 24, i / 24)
            val b = mirrored.getPixel(if (flip) 23 - i % 24 else i % 24, i / 24)
            abs((a and 255) - (b and 255)) + abs((a shr 8 and 255) - (b shr 8 and 255))
        }
        Log.i("SecondCamera", "specchio: dritta ${distance(false)}, girata ${distance(true)}")
        assertTrue(distance(true) < distance(false))
    }

    private fun tool(name: Int) {
        press(R.string.common_more)
        SystemClock.sleep(700)
        val start = activity.getString(name)
        wait(start) {
            fresh()
            nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull { it.contentDescription?.startsWith("$start.") == true }
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it }
        }
    }

    /** Accelerato 15×: dieci secondi veri diventano meno di uno, in un MP4 normale. */
    @Test fun accelerato() {
        open(video = true)
        tool(R.string.cam_speed)
        choose(activity.getString(R.string.cam_fast, 15))
        val start = SystemClock.elapsedRealtime()
        record()
        SystemClock.sleep(9000)
        shot("time-lapse")
        press(R.string.audio_recording_stop)
        val real = SystemClock.elapsedRealtime() - start
        val file = wait("la conferma") { model.camera.review }.files.single()
        val film = movie(file)
        Log.i("SecondCamera", "accelerato: $real ms veri, ${film.frames.size} fotogrammi, ${film.length / 1000} ms")
        assertTrue(film.frames.size in 10..(real / 500 + 2).toInt())
        assertTrue(film.gaps.all { it.second in 20..120 })
    }

    @Test fun unaFotoMentreSiRegistra() {
        val before = app.library.list().map { it.id }.toSet()
        open(video = true)
        SystemClock.sleep(1500)
        record()
        assumeTrue("questa combinazione non è ammessa", seen(R.string.cam_snap_detail) != null)
        SystemClock.sleep(1500)
        press(R.string.cam_snap_detail)
        val id = wait("la foto") { app.library.list().map { it.id }.firstOrNull { it !in before } }
        shot("snap")
        SystemClock.sleep(1500)
        press(R.string.audio_recording_stop)
        val project = wait("la conferma") { model.camera.review }
        val picture = android.graphics.BitmapFactory.decodeFile(app.library.file(id)!!.path)
        Log.i("SecondCamera", "foto ${picture.width}×${picture.height}, video ${project.length / 1000} ms, salti ${movie(project.files.first()).gaps}")
        assertEquals(9 * maxOf(picture.width, picture.height), 16 * minOf(picture.width, picture.height))
        app.library.delete(id)
    }

    /** Tenendo premuto si scatta di fila; poi se ne tengono due e le altre spariscono. */
    @Test fun raffica() {
        val before = app.library.list().map { it.id }.toSet()
        open(video = true)
        press(R.string.common_photo)
        val shutter = find(R.string.document_take_photo)
        SystemClock.sleep(1500)
        val place = android.graphics.Rect().also(shutter::getBoundsInScreen)
        val bounds = activity.windowManager.currentWindowMetrics.bounds
        val at = place.exactCenterX() / bounds.width() to place.exactCenterY() / bounds.height()
        touch(listOf(List(150) { at })) { shot("burst") }
        val shots = wait("la scelta") { model.camera.series.takeIf { it.isNotEmpty() } }
        Log.i("SecondCamera", "raffica: ${shots.size} foto")
        assertTrue(shots.size > 2)
        SystemClock.sleep(1500)
        wait("la seconda foto") {
            fresh()
            val name = activity.getString(R.string.cam_burst_photo, 2, shots.size)
            nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull { it.contentDescription == name }?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it }
        }
        SystemClock.sleep(1000)
        shot("burst-choice")
        val folder = shots.first().parentFile!!
        val save = activity.resources.getQuantityString(R.plurals.cam_burst_save, 2, 2)
        wait(save) {
            fresh()
            var node = nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == save }
            while (node != null && !node.isClickable) node = node.parent
            node?.performAction(AccessibilityNodeInfo.ACTION_CLICK)?.takeIf { it }
        }
        val added = wait("due documenti") { app.library.list().map { it.id }.filter { it !in before }.takeIf { it.size == 2 && model.camera.request == null } }
        // gli scatti scartati si cancellano su disco subito dopo la chiusura
        wait("la pulizia") { true.takeIf { folder.listFiles().orEmpty().none { "-burst-" in it.name } } }
        added.forEach(app.library::delete)
    }

    @Test fun iComandiManuali() {
        open(video = true)
        tool(R.string.cam_manual)
        SystemClock.sleep(1000)
        shot("manual")
        val before = instrumentation.uiAutomation.takeScreenshot()
        choose(activity.getString(R.string.cam_time))
        choose("1/500")
        SystemClock.sleep(1500)
        shot("manual-time")
        val after = instrumentation.uiAutomation.takeScreenshot()
        assertFalse(before.sameAs(after))
        find(R.string.cam_manual)
        record()
        SystemClock.sleep(2000)
        press(R.string.audio_recording_stop)
        wait("la conferma") { model.camera.review }
    }

    private fun volume() {
        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_VOLUME_UP)
        SystemClock.sleep(500)
    }
}
