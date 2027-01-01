package net.maxeo.casadoc.webedit

import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Environment
import androidx.test.ext.junit.runners.AndroidJUnit4
import net.maxeo.casadoc.RetouchTarget
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.format.text
import net.maxeo.casadoc.photoedit.PhotoCommands
import net.maxeo.casadoc.smoke.Samples
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.Pose
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/** Dagli editor del browser esce solo quello che il browser può raggiungere: non un file entrato in Cassaforte, tolto o nascosto, né quello che una zona copre. Solo sull'emulatore. */
@RunWith(AndroidJUnit4::class)
class BrowserReachTest : BrowserTest() {
    private fun quote(s: String) = Json.compact(JsonText(s))
    private fun color(b: ByteArray, x: Float = .5f, y: Float = .5f) = BitmapFactory.decodeByteArray(b, 0, b.size).let { it.getPixel((it.width * x).toInt(), (it.height * y).toInt()) }
    private fun green(c: Int) = Color.green(c) > Color.blue(c) + 40
    private fun bright(c: Int) = maxOf(Color.red(c), Color.green(c), Color.blue(c)) > 60
    private val closed by lazy { File(folder, ".privata").also { it.mkdirs() } }
    private fun File.into(to: File) = File(to, name).also { assertTrue(renameTo(it)) }
    private fun take(name: String) = Samples.video(File(folder, name))
    private fun montage(vararg clips: Clip) = app.montageDesk.projects.create("prova file", clips.toList()).id
    private fun Page.montage(project: String) = post("open", """{"project":"$project"}""")
    private fun Page.unfinished() = String(get("/api/edit/unfinished").second)
    private fun last(b: ByteArray) = Json.parse(String(b).trim().lines().last()) as JsonObject

    private fun Page.upload(name: String, data: ByteArray): Int {
        val r = send("/api/part", """{"at":${quote(list("phone").getValue("Prova editor"))},"name":${quote(name)},"size":${data.size},"how":"both"}""")
        val id = (Json.parse(String(r.second)) as JsonObject)["id"].text ?: error(String(r.second))
        val c = URL("$base/api/upload?id=$id&from=0").openConnection() as HttpURLConnection
        for ((k, v) in listOf("Cookie" to cookie, "Origin" to base, "Content-Type" to "application/octet-stream", "X-CasaDoc" to sign)) c.setRequestProperty(k, v)
        c.doOutput = true
        c.setFixedLengthStreamingMode(data.size)
        c.outputStream.use { it.write(data) }
        return c.responseCode
    }

    /** Comincia a modificare [f] dal telefono, con sopra [more], e la lascia a metà. */
    private fun half(f: File, more: File? = null): String {
        main { model.photoEditor.openAdding(RetouchTarget(f, model.itemOf(f), null, Environment.getExternalStorageDirectory()), emptyList()) }
        // di una lasciata prima il telefono chiede
        until("la foto sul telefono") { if (model.photoEditor.unfinished != null) model.photoEditor.discard(); model.photoEditor.session != null }
        if (more != null) {
            main { model.photoEditor.session!!.run(PhotoCommands.addPictures(PhotoCommands.FILES of listOf(android.net.Uri.fromFile(more).toString()))) }
            until("la foto sopra") { model.photoEditor.session!!.project.layers.size == 2 }
        } else main { model.photoEditor.session!!.let { s -> s.run(PhotoCommands.opacity(PhotoCommands.LAYER of s.project.layers.first().id, PhotoCommands.VALUE of .9f)) } }
        Thread.sleep(1_000)
        val id = main { model.photoEditor.session!!.id }
        main { model.photoEditor.aside() }
        until("messa da parte") { model.photoEditor.session == null }
        return id
    }

    // ---------------------------------------------------------------- le bozze

