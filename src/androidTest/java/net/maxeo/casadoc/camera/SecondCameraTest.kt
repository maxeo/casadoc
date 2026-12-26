package net.maxeo.casadoc.camera

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CameraTarget
import net.maxeo.casadoc.CasadocApp
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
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
    }

    @After fun clean() {
        catalogSource = CameraManager::catalog
        if (::activity.isInitialized) instrumentation.runOnMainSync {
            model.studio.camera = null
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
    private fun open(small: Boolean = true, change: (List<Lens>) -> List<Lens> = { it }) {
        catalogSource = { m, still ->
            val lenses = change(m.catalog(still).singles.map { it.copy(qualities = listOf(hd, fullHd)) })
            CameraPlan(lenses, emptyList(), setOf(lenses.map { it.id }.toSet()))
        }
        instrumentation.runOnMainSync { app.settings.introSeen() }
        activity = instrumentation.startActivitySync(Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        instrumentation.runOnMainSync {
            model = ViewModelProvider(activity)[AppViewModel::class.java]
            model.studio.camera = CameraTarget.Project(null)
        }
        find(R.string.document_record)
        if (small) {
            press(R.string.cam_quality)
            choose(activity.getString(R.string.cam_format, "HD", 30))
        }
    }

    private fun choose(name: String) {
        SystemClock.sleep(500)
        var row = wait(name) { nodes(instrumentation.uiAutomation.rootInActiveWindow).lastOrNull { it.text?.startsWith(name) == true } }
        while (!row.isClickable) row = row.parent
        row.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        SystemClock.sleep(1500)
    }

    private fun nodes(from: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
        if (from == null) return@sequence
        yield(from)
        for (i in 0 until from.childCount) yieldAll(nodes(from.getChild(i)))
    }

    private fun seen(text: Int): AccessibilityNodeInfo? {
        val wanted = activity.getString(text)
        // la copia tenuta da UiAutomation può restare indietro
        if (android.os.Build.VERSION.SDK_INT >= 34) instrumentation.uiAutomation.clearCache()
        return nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull {
            it.isEnabled && (it.contentDescription?.toString() == wanted || it.text?.toString() == wanted)
        }
    }

    private fun <T : Any> wait(what: String, seconds: Int = 12, get: () -> T?): T {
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
        var node: AccessibilityNodeInfo? = find(text)
        while (node != null && !node.isClickable) node = node.parent
        assertTrue(activity.getString(text), node!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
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

    private fun check(take: SavedTake, vararg seconds: Boolean) {
        val clips = take.clips
        val main = movie(take.file)
        Log.i("SecondCamera", "prima: ${main.frames.size} fotogrammi, ${main.length / 1000} ms, salti ${main.gaps}, tagli ${clips.map { it.start / 1000 }}")
        assertEquals(seconds.toList(), clips.map { it.second != null })
        assertTrue(clips.all { it.file == take.file })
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
        }
        assertEquals(clips, app.let { model.studio.projects.load(take.project.id)!!.clips.takeLast(clips.size) })
        app.contentResolver.query(videos, arrayOf(MediaStore.Video.Media.DATA), "${MediaStore.Video.Media.DATA} LIKE ?",
            arrayOf("${take.file.path.removeSuffix(".mp4")}%"), null)!!.use { assertEquals("niente file in più", take.videos, it.count) }
    }

    @Test fun accesaDueVolteMentreSiRegistra() {
        open()
        find(R.string.cam_second_on)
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

    @Test fun partitaConDueESpenta() {
        open()
        press(R.string.cam_second_on)
        find(R.string.cam_second_off)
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
        SystemClock.sleep(1500)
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
        assertNull(seen(R.string.cam_second_on))
        shot("alone")
        record()
        SystemClock.sleep(1500)
        check(stop(), false)
    }

    @Test fun iLimitiSiVedonoPrima() {
        open(small = false) { lenses -> lenses.map { if (it.front) it else it.copy(qualities = it.qualities + uhd) } }
        SystemClock.sleep(1500)
        press(R.string.cam_quality)
        find(R.string.cam_quality_one)
        find(R.string.cam_quality_both)
        SystemClock.sleep(700)
        shot("quality")
        choose(activity.getString(R.string.cam_format, "4K", 30))
        press(R.string.cam_second_on)
        SystemClock.sleep(700)
        shot("limited")
        assertNull(seen(R.string.cam_second_off))
        press(R.string.cam_dual)
        SystemClock.sleep(900)
        shot("options")
    }
}
