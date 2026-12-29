package net.maxeo.casadoc.camera

import android.content.Intent
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.RenderEffect
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import androidx.annotation.RequiresApi
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.MainActivity
import net.maxeo.casadoc.R
import net.maxeo.casadoc.edit.NewPlace
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.Filter
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.Picture
import net.maxeo.casadoc.photoedit.PixelStore
import net.maxeo.casadoc.photoedit.gl.Painter
import net.maxeo.casadoc.retouch.Mood
import net.maxeo.casadoc.smoke.Screen
import net.maxeo.casadoc.ui.camera.LiveShader
import net.maxeo.casadoc.ui.camera.LiveSpeed
import net.maxeo.casadoc.video.EffectKind
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** I filtri della fotocamera, contro quelli dell'editor di foto e dalle schermate vere. Le immagini restano in `files/filter-out`, da guardare. */
@RunWith(AndroidJUnit4::class)
class CameraFilterDeviceTest {
    private val screen = Screen()
    private val app = screen.app
    private val out = File(app.filesDir, "filter-out").also { it.mkdirs() }
    private val folder = File(app.cacheDir, "filter-test").also { it.deleteRecursively(); it.mkdirs() }
    private val store = PixelStore(File(folder, "points"))
    @Suppress("DEPRECATION")
    private val phone = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "FiltriProva")
    private val camera = app.getSharedPreferences("camera", 0)
    private lateinit var model: AppViewModel
    private var painter: Painter? = null

    @Before fun prepare() {
        for (p in listOf("CAMERA", "RECORD_AUDIO")) screen.instrumentation.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.$p")
        if (Build.VERSION.SDK_INT >= 30) screen.shell("appops set ${app.packageName} MANAGE_EXTERNAL_STORAGE allow")
        else for (p in listOf("READ", "WRITE")) screen.instrumentation.uiAutomation.grantRuntimePermission(app.packageName, "android.permission.${p}_EXTERNAL_STORAGE")
        app.getSharedPreferences("camera_controls", 0).edit().clear().commit()
        camera.edit().remove("keepPlainPhoto").commit()
        LiveSpeed.limit = 28.0
        screen.instrumentation.runOnMainSync { app.settings.introSeen(); LiveSpeed.slow = false }
        phone.deleteRecursively()
    }

    @After fun tidy() {
        if (::model.isInitialized) screen.instrumentation.runOnMainSync { model.camera.cancel() }
        runCatching { screen.close() }
        painter?.close()
        store.close()
        folder.deleteRecursively()
        phone.deleteRecursively()
        camera.edit().remove("keepPlainPhoto").commit()
    }

    // ---------------------------------------------------------------- i colori

    private fun argb(r: Int, g: Int, b: Int) = (0xff shl 24) or (r shl 16) or (g shl 8) or b

    /** Riquadri di tinte e sotto una sfumatura. */
    private fun scene(): Bitmap {
        val levels = intArrayOf(24, 90, 160, 232)
        return Bitmap.createBitmap(IntArray(W * H) { i ->
            val (x, y) = i % W to i / W
            val n = x * 8 / W + y * 6 / H * 8
            if (y > H * 5 / 6) (x * 255 / W).let { argb(it, it, it) } else if (n % 8 == 7) levels[n / 8 % 4].let { argb(it, it, it) }
            else argb(levels[(n * 3 + 1) % 4], levels[(n + n / 4) % 4], levels[(n / 2 + 2) % 4])
        }, W, H, Bitmap.Config.ARGB_8888)
    }

    private fun save(b: Bitmap, name: String) = File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }

    /** [b] nell'editor di foto, col filtro [mood] sopra. */
    private fun edited(b: Bitmap, mood: Mood, strength: Float): Bitmap {
        val (w, h) = b.width to b.height
        fun swap(p: IntArray) { for (i in p.indices) p[i] = p[i].let { (it and 0xff00ff00.toInt()) or (it and 0xff shl 16) or (it shr 16 and 0xff) } }
        val pixels = store.create(w, h).use { to ->
            for (top in 0 until h step 64) {
                val n = minOf(64, h - top)
                to.rows(IntArray(w * n).also { b.getPixels(it, 0, w, 0, top, w, n); swap(it) }, n)
            }
            to.finish()
        }
        val all = IntArray(w * h)
        val project = PhotoProject(w, h, listOf(Layer("p", "p", Picture(pixels)), Layer("f", "f", Adjust(Filter(mood)), strength)))
        // uno solo per tutta la prova: farlo, sull'emulatore, dura secondi
        val drawing = painter ?: Painter(store).also { painter = it }
        drawing.strips(project) { strip, count, top -> System.arraycopy(strip, 0, all, top * w, count * w) }
        swap(all)
        return Bitmap.createBitmap(all, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Lo scarto più grande e quello medio fra le medie di 48 zone, in 255esimi: il JPEG sporca i singoli punti. */
    private fun apart(a: Bitmap, b: Bitmap): Pair<Int, Double> {
        assertEquals("larghezza", a.width, b.width)
        assertEquals("altezza", a.height, b.height)
        fun mean(of: Bitmap, x: Int, y: Int): IntArray {
            val sum = IntArray(3)
            val side = 8
            for (dy in -side..side) for (dx in -side..side) of.getPixel(x + dx, y + dy).let { p -> for (c in 0..2) sum[c] += p shr 16 - c * 8 and 255 }
            val n = (2 * side + 1) * (2 * side + 1)
            return IntArray(3) { (sum[it] + n / 2) / n }
        }
        val all = (0 until 48).flatMap { i ->
            val x = (i % 8) * a.width / 8 + a.width / 16
            val y = (i / 8) * a.height / 6 + a.height / 12
            val p = mean(a, x, y)
            val q = mean(b, x, y)
            (0..2).map { abs(p[it] - q[it]) }
        }
        return all.max() to all.average()
    }

    /** Dritta: uno scatto può essere coricato e dirlo solo nei suoi dati. */
    private fun read(f: File): Bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE }

    @Test fun fotoComeNellEditor() {
        val shot = File(folder, "shot.jpg").also { f -> f.outputStream().use { scene().compress(Bitmap.CompressFormat.JPEG, 100, it) } }
        val before = shot.readBytes()
        val made = (Mood.entries.map { CameraFilter(it) } + CameraFilter(Mood.VINTAGE).copy(strength = .5f) + CameraFilter(Mood.NIGHT).copy(strength = .3f)).map { filter ->
            val done = develop(shot, developedFile(shot), PhotoFormat.CLASSIC, filter, app.freeMemory())
            assertTrue(done.filtered)
            val wanted = edited(read(shot), filter.mood!!, filter.strength)
            val got = read(done.file)
            if (filter.strength == 1f) { save(wanted, "editor-${filter.mood}"); save(got, "foto-${filter.mood}") }
            filter to apart(wanted, got).also { Log.i(TAG, "${filter.mood} ${filter.strength}: massimo ${it.first}, medio %.2f".format(it.second)) }
        }
        made.forEach { (f, apart) -> assertTrue("$f $apart", apart.first <= 4) }
        assertArrayEquals("lo scatto non si tocca", before, shot.readBytes())
    }

    @Test fun ogniTaglioELoSpecchio() {
        val shot = File(folder, "shot.jpg").also { f -> f.outputStream().use { scene().compress(Bitmap.CompressFormat.JPEG, 100, it) } }
        for (format in PhotoFormat.entries) for (mirror in listOf(false, true)) {
            val filtered = read(develop(shot, developedFile(shot), format, CameraFilter(Mood.VINTAGE), app.freeMemory(), mirror).file)
            val plain = read(develop(shot, developedFile(shot, plain = true), format, null, app.freeMemory(), mirror).file)
            val apart = apart(edited(plain, Mood.VINTAGE, 1f), filtered)
            Log.i(TAG, "$format specchio $mirror ${filtered.width}×${filtered.height}: $apart")
            assertEquals(format.ratio(true), filtered.width.toFloat() / filtered.height, .01f)
            assertTrue("$format $mirror $apart", apart.first <= 4)
        }
    }

    @Test fun seIlFiltroNonRiesceLaFotoCeLoStesso() {
        val shot = File(folder, "shot.jpg").also { f -> f.outputStream().use { scene().compress(Bitmap.CompressFormat.JPEG, 100, it) } }
        // in una foto lo sfocato non si sa fare: è l'errore più semplice da provocare
        val broken = CameraFilter(EffectKind.BLUR)
        val whole = develop(shot, developedFile(shot), PhotoFormat.CLASSIC, broken, app.freeMemory())
        assertFalse(whole.filtered)
        assertEquals(shot, whole.file)
        val square = develop(shot, developedFile(shot), PhotoFormat.SQUARE, broken, app.freeMemory())
        assertFalse(square.filtered)
        assertEquals(read(square.file).width, read(square.file).height)
        // e se il file non si apre proprio, resta lui
        val bad = File(folder, "bad.jpg").also { it.writeText("non è una foto") }
        assertEquals(bad, develop(bad, developedFile(bad), PhotoFormat.SQUARE, CameraFilter(Mood.NOIR), app.freeMemory()).file)
        assertFalse(developedFile(bad).exists())
    }

    /** Lo shader sullo schermo contro l'editor di foto. */
    @SdkSuppress(minSdkVersion = 33) @RequiresApi(33)
    @Test fun dalVivoComeNellEditor() {
        val picture = scene()
        val activity = screen.launch()
        val view = ImageView(activity)
        screen.instrumentation.runOnMainSync {
            view.setImageBitmap(picture)
            view.scaleType = ImageView.ScaleType.FIT_XY
            view.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            activity.setContentView(android.widget.FrameLayout(activity).apply { addView(view, W, H) })
        }
        val made = Mood.entries.map { mood ->
            val strength = if (mood.ordinal % 2 == 0) 1f else .6f
            // Any: prima di Android 12 JUnit, leggendo i metodi della classe, non troverebbe il tipo
            val live: Any = LiveShader(mood).effect(strength)
            screen.instrumentation.runOnMainSync { view.setRenderEffect(live as RenderEffect) }
            screen.instrumentation.waitForIdleSync()
            SystemClock.sleep(400)
            val at = IntArray(2).also(view::getLocationInWindow)
            val seen = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
            val copied = CountDownLatch(1)
            PixelCopy.request(activity.window, android.graphics.Rect(at[0], at[1], at[0] + W, at[1] + H), seen, { copied.countDown() }, android.os.Handler(android.os.Looper.getMainLooper()))
            assertTrue(copied.await(20, TimeUnit.SECONDS))
            save(seen, "vivo-$mood")
            mood to apart(edited(picture, mood, strength), seen).also { Log.i(TAG, "dal vivo $mood $strength: massimo ${it.first}, medio %.2f".format(it.second)) }
        }
        made.forEach { (mood, apart) -> assertTrue("$mood $apart", apart.first <= 4) }
    }

    // ---------------------------------------------------------------- le schermate

    private fun open(video: Boolean) {
        assumeTrue("nessuna fotocamera", frameLens(app.getSystemService(android.hardware.camera2.CameraManager::class.java)) != null)
        // sull'emulatore la scheda grafica è finta e lentissima: qui si guarda lo shader, non il ripiego
        LiveSpeed.limit = Double.MAX_VALUE
        val activity = screen.launch()
        screen.instrumentation.runOnMainSync {
            model = ViewModelProvider(activity)[AppViewModel::class.java]
            model.camera.start(video, "Prova", NewPlace.Phone(phone, Environment.getExternalStorageDirectory()))
        }
        screen.find(if (video) R.string.document_record else R.string.document_take_photo)
        ready(video)
    }

    private fun ready(video: Boolean) = screen.wait("la fotocamera pronta") { screen.seen(screen.text(if (video) R.string.document_record else R.string.document_take_photo))?.takeIf { it.isEnabled } }

    /** Preme [filter] nella striscia o nella barra dei comandi, che scorrono di lato. */
    private fun pick(filter: Int) {
        val name = screen.text(filter)
        fun all(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { all(n.getChild(it)) }
        var way = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_RIGHT
        screen.wait("«$name» scorrendo di lato") {
            screen.seen(name) ?: run {
                all(screen.instrumentation.uiAutomation.rootInActiveWindow).lastOrNull { way in it.actionList }?.performAction(way.id)
                    ?: run { way = AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_LEFT }
                SystemClock.sleep(300)
                null
            }
        }
        screen.press(name) { screen.seen(name) }
    }

    private fun shot(name: String) = save(screen.picture(), "schermo-$name")

    /** Lo stesso scatto: con «Salva anche l'originale» sul telefono ci sono tutti e due, e l'editor di foto sul secondo deve dare il primo. */
    @Test fun scattoColFiltroEOriginale() {
        open(video = false)
        pick(R.string.cam_effects)
        screen.find(R.string.cam_gray)
        SystemClock.sleep(1500)
        shot("striscia")
        pick(R.string.photoedit_mood_cinema)
        SystemClock.sleep(2500)
        shot("cinema")
        screen.press(R.string.document_take_photo)
        screen.find(R.string.cam_keep_plain)
        SystemClock.sleep(1500)
        shot("revisione")
        screen.press(R.string.cam_use)
        val files = screen.wait("le due foto") { phone.listFiles()?.takeIf { it.size == 2 } }
        val plain = files.single { it.name.contains(screen.text(R.string.cam_plain_name, "Prova")) }
        val filtered = files.single { it != plain }
        val apart = apart(edited(read(plain), Mood.CINEMA, 1f), read(filtered))
        Log.i(TAG, "scatto vero ${files.map { it.name }}: massimo ${apart.first}, medio ${apart.second}")
        save(read(plain), "scatto-originale")
        save(read(filtered), "scatto-cinema")
        assertTrue("$apart", apart.first <= 4)
    }

    /** Nella revisione il filtro si toglie: la foto è lo scatto com'era, una sola. La scelta dell'interruttore resta per la volta dopo. */
    @Test fun nellaRevisioneSiTogliEUnaSola() {
        open(video = false)
        pick(R.string.cam_effects)
        pick(R.string.cam_gray)
        screen.press(R.string.document_take_photo)
        screen.press(R.string.cam_keep_plain)
        assertFalse(camera.getBoolean("keepPlainPhoto", true))
        // il pulsante porta il nome del filtro
        screen.press(R.string.cam_gray)
        screen.press(R.string.cam_none)
        screen.gone(screen.text(R.string.cam_keep_plain))
        screen.press(R.string.cam_use)
        val file = screen.wait("la foto") { phone.listFiles()?.singleOrNull() }
        SystemClock.sleep(1000)
        assertEquals(1, phone.listFiles()!!.size)
        val b = read(file)
        assertTrue("a colori", (0 until 400).any { i -> b.getPixel(i % 20 * b.width / 20, i / 20 * b.height / 20).let { p -> abs((p shr 16 and 255) - (p and 255)) > 20 } })
    }

    /** Le foto trovate, a due a due: ognuna deve essere la sua originale col filtro [mood]. */
    private fun pairs(count: Int, mood: Mood) {
        val files = screen.wait("$count foto") { phone.listFiles()?.filter { it.extension == "jpg" && it.length() > 0 }?.takeIf { it.size == count } }
        SystemClock.sleep(1500)
        assertEquals(count, phone.listFiles()!!.count { it.extension == "jpg" })
        val plain = files.filter { it.name.contains(screen.text(R.string.cam_plain_name, "").trim()) }
        assertEquals("${files.map { it.name }}", count / 2, plain.size)
        val filtered = (files - plain.toSet()).map(::read)
        for (p in plain) {
            val wanted = edited(read(p), mood, 1f)
            val best = filtered.minOf { apart(wanted, it).first }
            Log.i(TAG, "${p.name}: massimo $best")
            assertTrue("${p.name} $best", best <= 4)
        }
    }

    @Test fun laRafficaColFiltro() {
        open(video = false)
        pick(R.string.cam_effects)
        pick(R.string.photoedit_mood_noir)
        SystemClock.sleep(1500)
        val at = android.graphics.Rect().also(screen.find(R.string.document_take_photo)::getBoundsInScreen)
        screen.shell("input swipe ${at.centerX()} ${at.centerY()} ${at.centerX()} ${at.centerY()} 4000")
        val shots = screen.wait("la scelta") { model.camera.series.takeIf { it.size > 1 } }
        screen.press(screen.text(R.string.cam_burst_photo, 2, shots.size))
        SystemClock.sleep(3000)
        shot("raffica")
        screen.press(app.resources.getQuantityString(R.plurals.cam_burst_save, 2, 2))
        pairs(4, Mood.NOIR)
    }

    @Test fun loScattoMentreSiRegistra() {
        open(video = true)
        pick(R.string.cam_effects)
        pick(R.string.photoedit_mood_noir)
        screen.press(R.string.document_record)
        screen.find(R.string.audio_recording_stop)
        assumeTrue("questa combinazione non è ammessa", runCatching { screen.find(R.string.cam_snap_detail) }.isSuccess)
        SystemClock.sleep(2000)
        shot("registra")
        screen.press(R.string.cam_snap_detail)
        pairs(2, Mood.NOIR)
        screen.press(R.string.audio_recording_stop)
        screen.wait("la ripresa finita", 60) { model.camera.review }
    }

    @Test fun laRipresaRestaSenzaFiltro() {
        open(video = true)
        pick(R.string.cam_effects)
        screen.find(R.string.cam_gray)
        pick(R.string.photoedit_mood_noir)
        SystemClock.sleep(2500)
        shot("video-noir")
        screen.press(R.string.document_record)
        screen.find(R.string.audio_recording_stop)
        SystemClock.sleep(4000)
        screen.press(R.string.audio_recording_stop)
        val project = screen.wait("la ripresa finita", 60) { model.camera.review }
        val effect = project.clips.single().effects.single()
        assertEquals(EffectKind.GRADE, effect.kind)
        assertEquals(Mood.NOIR, (effect.grade.single().adjustment as Filter).mood)
        screen.find(R.string.cam_simple_video)
        // la prima immagine dell'anteprima, che nell'emulatore si fa aspettare: è in bianco e nero come si vedeva
        val still = screen.wait("l'anteprima della ripresa", 40) {
            screen.picture().takeIf { b -> (0 until 400).count { i -> (b.getPixel(b.width * (2 + i % 20) / 24, b.height * (4 + i / 20) / 48) and 255) > 60 } > 100 }
        }
        shot("video-revisione")
        assertTrue("l'anteprima è in bianco e nero", (0 until 400).all { i -> still.getPixel(still.width * (2 + i % 20) / 24, still.height * (4 + i / 20) / 48).let { p -> abs((p shr 16 and 255) - (p and 255)) <= 12 } })
        val frame = net.maxeo.casadoc.studio.Sources.frame(project.clips.single().file, 1_000_000, 320, 180)!!
        save(frame, "ripresa")
        assertTrue("il filmato è a colori", (0 until 400).any { i -> frame.getPixel(i % 20 * frame.width / 20, i / 20 * frame.height / 20).let { p -> abs((p shr 16 and 255) - (p and 255)) > 20 } })
    }

    /** Girando, uscendo e rientrando col filtro acceso la fotocamera torna, e chi misura i tempi non resta indietro. */
    @Test fun giraEsceERientra() {
        fun watching() = Thread.getAllStackTraces().keys.count { it.name == "filtro-tempi" }
        open(video = false)
        pick(R.string.cam_effects)
        pick(R.string.photoedit_mood_cinema)
        if (Build.VERSION.SDK_INT >= 33) screen.wait("lo shader") { true.takeIf { watching() == 1 } }
        for (side in listOf(ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_PORTRAIT)) {
            val activity = screen.activity!!
            screen.instrumentation.runOnMainSync { activity.requestedOrientation = side }
            SystemClock.sleep(2500)
            ready(false)
            shot("girato-$side")
        }
        screen.home()
        SystemClock.sleep(1500)
        screen.launch()
        ready(false)
        SystemClock.sleep(1500)
        shot("rientrato")
        if (Build.VERSION.SDK_INT >= 33) screen.wait("una misura sola") { true.takeIf { watching() == 1 } }
        screen.press(R.string.common_close)
        screen.wait("nessuna misura") { true.takeIf { watching() == 0 } }
    }

    /** Dove la scheda grafica non ce la fa si passa alla matrice da soli. */
    @SdkSuppress(minSdkVersion = 33)
    @Test fun seELentoRipiegaSullaMatrice() {
        open(video = false)
        LiveSpeed.limit = 0.0
        pick(R.string.cam_effects)
        pick(R.string.photoedit_mood_noir)
        screen.wait("il ripiego", 60) { true.takeIf { LiveSpeed.slow } }
        SystemClock.sleep(1500)
        shot("ripiego")
        assertTrue(Thread.getAllStackTraces().keys.none { it.name == "filtro-tempi" })
    }

    private companion object {
        const val TAG = "CameraFilterTest"
        const val W = 512
        const val H = 384
    }
}
