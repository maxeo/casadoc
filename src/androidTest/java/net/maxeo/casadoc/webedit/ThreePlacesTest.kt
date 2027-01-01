package net.maxeo.casadoc.webedit

import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.AppViewModel
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonNumber
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.lock.LockScope
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.studio.VideoCommands
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.web.Guest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/** Un posto solo fra telefono, browser e schermo lontano: chi chiede il comando, chi lo passa, e che non si perda niente. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class ThreePlacesTest : BrowserTest() {
    private val guest = Guest(1, "Tablet di prova", "10.0.2.2", "t", "s", 0)
    private val screens get() = app.web.screens

    /** L'app intera aperta da un altro telefono, che guarda e risponde finché [answers]; dà il suo modello. */
    private fun screen(answers: Boolean = true): AppViewModel {
        screens.start(guest, 1080, 2200, 420, false)
        thread(isDaemon = true) {
            runCatching { screens.frames(guest, object : OutputStream() {
                override fun write(b: Int) = Unit
                override fun write(b: ByteArray) {
                    val n = (Json.parse(String(b, 8, ByteBuffer.wrap(b).getInt(0))) as JsonObject)["n"] as? JsonNumber ?: JsonNumber(0L)
                    if (answers) thread { runCatching { screens.input(guest, JsonObject("seen" to n)) } }
                }
            }) }
        }
        until("lo schermo") { screens.shown?.input?.windows()?.isNotEmpty() == true }
        return main { screens.shown!!.model }
    }

    /** [asker] chiede il comando dallo schermo lontano, e chi ce l'ha risponde con [answer]. */
    private fun take(asker: AppViewModel, from: String?, answer: () -> Unit) {
        until("la domanda da lontano") { asker.taking != null }
        assertEquals(from, main { asker.taking!!.browser })
        until("si vede là") { screens.shown!!.input.windows().size == 2 }
        main { asker.taking!!.go() }
        answer()
        until("la risposta è arrivata") { asker.taking == null }
    }

    /** Chi tiene il comando su questo telefono, o su quello lontano, risponde a [by]. */
    private fun reply(holder: AppViewModel, by: String?, yes: Boolean) {
        until("la domanda a chi ce l'ha") { holder.handAsk != null }
        if (by != null) assertEquals(by, main { holder.handAsk!!.browser })
        main { holder.handAsk!!.answer(yes) }
    }

    /** Telefono, schermo lontano e browser: il comando gira fra i tre, uno per volta, e i passi da annullare lo seguono. */
    @Test fun aPhotoPassesAmongThreePlaces() {
        val f = photo("prova tre posti.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        fun AppViewModel.shade(v: Float, live: Boolean = false) = main { photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of v), live) } }
        fun AppViewModel.shade() = main { photoEditor.session?.project?.layers?.first()?.opacity }
        fun AppViewModel.edit() = main { photoEditor.openAdding(target, emptyList()) }
        val p = page()
        val far = screen()
        model.edit()
        until("sul telefono") { model.photoEditor.session != null }
        model.shade(.5f)

        // da lontano la si chiede al telefono: prima no, poi sì
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", false) }
        assertEquals(.5f to null, model.shade() to far.shade())
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.photoEditor.session != null }
        assertEquals(null to .5f, model.shade() to far.shade())
        far.shade(.7f)

        // dal browser la si chiede a chi guarda da lontano
        val at = """{"at":${Json.compact(JsonText(p.at("prova tre posti.jpg")))}}"""
        assertEquals("Tablet di prova", (p.post("open", at)["held"] as JsonObject)["name"].text)
        var given: Boolean? = null
        val t = thread { given = p.post("claim", at).yes("given") }
        reply(far, null, true)
        t.join()
        assertEquals(true, given)
        assertNull(far.shade())
        val o = p.post("open", at)
        val id = o["id"].text!!
        p.act(id, """{"do":"opacity","layer":"${o.layer()}","value":0.3}""")
        val s = Stream(p, id)
        s.still()

        // e da lontano al browser
        far.edit()
        take(far, main { app.editors.browser("draft:${app.photoDesk.drafts.all().entries.single { it.value.first.title == "prova tre posti" }.key}")!!.browser }) {
            until("la domanda nel browser") { s.news.toList().any { "\"asks\"" in it } }
            val n = s.news.toList().firstNotNullOf { (Json.parse(it) as JsonObject)["asks"].text }
            p.post("answer", """{"id":"$id","asks":"$n","give":true}""")
        }
        until("di nuovo da lontano") { far.photoEditor.session != null }
        assertEquals(410, p.get("/api/edit/state", "id" to id).first)

        // il telefono se la riprende senza aspettare, anche a metà di un gesto
        far.shade(.2f, live = true)
        model.edit()
        until("la domanda sul telefono") { model.taking != null }
        assertEquals("Tablet di prova", main { model.taking!!.browser })
        main { model.taking!!.go() }
        until("di nuovo sul telefono") { model.photoEditor.session != null }
        assertNull(far.shade())
        for (was in listOf(.2f, .3f, .7f, .5f, 1f)) {
            assertEquals(was, model.shade())
            main { model.photoEditor.session!!.undo() }
        }
        main { model.photoEditor.close() }
    }

    /** Chi guarda da lontano chiude, o non si fa più sentire: non trattiene niente, e quello che ha fatto si ritrova. */
    @Test fun aScreenThatGoesKeepsNothing() {
        val f = photo("prova lontana.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        fun AppViewModel.shade(v: Float, live: Boolean = false) = main { photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of v), live) } }
        var far = screen()
        main { far.photoEditor.openAdding(target, emptyList()) }
        until("da lontano") { far.photoEditor.session != null }
        far.shade(.6f)
        far.shade(.4f, live = true)
        screens.stop(guest)
        assertNull(main { app.editors.browser("file:${f.path}") })
        main { model.photoEditor.openAdding(target, emptyList()) }
        until("la modifica a metà") { model.photoEditor.unfinished != null }
        main { model.photoEditor.resume() }
        until("sul telefono") { model.photoEditor.session != null }
        assertEquals(.4f, main { model.photoEditor.session!!.project.layers.first().opacity })
        // la prende uno che guarda e poi smette di rispondere
        far = screen(answers = false)
        main { far.photoEditor.openAdding(target, emptyList()) }
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.photoEditor.session != null }
        Thread.sleep(14_000)
        val p = page()
        val at = """{"at":${Json.compact(JsonText(p.at("prova lontana.jpg")))}}"""
        assertTrue("non risponde: passa da sé", p.post("claim", at).yes("given"))
        assertNull(main { far.photoEditor.session })
        val o = p.post("open", at)
        assertTrue("0.4" in Json.compact(o["project"]!!))
        p.post("close", """{"id":"${o["id"].text}","discard":true}""")
    }

    /** Anche un montaggio gira fra telefono, schermo lontano e browser. */
    @Test fun aMontagePassesAmongThreePlaces() {
        photo("prova uno.jpg", 1280, 720, Samples.GREEN)
        val video = app.montageDesk.projects.create("prova montaggio", listOf(Clip("a", File(folder, "prova uno.jpg"), 0, 3_000_000, still = true)))
        fun AppViewModel.edit() = main { videoEditor.listOpen = true; studio.open = video.id }
        fun AppViewModel.name(name: String) = main { videoEditor.session!!.run(VideoCommands.rename(VideoCommands.NAME of name)) }
        fun AppViewModel.name() = main { videoEditor.session?.project?.name }
        val p = page()
        val far = screen()
        model.edit()
        until("sul telefono") { model.videoEditor.session != null }
        model.name("prova telefono")
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", false) }
        assertEquals("prova telefono" to null, model.name() to far.name())
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.videoEditor.session != null }
        assertEquals(null to "prova telefono", model.name() to far.name())
        far.name("prova lontana")
        val what = """{"project":"${video.id}"}"""
        assertEquals("Tablet di prova", (p.post("open", what)["held"] as JsonObject)["name"].text)
        val t = thread { p.post("claim", what) }
        reply(far, null, true)
        t.join()
        val id = p.post("open", what)["id"].text!!
        p.act(id, """{"do":"rename","name":"prova browser"}""")
        // il browser non ascolta: da lontano la si prende subito
        far.edit()
        take(far, main { app.editors.browser("project:${video.id}")!!.browser }) {}
        until("di nuovo da lontano") { far.videoEditor.session != null }
        assertEquals("prova browser", far.name())
        // il telefono se lo riprende, coi passi di tutti
        model.edit()
        until("la domanda sul telefono") { model.taking != null }
        main { model.taking!!.go() }
        until("di nuovo sul telefono") { model.videoEditor.session != null }
        assertNull(far.name())
        for (was in listOf("prova browser", "prova lontana", "prova telefono", "prova montaggio")) {
            assertEquals(was, model.name())
            main { model.videoEditor.session!!.undo() }
        }
        // quello che si stava facendo da lontano resta anche se lo schermo si chiude
        far.edit()
        take(far, null) { reply(model, "Tablet di prova", true) }
        until("da lontano") { far.videoEditor.session != null }
        far.name("prova chiusa")
        screens.stop(guest)
        until("lasciato") { app.editors.browser("project:${video.id}") == null }
        assertEquals("prova chiusa", app.montageDesk.projects.load(video.id)!!.name)
        main { model.videoEditor.listOpen = false }
    }

    /** Il telefono sta usando cose di una cartella col lucchetto: da lontano non si prendono, e a lui non si chiede niente. */
    @Test fun whatIsLockedIsNotHandedOver() {
        val folder = app.library.createFolder("Chiusa", null)
        val closed = photo("prova chiusa.jpg", 600, 400)
        val id = app.library.createFile(closed, closed.name, folder)
        val inside = app.library.file(id)!!
        val f = photo("prova aperta.jpg", 900, 600)
        val target = RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory())
        val video = app.montageDesk.projects.create("prova chiusa", listOf(Clip("a", inside, 0, 3_000_000, still = true)))
        try {
            main { app.lock.choose(LockScope.FOLDERS, setOf(folder)); app.lock.unlock(); app.changed() }
            // mettere un blocco spegne «Dal computer», e quindi anche lo schermo
            Thread.sleep(1_500)
            val far = screen()
            main { model.photoEditor.openAdding(target, emptyList()) }
            until("sul telefono") { model.photoEditor.session != null }
            main { model.photoEditor.session!!.work }.let { app.photoDesk.taking(it, inside) }
            until("il livello") { model.photoEditor.session!!.info.added.isNotEmpty() }
            main { far.photoEditor.openAdding(target, emptyList()) }
            take(far, null) { }
            assertNull(main { model.handAsk })
            assertEquals(false to true, main { (far.photoEditor.session != null) to (model.photoEditor.session != null) })
            // né la bozza, quando il telefono la lascia
            main { model.photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of .5f)) }; model.photoEditor.aside() }
            main { far.photoEditor.openAdding(target, emptyList()) }
            until("la modifica a metà") { far.photoEditor.unfinished != null }
            main { far.photoEditor.resume() }
            Thread.sleep(2_000)
            assertNull(main { far.photoEditor.session })
            // e un montaggio non si apre nemmeno
            main { far.videoEditor.listOpen = true; far.studio.open = video.id }
            until("rifiutato") { far.studio.open == null }
            assertNull(main { far.videoEditor.session })
        } finally {
            main { app.lock.choose(LockScope.OFF, emptySet()) }
            app.library.deleteFolder(folder)
        }
    }
}
