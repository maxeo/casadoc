package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.CollageSession
import net.maxeo.casadoc.R
import net.maxeo.casadoc.Section
import net.maxeo.casadoc.vault.VaultShares
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Il collage come lo usa una persona: dal menu di più foto scelte, coi pulsanti, attraverso una ricreazione dell'attività, fino al file. Con `-e shots nome` restano le schermate. */
@RunWith(AndroidJUnit4::class)
class CollageTest : SmokeBase() {
    private lateinit var model: AppViewModel
    private val made = ArrayList<File>()
    private val before = app.library.list().map { it.id }.toSet()

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun launch() {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
    }

    @After fun clean() {
        screen.shell("settings put global always_finish_activities 0")
        app.library.list().filter { it.id !in before }.forEach {
            app.library.delete(it.id)
            app.library.deleteTrashed(it.id)
        }
        made.forEach { it.delete() }
    }

    /** Un paesaggio inventato. */
    private fun scene(file: File, w: Int, h: Int, sky: Int, land: Int): File {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(sky)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = 0xfffff2a8.toInt()
            drawCircle(w * .72f, h * .24f, minOf(w, h) * .1f, p)
            p.color = land
            drawPath(Path().apply { moveTo(0f, h * .7f); quadTo(w * .3f, h * .4f, w * .6f, h * .68f); quadTo(w * .8f, h * .82f, w.toFloat(), h * .6f); lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close() }, p)
            p.color = 0xffd8452e.toInt()
            drawRect(w * .2f, h * .68f, w * .34f, h * .84f, p)
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        return file
    }

    private fun photos(): List<String> = listOf(
        Triple("a", 1200 to 900, 0xff6fb7e8.toInt() to 0xff3f8f46.toInt()), Triple("b", 900 to 1200, 0xfff3a86b.toInt() to 0xff6d4a7c.toInt()),
        Triple("c", 1000 to 1000, 0xff1f3a68.toInt() to 0xff2c6e73.toInt()),
    ).map { (n, size, colors) ->
        val name = "$tag-$n.jpg"
        val file = scene(File(app.cacheDir, name).also(made::add), size.first, size.second, colors.first, colors.second)
        app.library.createFile(file, name, null)
        app.changed()
        app.library.list().single { it.id !in before && it.title.startsWith("$tag-$n") }.title
    }