    /** Cancellata la foto, un altro file col suo nome non fa tornare la sua bozza; nemmeno quella di una foto che le stava sopra. */
    @Test fun aDeletedPhotoDoesNotComeBack() {
        val p = page()
        val blue = photo("prova blu.jpg", 900, 600, Samples.BLUE).readBytes()
        val f = photo("prova segreta.jpg", 900, 600)
        val draft = half(f)
        assertTrue(draft in p.unfinished())
        assertTrue(f.delete())
        assertFalse(draft in p.unfinished())
        assertEquals(200, p.upload(f.name, blue))
        assertFalse(draft in p.unfinished())
        assertEquals(404, p.send("/api/edit/open", """{"draft":"$draft"}""").first)
        val o = p.open(f.name)
        assertNull(o["unfinished"])
        assertFalse("si vede quella che c'è", green(middle(Stream(p, o["id"].text!!).still())))
        p.post("close", """{"id":"${o["id"].text}","discard":true}""")
        // sopra un'altra
        val over = photo("prova segreta sopra.jpg", 900, 600)
        val both = half(photo("prova base.jpg", 900, 600, Samples.BLUE), over)
        assertTrue(both in p.unfinished())
        assertTrue(over.delete())
        assertEquals(200, p.upload(over.name, blue))
        assertFalse(both in p.unfinished())
        assertEquals(404, p.send("/api/edit/open", """{"draft":"$both"}""").first)
        assertTrue("sul telefono c'è ancora", app.photoDesk.drafts.load(both) != null)
    }

    /** La bozza di una foto in una cartella nascosta dal browser non c'è, e lì dentro non si scrive. */
    @Test fun aHiddenFolderStaysClosed() {
        val f = photo("prova nascosta.jpg", 900, 600).into(closed)
        val draft = half(f)
        val p = page()
        assertEquals(404, p.get("/api/file", "at" to p.list("phone").getValue("Prova editor") + "/.privata/prova nascosta.jpg").first)
        assertFalse(p.unfinished(), "prova nascosta" in p.unfinished())
        assertEquals(404, p.send("/api/edit/open", """{"draft":"$draft"}""").first)
        assertEquals(listOf(f.name), closed.list()!!.toList())
    }

    /** Un file che il browser non raggiunge in un montaggio manca: niente immagine, né miniatura, né copia; il resto si vede. */
    @Test fun aMontageKeepsItsHiddenFiles() {
        val f = photo("prova nascosta.jpg", 1280, 720).into(closed)
        photo("prova vista.jpg", 1280, 720)
        val p = page()
        val o = p.montage(montage(Clip("a", f, 0, 2_000_000, still = true), Clip("b", File(folder, "prova vista.jpg"), 0, 2_000_000, still = true)))
        val id = o["id"].text!!
        val files = (o["files"] as JsonObject).fields.entries.associate { (code, about) -> (about as JsonObject)["name"].text!! to (code to about) }
        assertTrue(Json.compact(o), files.getValue(f.name).second.yes("missing") && !files.getValue("prova vista.jpg").second.yes("missing"))
        assertEquals(404, p.get("/api/edit/frame", "id" to id, "file" to files.getValue(f.name).first).first)
        assertEquals(200, p.get("/api/edit/frame", "id" to id, "file" to files.getValue("prova vista.jpg").first).first)
        val s = Stream(p, id)
        p.post("view", """{"id":"$id","at":1000000,"side":640}""")
        p.post("view", """{"id":"$id","at":3000000,"side":640}""")
        until("quella che si vede") { s.pictures.toList().any { it.about.number("at") == 3_000_000L } }
        Thread.sleep(1_000)
        assertTrue("quella nascosta no", s.pictures.toList().none { it.about.number("at") < 2_000_000L && green(middle(it)) })
        val frozen = p.send("/api/edit/do", """{"id":"$id","orders":[{"do":"freeze","at":1000000}]}""")
        assertEquals("nemmeno fermandola: ${String(frozen.second)}", 2, app.montageDesk.projects.load(o["project"].let { (it as JsonObject)["id"].text!! })!!.clips.size)
        val formats = Json.parse(String(p.get("/api/edit/formats", "id" to id).second)) as JsonObject
        assertTrue(formats.yes("missing"))
        for (format in listOf("XMEML", "MP4")) last(p.send("/api/edit/save", """{"id":"$id","format":"$format"}""").second).let { assertNotNull(Json.compact(it), it["error"]) }
        p.post("close", """{"id":"$id"}""")
        assertEquals("sul telefono è com'era", f, app.montageDesk.projects.list().first { it.name == "prova file" }.clips.first().file)
    }

