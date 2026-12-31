package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.Paint
import android.graphics.Rect
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.HidingPhoto
import net.maxeo.casadoc.R
import net.maxeo.casadoc.hide.CoverStyle
import net.maxeo.casadoc.hide.DataKind
import net.maxeo.casadoc.ocr.OcrEngine
import net.maxeo.casadoc.ocr.OcrScript
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Nascondi i dati» con le dita: dal menu di una foto, scegliendo, annullando e girando lo schermo, fino alla copia. */
@RunWith(AndroidJUnit4::class)
class HideTest : SmokeBase() {
    private lateinit var model: AppViewModel

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun page(file: File) = file.also {
        val b = Bitmap.createBitmap(1600, 1200, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(Color.WHITE)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 70f }
            drawText("Buona giornata", 150f, 200f, p)
            drawText("333 1234567", 150f, 500f, p)
            drawText("mario.rossi@example.com", 150f, 800f, p)
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
    }

    private fun read(f: File): String = OcrEngine(app, listOf(OcrScript.LATIN)).use { ocr ->
        ocr.readings(ImageDecoder.decodeBitmap(ImageDecoder.createSource(f)) { d, _, _ -> d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE })!!.flatten().joinToString("\n") { l -> l.words.joinToString("") { it.text } }
    }

    private fun session(): HidingPhoto = screen.wait("la ricerca finita") { model.hiding.session?.takeIf { it.findings != null } }

    private fun start(): String {
        val title = document("jpg", ::page)
        screen.launch()
        screen.reach(title)
        screen.press(title)
        screen.press(R.string.common_more)
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        return title
    }