    private fun shot(step: String) {
        val name = InstrumentationRegistry.getArguments().getString("shots") ?: return
        // le animazioni di fogli e menu
        Thread.sleep(700)
        val folder = File(app.getExternalFilesDir(null), "collage").apply { mkdirs() }
        File(folder, "$name-$step.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun session(): CollageSession = screen.wait("il collage", 90) { model.collage.session.takeIf { model.work == null } }.also { screen.find(R.string.collage_title) }

    private fun choose(titles: List<String>) {
        screen.press(titles[0], long = true)
        // quando ci sono solo queste si prendono con «Seleziona tutti»: a 320 dp coi caratteri grandi dell'elenco resta una riga
        if (app.library.list().size == titles.size) screen.press(R.string.common_select_all)
        else for (t in titles.drop(1)) screen.press(t)
        screen.press(R.string.common_more)
        screen.press(R.string.collage_title)
    }

    @Test fun fromTheMenuToANewPhoto() {
        val titles = photos()
        val originals = titles.map { t -> app.library.file(app.library.list().single { it.title == t }.id)!! }.map { it to it.readBytes() }
        launch()
        go(Section.DOCUMENTS)
        choose(titles.asReversed())
        var s = session()
        assertEquals(3, s.photos.size)
        shot("1-collage")

        screen.press(screen.text(R.string.collage_layout_of, 3, 4))
        assertEquals(2, s.look.layout)
        val label = screen.text(R.string.collage_photo_of, 1, 3, s.photos[0].name)
        screen.press(label)
        screen.wait("la foto scelta") { true.takeIf { s.selected == 0 } }
        screen.press(R.string.collage_bigger)
        screen.press(R.string.collage_left)
        assertTrue(s.look.framings[0].zoom > 1.1f)
        assertTrue(s.look.framings[0].x > 0f)
        shot("2-foto-scelta")
        screen.press(R.string.document_undo)
        assertEquals(0f, s.look.framings[0].x)
        screen.press(R.string.document_redo)
        assertTrue(s.look.framings[0].x > 0f)
        screen.press(screen.text(R.string.collage_portrait))
        screen.press(screen.text(R.string.collage_black))
        main { s.live(s.look.copy(corners = .5f, gap = .03f)); s.settle() }
        shot("3-scelte")
        screen.reach(screen.text(R.string.collage_edit))
        shot("4-in-fondo")

        val look = s.look
        // l'attività rifatta, come cambiando il tema o girando
        val shown = checkNotNull(screen.activity)
        main { shown.recreate() }
        screen.find(R.string.collage_title)
        assertEquals(look, model.collage.session!!.look)
        // e buttata via del tutto, come quando manca memoria: le scelte e le foto si ritrovano
        screen.shell("settings put global always_finish_activities 1")
        screen.home()
        screen.wait("l'attività chiusa") { true.takeIf { screen.activity == null } }
        Thread.sleep(1500)
        launch()
        screen.shell("settings put global always_finish_activities 0")
        s = session()
        assertEquals(look, s.look)
        assertEquals(3, s.photos.size)

        screen.press(R.string.common_save)
        val saved = screen.wait("il collage salvato", 90) { app.library.list().firstOrNull { it.id !in before && it.title.startsWith(screen.text(R.string.collage_title)) } }
        val file = app.library.file(saved.id)!!
        val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeFile(file.path, it) }
        assertEquals(3072 to 3840, size.outWidth to size.outHeight)
        InstrumentationRegistry.getArguments().getString("shots")?.let { file.copyTo(File(app.getExternalFilesDir(null), "collage/$it-salvato.jpg"), overwrite = true) }
        for ((f, bytes) in originals) assertArrayEquals(bytes, f.readBytes())
        screen.wait("il collage chiuso") { true.takeIf { model.collage.session == null } }
    }

    @Test fun itContinuesInThePhotoEditor() {
        val titles = photos()
        launch()
        go(Section.DOCUMENTS)
        choose(titles.asReversed())
        session()
        screen.press(screen.text(R.string.collage_edit))
        val editor = screen.wait("l'editor di foto", 90) { model.photoEditor.session }
        screen.find(R.string.photoedit_layers)
        assertNull(model.collage.session)
        assertEquals(4, editor.project.layers.size)
        assertTrue(editor.project.layers.drop(1).all { it.mask != null })
        screen.press(R.string.photoedit_layers)
        screen.wait("il collage disegnato", 90) { true.takeIf { editor.drawn } }
        shot("5-editor")
        main { model.photoEditor.close() }
    }

    @Test fun aPhotoThatDoesNotOpenIsNamedAndTheOthersStay() {
        val good = listOf("a", "b").map { scene(File(app.cacheDir, "$tag-$it.jpg").also(made::add), 600, 400, Color.CYAN, Color.GRAY) }
        val broken = File(app.cacheDir, "$tag-rotta.jpg").also { it.writeBytes(ByteArray(100) { 3 }); made += it }
        launch()
        main { model.collage.start(listOf(good[0], broken, good[1]).map(Uri::fromFile)) }
        val s = session()
        assertEquals(listOf(good[0].name, good[1].name), s.photos.map { it.name })
        screen.wait("l'avviso col nome") { true.takeIf { screen.contains("$tag-rotta.jpg") } }
        shot("6-una-rotta")
        screen.press(R.string.common_close)
        assertNull(model.collage.session)
    }

    @Test fun vaultPhotosStayInTheVault() {
        launch()
        val inside = Uri.parse("content://${app.packageName}.vault/x")
        assertTrue(VaultShares.isOurs(app, inside))
        main { model.collage.start(listOf(inside, inside)) }
        assertNull(model.collage.session)
    }

    @Test fun newOffersTheCollage() {
        photos()
        launch()
        go(Section.DOCUMENTS)
        screen.press(R.string.library_new_document)
        assertNotNull(screen.reach(screen.text(R.string.collage_title)))
        shot("7-nuovo")
        screen.back()
    }
}
