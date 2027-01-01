package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.EditorSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.library.createVideo
import net.maxeo.casadoc.studio.MontageExport
import net.maxeo.casadoc.studio.Sources
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** «Nascondi una zona» e «Tieni solo questa parte», che ha lo stesso spazio, dai pulsanti e dalle dita, sull'app vera. Le schermate restano in `files/studio-out`. */
@RunWith(AndroidJUnit4::class)
class ZonesTest : SmokeBase() {
    private val out = File(app.filesDir, "studio-out").apply { mkdirs() }
    private val projects = ArrayList<String>()
    private lateinit var model: AppViewModel

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    /** Un disco rosa in mezzo a un fondo verde, fermo: una ripresa di due secondi. */
    private val take = File(out, "zone-schermo.mp4").also { file ->
        if (file.isFile) return@also
        val b = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(Samples.GREEN) }
        Canvas(b).drawCircle(640f, 360f, 70f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Samples.PINK })
        val picture = File(out, "zone-schermo.png").also { p -> p.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        MontageExport(app, Sources(app), VideoProject("x", "zone-schermo", listOf(Clip("a", picture, 0, 2_000_000, still = true))), false, out).run(Progress())
    }

    private fun open(vararg zones: HiddenZone): EditorSession {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        val p = model.studio.projects.create(tag, listOf(Clip("uno", take, 310_000, 1_900_000, zones = zones.toList()))).also { projects += it.id }
        main { model.videoEditor.listOpen = true; model.studio.open = p.id }
        val s = screen.wait("l'editor video") { model.videoEditor.session?.takeIf { it.project.id == p.id } }
        main { s.clear(); s.selected = 0 }
        return s
    }

    private fun space() {
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.zones_title)
        screen.find(R.string.zones_before)
    }

    @After fun clean() {
        if (::model.isInitialized) {
            main { model.videoEditor.close(); model.videoEditor.listOpen = false }
            screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            projects.forEach(model.studio.projects::delete)
        }
    }

    private fun shot(name: String) = File(out, "schermata-$name.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }

    private fun send(action: Int, down: Long, points: List<Pair<Float, Float>>) {
        val names = Array(points.size) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        val places = Array(points.size) { i -> MotionEvent.PointerCoords().apply { x = points[i].first; y = points[i].second; pressure = 1f; size = 1f } }
        val e = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, points.size, names, places, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        check(screen.instrumentation.uiAutomation.injectInputEvent(e, true))
        e.recycle()
    }

    /** Un dito, o due, lungo [ways]. */
    private fun drag(vararg ways: List<Pair<Float, Float>>) {
        val down = SystemClock.uptimeMillis()
        send(MotionEvent.ACTION_DOWN, down, listOf(ways[0][0]))
        if (ways.size > 1) send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), down, ways.map { it[0] })
        for (i in 1 until ways[0].size) {
            SystemClock.sleep(16)
            send(MotionEvent.ACTION_MOVE, down, ways.map { it[i] })
        }
        if (ways.size > 1) send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), down, ways.map { it.last() })
        send(MotionEvent.ACTION_UP, down, listOf(ways[0].last()))
    }

    /** Il riquadro del video, dove si disegna. */
    private fun video(label: Int): Rect {
        fun all(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { all(n.getChild(it)) }
        // la stessa frase sta anche scritta sotto
        return screen.wait("il riquadro del video") { all(screen.instrumentation.uiAutomation.rootInActiveWindow).find { it.contentDescription?.toString() == screen.text(label) } }.let { Rect().also(it::getBoundsInScreen) }
    }

    /** Il video riempie il riquadro su cui si disegnano le zone: se no una zona finirebbe da un'altra parte. */
    private fun drawn(label: Int): Rect = screen.wait("il video grande quanto il riquadro delle zone", 60) {
        val r = video(label)
        val shot = screen.picture()
        fun green(x: Int, y: Int) = shot.getPixel(x, y).let { Color.green(it) - maxOf(Color.red(it), Color.blue(it)) > 60 }
        r.takeIf { green(r.left + 6, r.top + 6) && green(r.right - 6, r.top + 6) && green(r.left + 6, r.bottom - 6) && green(r.right - 6, r.bottom - 6) }
    }
    private fun line(r: Rect, a: Pair<Float, Float>, b: Pair<Float, Float>) = (0..12).map { i -> (r.left + r.width() * (a.first + (b.first - a.first) * i / 12)) to (r.top + r.height() * (a.second + (b.second - a.second) * i / 12)) }

    private fun EditorSession.zones() = project.clips[0].zones

    /** Solo coi pulsanti: si mette, si corregge due fotogrammi dopo, si annulla, si sceglie da quando a quando. */
    @Test fun coiPulsanti() {
        val s = open()
        screen.wait("il video", 60) { true.takeIf { screen.share(Samples.PINK) > 0 } }
        space()
        val frames = Sources.frames(take, 0, 2_000_000)
        screen.press(R.string.zones_rectangle)
        screen.press(R.string.zones_center)
        val z = screen.wait("la zona") { s.zones().singleOrNull() }
        assertEquals(310_000L to 1_900_000L, z.start to z.end)
        assertEquals(ZoneKind.COVER to ZoneShape.RECTANGLE, z.kind to z.shape)
        // il fotogramma che si vedeva: il primo, che nel file comincia prima del pezzo
        assertEquals(frames.last { it <= 310_000 }, z.keys.single().at)
        screen.wait("il disco coperto") { true.takeIf { screen.share(Samples.PINK) == 0f } }
        shot("zona")
        repeat(2) { screen.press(R.string.zones_after); SystemClock.sleep(400) }
        // di partenza si sposta tutta la zona, anche dove non si sta guardando; per seguire qualcosa lo si dice
        screen.press(R.string.pair_right)
        screen.wait("spostata tutta") { true.takeIf { s.zones().single().keys.single().let { it.at == z.keys[0].at && abs(it.x - z.keys[0].x - .01f) < 1e-4f } } }
        screen.press(R.string.document_undo)
        screen.wait("rimessa") { true.takeIf { s.zones().single() == z } }
        screen.press(R.string.zones_apply_here)
        screen.press(R.string.pair_right)
        val moved = screen.wait("la correzione") { s.zones().single().takeIf { it.keys.size == 2 } }
        assertEquals(frames[frames.indexOf(z.keys[0].at) + 2], moved.keys[1].at)
        assertEquals(z.keys[0].x + .01f, moved.keys[1].x, 1e-4f)
        screen.press(R.string.zones_before)
        SystemClock.sleep(400)
        screen.press(R.string.zones_turn_right)
        screen.wait("quella in mezzo") { true.takeIf { s.zones().single().keys.size == 3 } }
        assertEquals(frames[frames.indexOf(z.keys[0].at) + 1], s.zones().single().keys[1].at)
        screen.press(R.string.document_undo)
        screen.wait("annullata") { true.takeIf { s.zones().single() == moved } }
        screen.press(R.string.hide_pixels)
        screen.wait("pixelata") { true.takeIf { s.zones().single().kind == ZoneKind.PIXELS } }
        screen.wait("ancora coperto") { true.takeIf { screen.share(Samples.PINK) == 0f } }
        // il tratto comincia più in là: a ridosso dell'inizio varrebbe da subito
        repeat(3) { screen.press(R.string.zones_after); SystemClock.sleep(400) }
        screen.press(R.string.zones_from)
        screen.wait("il tratto") { true.takeIf { s.zones().single().start == frames[frames.indexOf(z.keys[0].at) + 4] } }
        screen.press(R.string.pair_whole)
        screen.wait("tutto il pezzo") { true.takeIf { s.zones().single().start <= 310_000 } }
        screen.press(R.string.pair_done)
        screen.find(R.string.studio_export)
        screen.wait("il montaggio salvato") { true.takeIf { s.saved && model.studio.projects.load(s.project.id)?.clips?.get(0)?.zones == s.zones() } }
        screen.wait("coperto anche nel montaggio") { true.takeIf { screen.share(Samples.GREEN) > .05f && screen.share(Samples.PINK) == 0f } }
    }

    /** Con le dita: si disegna, si sposta, si ingrandisce con due; ogni gesto è un passo da annullare. */
    @Test fun conLeDita() {
        val s = open()
        space()
        // il pannello cambia altezza, e il video si sposta con lui
        var r = drawn(R.string.zones_draw)
        drag(line(r, .4f to .35f, .6f to .65f))
        val z = screen.wait("l'ovale") { s.zones().singleOrNull() }
        assertEquals(ZoneShape.OVAL, z.shape)
        assertEquals(.5f, z.keys[0].x, .03f)
        assertEquals(.1f, z.points[0].x, .03f)
        screen.wait("il disco coperto") { true.takeIf { screen.share(Samples.PINK) == 0f } }
        r = drawn(R.string.zones_share_title)
        drag(line(r, .5f to .5f, .7f to .5f))
        screen.wait("spostata") { true.takeIf { s.zones().single().keys.single().x > .6f } }
        screen.wait("il disco si rivede") { true.takeIf { screen.share(Samples.PINK) > 0 } }
        screen.press(R.string.document_undo)
        screen.wait("un passo solo") { true.takeIf { s.zones().single() == z } }
        screen.wait("di nuovo coperto") { true.takeIf { screen.share(Samples.PINK) == 0f } }
        drag(line(r, .45f to .5f, .3f to .5f), line(r, .55f to .5f, .7f to .5f))
        screen.wait("ingrandita") { true.takeIf { s.zones().single().keys.single().scale > 2 } }
        // un'altra, a mano libera
        screen.press(R.string.common_add)
        screen.press(R.string.zones_free)
        r = drawn(R.string.zones_draw_free)
        val round = (0..40).map { i -> (2 * PI * i / 40).let { r.left + r.width() * (.8f + .08f * cos(it).toFloat()) to r.top + r.height() * (.25f + .12f * sin(it).toFloat()) } }
        drag(round)
        val free = screen.wait("la forma libera") { s.zones().getOrNull(1) }
        assertEquals(ZoneShape.FREE, free.shape)
        assertTrue(abs(free.keys[0].x - .8f) < .03f && abs(free.keys[0].y - .25f) < .03f)
        shot("due-zone")
        // toccando si torna sulla prima
        r = drawn(R.string.zones_share_title)
        drag(listOf(r.exactCenterX() to r.exactCenterY(), r.exactCenterX() to r.exactCenterY()))
        screen.press(R.string.zones_remove)
        screen.wait("tolta la prima") { true.takeIf { s.zones() == listOf(free) } }
    }

    private val covered = HiddenZone("z", 0, 2_000_000, ZoneKind.PIXELS, ZoneShape.OVAL, listOf(PairPoint(.08f, .14f)), listOf(ZoneKey(400_000, .5f, .5f), ZoneKey(1_400_000, .5f, .5f, 1.1f)))

    /** Prima di dare via il documento, e di esportare per altri programmi, si dice che le zone non ci sono. */
    @Test fun gliAvvisi() {
        val s = open(covered)
        screen.press(R.string.studio_export)
        screen.press(R.string.saveas_project)
        screen.press("Final Cut Pro")
        screen.reach(screen.text(R.string.zones_exchange))
        shot("altri-programmi")
        screen.press(R.string.videodoc_name)
        screen.reach(screen.text(R.string.zones_document))
        screen.back()
        val cover = { p: VideoProject, f: File -> f.outputStream().use { o -> Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLACK) }.compress(Bitmap.CompressFormat.JPEG, 90, o) }; assertFalse(p.clips.isEmpty()) }
        val ids = (1..2).map { app.library.createVideo(s.project, "$tag $it", null, false, Progress(), cover) }
        app.changed()
        main { model.videoEditor.close() }
        screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
        main { model.videoEditor.listOpen = false; model.shareAll(ids.toSet()) }
        screen.wait("la domanda") { model.sharingHidden }
    }

    /** Un passo nel pannello, che su uno schermo piccolo è solo in fondo. */
    private fun slide(down: Boolean) {
        val (w, h) = screen.picture().let { it.width.toFloat() to it.height.toFloat() }
        // più in basso può esserci la riga che simula la poca memoria
        val (from, to) = if (down) h * .88f to h * .8f else h * .8f to h * .88f
        drag((0..15).map { i -> w * .8f to from + (to - from) * minOf(i, 11) / 11 })
        SystemClock.sleep(300)
    }

    /** [wanted] si legge e si preme tutto: scorrendo ci si ferma appena spunta, e allora si scorre ancora un poco. */
    private fun whole(name: String, wanted: String) {
        var flaw: String? = null
        for (down in listOf(null, true, true, false, false, false, false)) {
            down?.let(::slide)
            if (down != null && screen.seen(wanted) == null) continue
            flaw = screen.flaw(screen.reach(wanted)) ?: return
        }
        error("$name «$wanted» $flaw")
    }

    /** [block] su telefono, tablet, e su uno schermo di 320 dp coi caratteri grandi. */
    private fun everywhere(block: (String) -> Unit) {
        val size = screen.shell("wm size").lines().firstOrNull { it.startsWith("Override") }?.substringAfter(": ")
        val density = screen.shell("wm density").lines().firstOrNull { it.startsWith("Override") }?.substringAfter(": ")
        try {
            for ((name, shape, dots, font) in listOf(listOf("telefono", "1080x2400", "420", "1.0"), listOf("tablet", "2560x1600", "320", "1.0"), listOf("tablet-in-piedi", "1600x2560", "320", "1.0"), listOf("piccolo-320dp", "720x1280", "360", "1.5"))) {
                screen.close()
                screen.shell("wm size $shape")
                screen.shell("wm density $dots")
                screen.shell("settings put system font_scale $font")
                SystemClock.sleep(1500)
                block(name)
                main { model.videoEditor.close() }
                screen.wait("l'editor chiuso") { true.takeIf { model.videoEditor.session == null } }
            }
        } finally {
            screen.shell("wm size ${size ?: "reset"}")
            screen.shell("wm density ${density ?: "reset"}")
            screen.shell("settings put system font_scale 1.0")
        }
    }

    /** Le schermate: ogni pulsante si raggiunge. */
    @Test fun schermate() = everywhere { name ->
        open(covered)
        space()
        drawn(R.string.zones_share_title)
        shot("$name-zona")
        for (id in listOf(R.string.zones_after, R.string.pair_left, R.string.zones_key_after, R.string.zones_from, R.string.zones_remove)) whole(name, screen.text(id))
        shot("$name-in-fondo")
        screen.press(R.string.common_add)
        screen.reach(screen.text(R.string.zones_center))
        shot("$name-disegna")
    }

    private fun keepSpace() {
        screen.press(R.string.video_clip_edit)
        screen.press(R.string.keep_title)
        screen.find(R.string.zones_before)
    }

    private val blue = Color.rgb(20, 60, 230)

    /** La ripresa col disco e poi una foto blu, che resta sotto quando la ripresa va sopra. */
    private fun openKeep(keep: Keep? = null, zones: List<HiddenZone> = emptyList()): EditorSession {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        val photo = File(out, "tieni-schermo.png").also { p -> p.outputStream().use { Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).apply { eraseColor(blue) }.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        val p = model.studio.projects.create(tag, listOf(Clip("uno", take, 310_000, 1_900_000, zones = zones, keep = keep), Clip("due", photo, 0, 3_000_000, still = true))).also { projects += it.id }
        main { model.videoEditor.listOpen = true; model.studio.open = p.id }
        val s = screen.wait("l'editor video") { model.videoEditor.session?.takeIf { it.project.id == p.id } }
        main { s.clear(); s.selected = 0 }
        return s
    }

    /** Scegliendo la parte da tenere il resto si vede scurito, fino agli angoli del riquadro: non nero, e non com'era. */
    private fun dimmed() = screen.wait("il resto scurito", 60) {
        val r = video(R.string.keep_title)
        val shot = screen.picture()
        true.takeIf { listOf(r.left + 6 to r.top + 6, r.right - 6 to r.top + 6, r.left + 6 to r.bottom - 6, r.right - 6 to r.bottom - 6).all { (x, y) -> shot.getPixel(x, y).let { Color.green(it) - maxOf(Color.red(it), Color.blue(it)) in 15..60 && Color.green(it) < 100 } } }
    }

    private fun EditorSession.keep() = project.clips.find { it.id == "uno" }?.keep

    /** «Tieni» solo coi pulsanti: si mette, si sfuma, si sposta, si annulla, si porta il pezzo sopra gli altri e si toglie. */
    @Test fun tieniCoiPulsanti() {
        val s = openKeep()
        screen.wait("il video", 60) { true.takeIf { screen.share(Samples.PINK) > 0 && screen.share(Samples.GREEN) > .05f } }
        val whole = screen.share(Samples.GREEN)
        keepSpace()
        screen.press(R.string.zones_center)
        val k = screen.wait("la forma") { s.keep() }
        assertEquals(ZoneShape.OVAL to Keep.SOFT, k.shape to k.soft)
        assertTrue(s.zones().isEmpty())
        dimmed()
        shot("tieni")
        screen.press(R.string.keep_softer)
        screen.wait("più sfumato") { true.takeIf { abs(s.keep()!!.soft - Keep.SOFT - .05f) < 1e-4f } }
        screen.press(R.string.document_undo)
        screen.wait("un passo solo") { true.takeIf { s.keep() == k } }
        screen.press(R.string.pair_right)
        screen.wait("spostata") { true.takeIf { abs(s.keep()!!.keys.single().x - k.keys.single().x - .01f) < 1e-4f } }
        screen.press(R.string.pair_done)
        screen.find(R.string.studio_export)
        screen.wait("fuori dalla forma niente verde") { true.takeIf { screen.share(Samples.PINK) > 0 && screen.share(Samples.GREEN) < whole * .6f } }
        shot("tieni-su-a")
        // annullando, l'editor toglie la selezione
        main { s.selected = 0 }
        keepSpace()
        screen.press(R.string.keep_lift)
        val over = screen.wait("il pezzo sopra") { s.project.overlays.singleOrNull() }
        assertEquals(PairLayout.SECOND, over.look.layout)
        assertTrue(over.keep != null && s.project.clips.single().id == "due")
        screen.wait("intorno il blu") { true.takeIf { screen.share(Samples.PINK) > 0 && screen.share(blue) > .02f } }
        shot("tieni-sopra")
        screen.wait("il montaggio salvato") { true.takeIf { s.saved && model.studio.projects.load(s.project.id)?.overlays?.singleOrNull()?.keep == over.keep } }
        keepSpace()
        assertEquals(null, screen.seen(screen.text(R.string.keep_lift)))
        screen.press(R.string.keep_remove)
        screen.wait("tolta") { true.takeIf { s.project.overlays.single().keep == null } }
    }

    /** Col dito si disegna e si sposta; una zona nascosta resta coperta anche mentre si sceglie che cosa tenere. */
    @Test fun tieniConLeDita() {
        val s = openKeep(zones = listOf(covered))
        keepSpace()
        val r = video(R.string.keep_draw)
        screen.wait("coperto", 60) { true.takeIf { screen.share(Samples.GREEN) > .05f && screen.share(Samples.PINK) == 0f } }
        drag(line(r, .3f to .2f, .7f to .8f))
        val k = screen.wait("la forma") { s.keep() }
        assertEquals(.5f, k.keys.single().x, .03f)
        assertEquals(.2f, k.points.single().x, .03f)
        drag(line(video(R.string.keep_title), .5f to .5f, .6f to .5f))
        screen.wait("spostata") { true.takeIf { s.keep()!!.keys.single().x > .55f } }
        SystemClock.sleep(1000)
        assertEquals(0f, screen.share(Samples.PINK))
        assertEquals(listOf(covered), s.zones())
        shot("tieni-zona")
    }

    /** Le schermate di «Tieni». */
    @Test fun tieniSchermate() = everywhere { name ->
        openKeep(Keep(ZoneShape.OVAL, listOf(PairPoint(.25f, .3f)), listOf(ZoneKey(400_000, .5f, .5f), ZoneKey(1_400_000, .5f, .5f, 1.1f)), .3f))
        screen.press(R.string.video_clip_edit)
        whole(name, screen.text(R.string.keep_title))
        shot("$name-modifica")
        screen.press(R.string.keep_title)
        screen.find(R.string.zones_before)
        dimmed()
        shot("$name-tieni")
        for (id in listOf(R.string.zones_after, R.string.keep_lift, R.string.keep_sharper, R.string.keep_softer, R.string.pair_left, R.string.zones_key_after, R.string.zones_redraw, R.string.keep_remove)) whole(name, screen.text(id))
        shot("$name-tieni-in-fondo")
    }
}
