package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.R
import net.maxeo.casadoc.ReadySession
import net.maxeo.casadoc.Section
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** «Crea un video» come lo usa una persona: dalle foto scelte, l'anteprima, «Rifai», le scelte e l'editor. Con `-e shots nome` restano le schermate. */
@RunWith(AndroidJUnit4::class)
class ReadyTest : SmokeBase() {
    private lateinit var model: AppViewModel
    private val made = ArrayList<File>()
    private val before = app.library.list().map { it.id }.toSet()
    private var projects = emptySet<String>()

    private fun <T> main(block: () -> T): T {
        var r: Result<T>? = null
        screen.instrumentation.runOnMainSync { r = runCatching(block) }
        return r!!.getOrThrow()
    }

    private fun launch() {
        val activity = screen.launch()
        model = main { ViewModelProvider(activity)[AppViewModel::class.java] }
        projects = model.studio.projects.list().map { it.id }.toSet()
    }

    @After fun clean() {
        if (::model.isInitialized) {
            main { model.ready.close() }
            main { if (model.studio.open != null) model.videoEditor.close() }
            model.studio.projects.list().filter { it.id !in projects }.forEach { model.studio.projects.delete(it.id) }
        }
        app.library.list().filter { it.id !in before }.forEach {
            app.library.delete(it.id)
            app.library.deleteTrashed(it.id)
        }
        made.forEach { it.delete() }
    }

    private fun photos(): List<String> = listOf(
        Triple("a", 1200 to 900, 0xff6fb7e8.toInt()), Triple("b", 900 to 1200, 0xfff3a86b.toInt()), Triple("c", 1600 to 900, 0xff1f3a68.toInt()),
    ).mapIndexed { i, (n, size, sky) ->
        val name = "$tag-$n.jpg"
        val file = File(app.cacheDir, name).also(made::add)
        val (w, h) = size
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(b).apply {
            drawColor(sky)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.color = Color.HSVToColor(floatArrayOf(90f + i * 60, .6f, .5f))
            drawPath(Path().apply { moveTo(0f, h * .7f); quadTo(w * (.2f + .2f * i), h * .3f, w.toFloat(), h * .65f); lineTo(w.toFloat(), h.toFloat()); lineTo(0f, h.toFloat()); close() }, p)
            p.color = 0xfffff2a8.toInt()
            drawCircle(w * (.25f + .25f * i), h * .22f, minOf(w, h) * .1f, p)
            p.color = Color.WHITE
            p.textSize = minOf(w, h) * .2f
            drawText(n.uppercase(), w * .1f, h * .9f, p)
        }
        file.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        app.library.createFile(file, name, null)
        app.changed()
        app.library.list().single { it.id !in before && it.title.startsWith("$tag-$n") }.title
    }

    private fun shot(step: String) {
        val name = InstrumentationRegistry.getArguments().getString("shots") ?: return
        // le animazioni di fogli e menu, e il video che parte
        Thread.sleep(1500)
        val folder = File(app.getExternalFilesDir(null), "ready").apply { mkdirs() }
        File(folder, "$name-$step.png").outputStream().use { screen.picture().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun session(): ReadySession = screen.wait("il video pronto", 120) { model.ready.session.takeIf { it?.project != null } }

    @Test fun fromThePhotosToTheEditor() {
        val titles = photos()
        launch()
        go(Section.DOCUMENTS)
        screen.press(titles[0], long = true)
        if (app.library.list().size == titles.size) screen.press(R.string.common_select_all)
        else for (t in titles.drop(1)) screen.press(t)
        screen.press(R.string.common_more)
        screen.press(R.string.ready_title)
        val s = session()
        assertEquals(3, s.materials.size)
        screen.find(R.string.ready_again)
        shot("1-pronto")

        val first = s.project!!
        screen.press(R.string.ready_again)
        screen.wait("un'altra versione") { true.takeIf { s.project != first } }
        assertNotEquals(first.clips, s.project!!.clips)
        screen.press(screen.text(R.string.ready_seconds, 30))
        screen.wait("trenta secondi") { true.takeIf { s.project?.length == 30_000_000L } }
        screen.press(R.string.studio_shape_horizontal)
        screen.wait("coricato") { true.takeIf { s.project?.shape?.w == 16 } }
        screen.reach(screen.text(R.string.ready_order_date))
        shot("2-in-fondo")

        // l'attività rifatta, come cambiando il tema o girando: il video preparato resta
        val project = s.project!!
        val shown = checkNotNull(screen.activity)
        main { shown.recreate() }
        screen.find(R.string.ready_title)
        assertEquals(project, model.ready.session!!.project)

        screen.press(R.string.common_edit)
        val open = screen.wait("l'editor", 60) { model.studio.open }
        assertEquals(null, model.ready.session)
        screen.wait("il montaggio aperto", 60) { true.takeIf { model.videoEditor.session?.project?.id == open } }
        val saved = model.videoEditor.session!!.project
        assertEquals(project.clips, saved.clips)
        assertTrue(saved.media.all { it.isFile })
        shot("3-editor")
    }

    @Test fun theRowIsAlsoUnderNew() {
        launch()
        go(Section.DOCUMENTS)
        // coi documenti vuoti il pulsante è un altro
        screen.press(if (app.library.list().isEmpty()) R.string.library_new_document else R.string.library_new)
        screen.reach(screen.text(R.string.ready_title))
        shot("4-nuovo")
        screen.back()
    }
}
