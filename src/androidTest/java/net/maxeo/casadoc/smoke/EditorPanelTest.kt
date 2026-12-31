package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Environment
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.PhotoTool
import net.maxeo.casadoc.R
import net.maxeo.casadoc.RetouchTarget
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** L'editor di foto a livelli: il pannello che segue il dito, il livello vuoto e la matita. Le schermate restano in `files/panel-out`. */
@RunWith(AndroidJUnit4::class)
class EditorPanelTest : SmokeBase() {
    private lateinit var model: AppViewModel
    private val out = File(app.filesDir, "panel-out").apply { mkdirs() }

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    @After fun clean() {
        if (::model.isInitialized) main { model.photoEditor.close() }
    }

    private fun handle(raised: Boolean = true) = Rect().also { screen.find(if (raised) R.string.photoedit_panel_lower else R.string.photoedit_panel_raise).getBoundsInScreen(it) }
    private fun drag(from: Rect, to: Int) = screen.shell("input swipe ${from.centerX()} ${from.centerY()} ${from.centerX()} $to 1500")
    private fun shot(name: String) = File(out, "$name.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }

    @Test fun ilPannelloSegueIlDito() {
        val title = document("jpg") { f -> f.also { it.outputStream().use { o -> Bitmap.createBitmap(1200, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(Samples.GREEN) }.compress(Bitmap.CompressFormat.JPEG, 95, o) } } }
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        val file = app.library.file(app.library.list().first { it.title == title }.id)!!
        main { model.photoEditor.openAdding(RetouchTarget(file, model.itemOf(file), null, Environment.getExternalStorageDirectory()), emptyList()) }
        val s = screen.wait("l'editor", 60) { model.photoEditor.session }
        screen.press(R.string.photoedit_layers)
        screen.press(R.string.photoedit_add_empty)
        screen.wait("il livello vuoto") { true.takeIf { s.project.layers.size == 2 && s.selected == s.project.layers.last().id } }
        shot("livelli")

        // tenendo premuto se ne scelgono più di uno, si raggruppano e si torna indietro
        screen.press(screen.text(R.string.photoedit_layer_photo), long = true)
        screen.wait("la selezione") { true.takeIf { s.picked.size == 1 } }
        screen.press(R.string.common_select_all)
        screen.wait("tutti e due") { true.takeIf { s.picked.size == 2 } }
        shot("scelti")
        screen.press(R.string.photoedit_make_group)
        screen.wait("il gruppo") { true.takeIf { s.project.layers.size == 1 && s.project.layers[0].all.size == 3 && s.picked.isEmpty() } }
        main { s.undo() }
        assertEquals(2, s.project.layers.size)
        main { s.selected = s.project.layers.last().id }
        main { s.tool = PhotoTool.MOVE }
        screen.find(R.string.photoedit_panel_lower)
        screen.wait("l'immagine") { true.takeIf { screen.share(Samples.GREEN) > .03f } }

        // a metà strada, giù e poi un poco su: resta dove lo si lascia
        val first = handle()
        val low = first.centerY() + 250
        drag(first, low)
        val half = screen.wait("il pannello più basso") { handle().takeIf { kotlin.math.abs(it.centerY() - low) < 60 } }
        shot("a-meta")
        drag(half, half.centerY() - 120)
        screen.wait("il pannello un poco più alto") { true.takeIf { kotlin.math.abs(handle().centerY() - (half.centerY() - 120)) < 60 } }
        // fino in fondo si chiude, e un tocco lo riapre come prima
        drag(handle(), first.centerY() + 2000)
        handle(false)
        shot("chiuso")
        screen.press(R.string.photoedit_panel_raise)
        screen.wait("il pannello di prima") { true.takeIf { kotlin.math.abs(handle().centerY() - first.centerY()) < 60 } }
        assertTrue("l'immagine non c'è più", screen.share(Samples.GREEN) > .03f)

        // si disegna sul livello vuoto, senza farne un altro
        main { s.tool = PhotoTool.DRAW }
        screen.find(R.string.photoedit_panel_lower)
        val before = s.project.layers.last()
        screen.shell("input swipe 400 600 700 700 600")
        screen.wait("la pennellata") { true.takeIf { s.waiting.isEmpty() && s.project.layers.last() != before } }
        assertEquals(2, s.project.layers.size)
        shot("disegno")
        // con la foto scelta la matita comincia un livello suo
        val photo = s.project.layers.first()
        main { s.selected = photo.id }
        screen.shell("input swipe 400 700 700 600 600")
        screen.wait("il livello nuovo") { true.takeIf { s.waiting.isEmpty() && s.project.layers.size == 3 } }
        assertEquals(photo, s.project.layers.first())
    }
}