    @Test fun nascondeIDatiDiUnaFoto() {
        start()
        screen.press(R.string.hide_data)
        val s = session()
        assertEquals(2, s.found.size)
        screen.find(screen.text(R.string.hide_found, 2))
        // un dato si scopre toccandone il nome, e annullando torna coperto
        val phone = screen.text(R.string.hide_phone)
        screen.reach(phone)
        screen.press(phone)
        screen.wait("il telefono scoperto") { true.takeIf { main { s.zones.size } == 1 } }
        screen.press(R.string.document_undo)
        screen.wait("il telefono di nuovo coperto") { true.takeIf { main { s.zones.size } == 2 } }
        // un riquadro in più, toccando dove va
        fun view() = Rect().also(screen.find(screen.text(R.string.retouch_size, 1600, 1200))::getBoundsInScreen)
        val add = screen.text(R.string.hide_add)
        screen.reach(add)
        screen.press(add)
        screen.wait("pronto") { true.takeIf { main { s.adding } } }
        view().let { screen.shell("input tap ${it.centerX()} ${it.centerY()}") }
        screen.wait("il riquadro") { true.takeIf { main { s.now.drawn.size } == 1 } }
        screen.press(R.string.document_undo)
        screen.wait("il riquadro tolto, e i dati trovati ancora coperti") { true.takeIf { main { s.now.drawn.isEmpty() && s.zones.size == 2 } } }

        // col dito: trascinando si fa un riquadro, e nell'anteprima si vede coperto; un tocco su un dato lo scopre
        screen.reach(add)
        screen.press(add)
        screen.wait("pronto a disegnare") { true.takeIf { main { s.adding } } }
        val first = view()
        screen.shell("input swipe ${first.centerX()} ${first.centerY()} ${first.centerX() + 160} ${first.centerY() + 60} 600")
        val box = screen.wait("il riquadro col dito") { main { s.now.drawn.singleOrNull() } }.box
        // scelto il riquadro il pannello cresce e la foto si sposta: il posto si calcola ogni volta. Sta in mezzo, con un margine di 14 dp
        fun at(x: Double, y: Double): Pair<Int, Int> {
            val v = view()
            val margin = 28 * app.resources.displayMetrics.density
            val scale = minOf((v.width() - margin) / 1600, (v.height() - margin) / 1200)
            return (v.centerX() + (x - 800) * scale).toInt() to (v.centerY() + (y - 600) * scale).toInt()
        }
        screen.wait("il riquadro coperto") {
            val (x, y) = at((box.left + box.right) / 2, (box.top + box.bottom) / 2)
            true.takeIf { screen.picture().getPixel(x, y).let { Color.red(it) + Color.green(it) + Color.blue(it) } < 30 }
        }
        // partendo da dentro il riquadro si sposta, grande com'era, e annullando torna al suo posto
        at((box.left + box.right) / 2, (box.top + box.bottom) / 2).let { (x, y) -> screen.shell("input swipe $x $y ${x - 120} ${y + 50} 600") }
        val moved = screen.wait("il riquadro spostato") { main { s.now.drawn.singleOrNull()?.box?.takeIf { it != box } } }
        assertTrue("$box $moved", moved.left < box.left - 50 && moved.top > box.top + 20)
        assertEquals(box.width, moved.width, 0.01)
        assertEquals(box.height, moved.height, 0.01)
        screen.press(R.string.document_undo)
        screen.wait("il riquadro di nuovo dov'era") { true.takeIf { main { s.now.drawn.singleOrNull()?.box } == box } }
        // da fuori non se ne fa un altro: si sposta la foto, che se si vede tutta torna al suo posto
        at(100.0, 1100.0).let { (x, y) -> screen.shell("input swipe $x $y ${x + 150} ${y - 60} 600") }
        assertEquals(listOf(box), main { s.now.drawn.map { it.box } })
        val zone = main { s.found.first { it.kind == DataKind.PHONE }.zones[0] }
        at((zone.left + zone.right) / 2.0, (zone.top + zone.bottom) / 2.0).let { (x, y) -> screen.shell("input tap $x $y") }
        screen.wait("il telefono scoperto col dito") { true.takeIf { main { s.now.shown.size } == 1 } }
        repeat(2) { screen.press(R.string.document_undo) }
        screen.wait("com'era") { true.takeIf { main { s.now.drawn.isEmpty() && s.zones.size == 2 } } }

        // girando lo schermo le scelte restano
        main { s.step(s.now.copy(style = CoverStyle.PIXELS)) }
        try {
            screen.shell("settings put system accelerometer_rotation 0")
            screen.shell("settings put system user_rotation 1")
            screen.wait("lo schermo girato") { true.takeIf { screen.picture().let { it.width > it.height } } }
            screen.find(R.string.hide_data)
            assertTrue(main { model.hiding.session === s && s.zones.size == 2 && s.now.style == CoverStyle.PIXELS })
        } finally {
            screen.shell("settings put system user_rotation 0")
        }
        screen.wait("lo schermo dritto") { true.takeIf { screen.picture().let { it.width < it.height } } }

        val original = s.target!!.file
        val before = original.readBytes()
        screen.press(R.string.common_save)
        screen.find(R.string.retouch_save_title)
        screen.press(R.string.common_save)
        val copy = screen.wait("la copia") { app.library.list().firstOrNull { it.title.contains(tag) && it.title.contains(app.getString(R.string.hide_suffix)) } }
        screen.wait("la schermata chiusa") { true.takeIf { main { model.hiding.session == null && !model.hiding.saving } } }
        assertArrayEquals("l'originale è cambiato", before, original.readBytes())
        val text = read(app.library.file(copy.id)!!)
        assertTrue(text, "Buona" in text)
        for (t in listOf("333", "1234567", "4567", "mario", "rossi", "example", "@")) assertFalse("$t si legge ancora: $text", t in text)
    }

    /** Dal ritocco la foto arriva coi suoi cambiamenti: ritagliata, il riquadro sta nel posto giusto. */
    @Test fun dalRitoccoCoiCambiamenti() {
        start()
        screen.press(R.string.retouch_photo)
        val editing = screen.wait("il ritocco") { model.retouching.photo }
        main { editing.step(editing.now.copy(crop = net.maxeo.casadoc.retouch.Box(0.0, 300.0, 1600.0, 1200.0), quarters = 0)) }
        val hide = screen.text(R.string.hide_data)
        main { model.hiding.open(editing) }
        val s = session()
        screen.find(hide)
        assertEquals(1600 to 900, s.photo.width to s.photo.height)
        assertEquals(2, s.found.size)
        main { model.hiding.save() }
        val copy = screen.wait("la copia") { app.library.list().firstOrNull { it.title.contains(tag) && it.title.contains(app.getString(R.string.hide_suffix)) } }
        screen.wait("tutto chiuso") { true.takeIf { main { model.hiding.session == null && model.retouching.photo == null } } }
        assertFalse(read(app.library.file(copy.id)!!).let { "1234567" in it || "mario" in it })
        assertTrue("la copia di passaggio non resta", net.maxeo.casadoc.files.WorkFiles.folder("hide").listFiles().orEmpty().isEmpty())
    }
}
