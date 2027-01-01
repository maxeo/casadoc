package net.maxeo.casadoc.photoedit

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.commands.BadCommand
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.format.JsonText
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYER
import net.maxeo.casadoc.photoedit.PhotoCommands.LAYERS
import net.maxeo.casadoc.photoedit.PhotoCommands.ON
import net.maxeo.casadoc.photoedit.PhotoCommands.VALUE
import net.maxeo.casadoc.photoedit.PhotoCommands.WAY
import net.maxeo.casadoc.retouch.Affine
import net.maxeo.casadoc.retouch.Box
import net.maxeo.casadoc.vision.Dot
import net.maxeo.casadoc.webedit.BrowserCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhotoCommandsTest {
    @get:Rule val folder = TemporaryFolder()

    private class Host : PhotoHost {
        val said = ArrayList<UiText>()
        var kept = 0
        override fun keep(w: PhotoWork) { kept++ }
        override fun say(text: UiText) { said += text }
        override fun task(block: suspend () -> Unit): Job = CoroutineScope(Dispatchers.Unconfined).launch { try { block() } catch (e: FileProblem) { say(e.text) } }
        override suspend fun <T> waiting(label: UiText, block: () -> T): T = block()
        override fun <T> reading(name: String, use: (File, String) -> T): T = use(File(name), "foto")
        override fun bring(w: PhotoWork, file: File) = w.store.create(4, 4, IntArray(16) { -1 })
        override fun cut(w: PhotoWork, p: PhotoProject, layer: String, tap: CutTap, near: Boolean) = Edits.update(p, layer) { it.copy(name = "${tap.at.x}") }
    }

    private val host = Host()

    private fun work(vararg more: Layer): PhotoWork {
        val store = PixelStore(folder.newFolder())
        fun picture(id: String) = Layer(id, id, Picture(store.create(100, 50, IntArray(5000) { 0xff336699.toInt() })))
        return PhotoWork(host, "bozza", store, PhotoProject(100, 50, listOf(picture("a"), picture("b")) + more), DraftInfo("prova", PhotoPlace(null)))
    }

    private fun PhotoWork.finish(order: PhotoOrder) = runBlocking { run(order)?.join() }

    /** Com'è scritto il comando, letto come se venisse da fuori. */
    private fun again(o: PhotoOrder) = PhotoCommands.read(Json.parse(Json.compact(o.write())))

    @Test fun everyCommandIsWrittenAndReadBack() {
        val values = with(PhotoCommands) {
            listOf(
                LAYER of "a", LAYERS of listOf("a", "b"), OVER of "b", ON of true, NAME of "Cielo", TAG of 3, GROUP of "g", VALUE of .5f, BLEND of Blend.SCREEN, WAY of Affine.move(3.0, -4.5),
                ADJUSTMENT of Curves(all = listOf(Knot(0, 0), Knot(100, 140), Knot(255, 255))), ART of Words("Ciao\nmare", 12f), ANGLE of 3.5f, BOX of Box(1.0, 2.0, 30.0, 40.0), WIDTH of 200, HEIGHT of 100, ANCHOR of 4,
                AT of Spot(3.25, 4.0), FROM of Spot(-3.0, 8.0), LINE of listOf(Spot(1.0, 1.0), Spot(2.0, 3.0), Spot(9.5, 3.0)), RADIUS of 4f, HARDNESS of .6f, STRENGTH of .4f, JOINING of Joining.ADD, TOLERANCE of .3f, EVERYWHERE of false,
                OUTSIDE of true, MOVE of false, BRUSH of Brush.CLONE, REVEAL of true, COLOR of 0x0a7f3b, ERASING of false, KEEP of true, FILES of listOf("phone:0/a.jpg"), FILE of "docs:i/x", BY of -5,
            )
        }
        assertTrue(PhotoCommands.all.size > 50)
        for (c in PhotoCommands.all) {
            val order = c(*c.fields.map { f -> values.first { it.field.name == f.name } }.toTypedArray().also { all -> assertEquals(c.name, c.fields.size, all.size) }.map { if (it.field.name == "by") PhotoCommands.BY of (if (c.name == "feather") 5 else -5) else it }.toTypedArray())
            val written = order.write()
            assertEquals(c.name, c.fields.size + 1, written.fields.size)
            assertEquals(written, again(order).write())
            // senza quello che si può non dire
            c.fields.filter { it.optional }.fold(written) { o, f -> o.without(f.name) }.let { assertEquals(it, PhotoCommands.read(it).write()) }
            for (f in c.fields.filter { !it.optional }) assertEquals(f.name, assertThrows(c.name, BadCommand::class.java) { PhotoCommands.read(written.without(f.name)) }.field)
        }
    }

    @Test fun whatComesFromOutsideIsNotTrusted() {
        fun bad(field: String?, text: String) = assertEquals(text, field, assertThrows(text, BadCommand::class.java) { PhotoCommands.read(Json.parse(text)) }.field)
        bad(null, "[]")
        bad(null, """{"do":"format-disk"}""")
        bad(null, """{"layer":"a"}""")
        bad("path", """{"do":"mask-remove","layer":"a","path":"/etc/passwd"}""")
        for (v in listOf("2", "-0.1", "1e999", "\"1\"", "null", "true")) bad("value", """{"do":"opacity","layer":"a","value":$v}""")
        bad("layer", """{"do":"opacity","layer":7,"value":1}""")
        bad("layer", """{"do":"opacity","layer":"${"x".repeat(300)}","value":1}""")
        bad("name", """{"do":"rename","layer":"a","name":"   "}""")
        for (v in listOf("[1,0,0,1,0]", "[0,0,0,0,0,0]", "[1,0,1e9,0,1,0]", "[1,0,\"0\",0,1,0]", "[2,4,0,1,2,0]", "{}")) bad("way", """{"do":"move","layer":"a","way":$v}""")
        for (v in listOf("[1]", "[1,2,3]", "[]", "[1,\"2\"]")) bad("line", """{"do":"select-brush","line":$v,"radius":2,"hardness":1,"joining":"NEW"}""")
        bad("box", """{"do":"select-rectangle","box":[10,10,5,20],"joining":"NEW"}""")
        bad("joining", """{"do":"select-rectangle","box":[1,1,5,20],"joining":"XOR"}""")
        bad("blend", """{"do":"blend","layer":"a","blend":"HARD_MIX"}""")
        bad("tag", """{"do":"tag","layers":["a"],"tag":2.5}""")
        bad("layers", """{"do":"remove","layers":[]}""")
        bad("adjustment", """{"do":"adjust","layer":"a","adjustment":{"kind":"curves","curves":[[[0,0],[9,9],[5,5]],[[0,0],[255,255]],[[0,0],[255,255]],[[0,0],[255,255]]]}}""")
        bad("adjustment", """{"do":"adjust","layer":"a","adjustment":{"kind":"magic"}}""")
        bad("art", """{"do":"art","layer":"a","art":{"kind":"ink"}}""")
        bad("art", Json.compact(JsonObject("do" to JsonText("art"), "layer" to JsonText("a"), "art" to JsonObject("kind" to JsonText("words"), "text" to JsonText("x".repeat(2001))))))
        bad("width", """{"do":"resize","width":30001,"height":5}""")
        bad("color", """{"do":"backdrop-color","layer":"a","color":"red"}""")
    }

    @Test fun aGestureIsOneStep() {
        val w = work()
        val start = w.project
        for (v in listOf(.9f, .5f, .2f)) w.run(PhotoCommands.opacity(LAYER of "a", VALUE of v), live = true)
        assertEquals(.2f, w.project.find("a")!!.opacity)
        assertFalse(w.history.canUndo)
        w.settle()
        assertEquals(start, w.history.undo().now)
        // ogni movimento parte dall'inizio del gesto
        for (x in 1..3) w.run(PhotoCommands.move(LAYER of "b", WAY of Affine.move(x * 10.0, 0.0)), live = true)
        assertEquals(30.0, (w.project.find("b")!!.content as Picture).place.c, 0.0)
        w.cancel()
        assertEquals(0.0, (w.project.find("b")!!.content as Picture).place.c, 0.0)
        // lo stesso comando, senza dire che si muove ancora, finisce il gesto: non si somma
        w.run(PhotoCommands.move(LAYER of "b", WAY of Affine.move(10.0, 0.0)), live = true)
        w.run(PhotoCommands.move(LAYER of "b", WAY of Affine.move(20.0, 0.0)))
        assertEquals(20.0, (w.project.find("b")!!.content as Picture).place.c, 0.0)
        w.undo()
        w.undo()
        assertEquals(start, w.project)
        assertTrue(w.history.canRedo)
        // un comando che a metà gesto non si può mandare vale subito
        w.run(PhotoCommands.lock(LAYER of "a", ON of true), live = true)
        assertTrue(w.history.canUndo)
        assertTrue(w.info.changed && host.kept > 0)
    }

    @Test fun commandsRefuseWhatThePanelsDoNotOffer() {
        val hidden = Layer("h", "h", Picture(PixelRef("h.px", 5, 5)), visible = false)
        val light = Layer("l", "l", Adjust(Light()))
        val w = work(hidden, light)
        w.run(PhotoCommands.lock(LAYER of "a", ON of true))
        val before = w.project
        fun no(o: PhotoOrder) {
            assertThrows(o.command.name, FileProblem::class.java) { w.run(o) }
            assertEquals(o.command.name, before, w.project)
        }
        with(PhotoCommands) {
            val line = LINE of listOf(Spot(1.0, 1.0))
            fun brush(id: String) = brush(LAYER of id, BRUSH of Brush.DODGE, line, RADIUS of 3f, HARDNESS of 1f, STRENGTH of 1f)
            for (id in listOf("a", "h", "l", "nessuno")) no(brush(id))
            for (id in listOf("a", "h")) no(move(LAYER of id, WAY of Affine.move(1.0, 1.0)))
            for (id in listOf("a", "l", "nessuno")) no(erase(LAYER of id, OUTSIDE of false))
            no(separate(LAYER of "a", MOVE of true))
            no(group(LAYERS of listOf("a", "h")))
            no(merge(LAYERS of listOf("b", "h")))
            no(mergeDown(LAYER of "h"))
            no(resize(WIDTH of 30_000, HEIGHT of 30_000))
            no(draw(LAYER of null, OVER of null, line, RADIUS of 3f, HARDNESS of 1f, STRENGTH of 1f, COLOR of 0, ERASING of true))
            no(cutout(LAYER of "b", AT of Spot(5.0, 5.0), KEEP of false))
        }
        w.info = w.info.copy(origin = PhotoPlace(null, clip = ClipPlace("p", "c", FramePlace(0, null, net.maxeo.casadoc.video.Pose()))))
        for (o in listOf(PhotoCommands.turn(), PhotoCommands.mirror(), PhotoCommands.crop(PhotoCommands.ANGLE of 5f), PhotoCommands.resize(PhotoCommands.WIDTH of 5, PhotoCommands.HEIGHT of 5))) no(o)
        assertTrue(w.waiting.isEmpty())
    }

    @Test fun layersAreChosenWhereTheyLand() {
        val w = work()
        w.run(PhotoCommands.duplicate(LAYERS of listOf("a")))
        val copy = w.selected!!
        assertEquals(listOf("a", copy, "b"), w.project.layers.map { it.id })
        w.run(PhotoCommands.group(LAYERS of listOf("a", copy)))
        val group = w.selected!!
        assertEquals(listOf(group, "b"), w.project.layers.map { it.id })
        w.run(PhotoCommands.into(LAYER of "b", PhotoCommands.GROUP of group))
        assertEquals("b", w.selected)
        w.run(PhotoCommands.out(LAYER of "b"))
        w.run(PhotoCommands.ungroup(LAYER of group))
        assertEquals(listOf("a", copy, "b"), w.project.layers.map { it.id })
        w.run(PhotoCommands.remove(LAYERS of listOf("a", copy, "b")))
        assertEquals("non resta mai senza livelli", 3, w.project.layers.size)
        w.run(PhotoCommands.remove(LAYERS of listOf(copy)))
        assertEquals(listOf("a", "b"), w.project.layers.map { it.id })
        assertEquals(w.project.layers.map { it.id }, PhotoCommands.joined(w.project, "b")!!.map { it.id })
    }

    @Test fun workOnThePointsIsAStepLikeTheOthers() {
        val w = work()
        with(PhotoCommands) {
            w.finish(selectRectangle(BOX of Box(0.0, 0.0, 50.0, 50.0), JOINING of Joining.NEW))
            assertNotNull(w.project.selection)
            assertFalse("scegliere una zona non cambia l'immagine", w.info.changed)
            w.finish(erase(LAYER of "b", OUTSIDE of false))
            assertNull(w.project.selection)
            assertNotNull(w.project.find("b")!!.mask)
            w.finish(maskInvert(LAYER of "b"))
            w.finish(brush(LAYER of "a", BRUSH of Brush.ERASE, LINE of listOf(Spot(5.0, 5.0), Spot(40.0, 5.0)), RADIUS of 4f, HARDNESS of 1f, STRENGTH of 1f))
            val erased = (w.project.find("a")!!.content as Picture).pixels
            assertEquals(0, w.store.read(erased, 0, 20, 5, 1, 1)[0] ushr 24)
            w.finish(cutout(LAYER of "b", AT of Spot(50.0, 25.0), KEEP of true))
            assertEquals("${Dot(.5f, .5f).x}", w.project.find("b")!!.name)
            assertEquals("b", w.selected)
            w.finish(addPictures(FILES of listOf("uno", "due"), OVER of "a"))
        }
        assertEquals(listOf("a", "foto", "foto"), w.project.layers.take(3).map { it.name })
        val steps = generateSequence(w.history) { h -> h.undo().takeIf { h.canUndo } }.count() - 1
        assertEquals(6, steps)
        repeat(steps) { w.undo() }
        assertEquals(w.start, w.project)
        // i lavori di una sessione chiusa si buttano
        w.open = false
        w.finish(PhotoCommands.selectAll())
        assertNull(w.project.selection)
    }

    /** Un comando nuovo si aggiunge anche a quello che il browser sa fare, o si dice perché no. */
    @Test fun theBrowserKnowsEveryCommand() {
        assertEquals(PhotoCommands.all.map { it.name }.toSortedSet(), (BrowserCommands.photo + BrowserCommands.photoNot.keys).toSortedSet())
        assertTrue(BrowserCommands.photo.none { it in BrowserCommands.photoNot })
    }

    /** L'app non cambia un'immagine in nessun altro modo: chi aggiunge una modifica ne fa un comando. */
    @Test fun theAppChangesImagesOnlyWithCommands() {
        val app = File("src/main/java/net/maxeo/casadoc")
        val files = File(app, "ui/photoedit").listFiles()!!.toList() + listOf("PhotoEditor.kt", "PhotoHand.kt", "Cutouts.kt", "Improving.kt", "CollageMaking.kt", "CameraMaking.kt").map { File(app, it) }
        val found = files.flatMap { f -> f.readLines().filter { Regex("""(session|work|\bs)\??\.(step|live|turn|paint|draw|place|pick|sketch|merge|stack)\(""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }
        assertEquals("solo il passaggio della sessione", listOf("PhotoEditor.kt: fun step(next: PhotoProject) = work.step(next)"), found)
    }
}