    // ---------------------------------------------------------------- le zone nascoste

    private fun zone(x: Float, y: Float, w: Float = .2f, h: Float = .2f, start: Long = 0, end: Long = 3_000_000) =
        HiddenZone("z$x$y", start, end, ZoneKind.COVER, ZoneShape.RECTANGLE, listOf(PairPoint(w, h)), listOf(ZoneKey(start, x, y)))

    /** Le miniature coprono quello che copre il montaggio, al posto giusto anche in un pezzo girato; dove non si sa, niente miniatura. */
    @Test fun smallPicturesAreCovered() {
        val pic = photo("prova volto.jpg", 1280, 720)
        val turned = photo("prova girata.jpg", 1280, 720)
        val video = take("prova volto.mp4")
        val p = page()
        val o = p.montage(montage(Clip("a", pic, 0, 3_000_000, still = true, zones = listOf(zone(.5f, .5f))),
            // dritta, in alto a sinistra: nel file, prima di girarla di un quarto, è in basso a sinistra
            Clip("b", turned, 0, 3_000_000, still = true, pose = Pose(90), zones = listOf(zone(.2f, .2f))),
            Clip("c", video, 500_000, 1_500_000, zones = listOf(zone(.5f, .5f))), Clip("d", video, 1_500_000, 2_500_000)))
        val id = o["id"].text!!
        val code = (o["files"] as JsonObject).fields.entries.associate { (code, about) -> (about as JsonObject)["name"].text!! to code }
        fun frame(f: File, vararg q: Pair<String, String>) = p.get("/api/edit/frame", "id" to id, "file" to code.getValue(f.name), "side" to "320", *q)
        fun seen(what: String, b: ByteArray, x: Float, y: Float, wanted: Boolean) = color(b, x, y).let { assertEquals("$what ${Integer.toHexString(it)}", wanted, bright(it)) }
        frame(pic).second.let { seen("foto, il volto", it, .5f, .5f, false); seen("foto, il resto", it, .1f, .1f, true) }
        frame(turned).second.let { seen("girata, il volto", it, .2f, .8f, false); seen("girata, il resto", it, .2f, .2f, true); seen("girata, il resto", it, .8f, .8f, true); seen("girata, il resto", it, .8f, .2f, true) }
        frame(video, "at" to "1000000").second.let { seen("ripresa, il volto", it, .5f, .5f, false); seen("ripresa, il resto", it, .05f, .05f, true) }
        seen("al taglio, per tutti", frame(video, "at" to "1500000").second, .5f, .5f, false)
        seen("un pezzo senza zone", frame(video, "at" to "2200000", "piece" to "d").second, .5f, .5f, true)
        assertEquals("di nessun pezzo", 404, frame(video, "at" to "2900000").first)
        assertEquals("di un altro pezzo", 404, frame(video, "at" to "1000000", "piece" to "d").first)
        p.post("close", """{"id":"$id"}""")
    }

    // ---------------------------------------------------------------- i nomi

    /** Un nome che dal browser poi non si vedrebbe si rifiuta prima di scrivere. */
    @Test fun aNameThatHidesIsRefused() {
        val f = photo("prova nome.jpg", 300, 200)
        val p = page()
        val id = p.open(f.name)["id"].text!!
        val names = folder.list()!!.toSet()
        for (name in listOf("\u200B.prova", ".prova", "\u2060", "prova.casadocbackup")) {
            val r = last(p.send("/api/edit/save", """{"id":"$id","format":"PNG","name":${quote(name)}}""").second)
            assertNotNull("${name.map { it.code }}: ${Json.compact(r)}", r["error"])
        }
        assertEquals(names, folder.list()!!.toSet())
        p.post("close", """{"id":"$id","discard":true}""")
        // un montaggio dà il suo nome al file
        val m = p.montage(montage(Clip("a", f, 0, 1_000_000, still = true)))["id"].text!!
        p.act(m, """{"do":"rename","name":"\u200B.prova"}""")
        assertNotNull(last(p.send("/api/edit/save", """{"id":"$m","format":"MP4"}""").second)["error"])
        p.post("close", """{"id":"$m"}""")
    }
}
