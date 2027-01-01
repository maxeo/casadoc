package net.maxeo.casadoc.studio

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.commands.BadCommand
import net.maxeo.casadoc.files.FileProblem
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.l10n.UiText
import net.maxeo.casadoc.photoedit.Curves
import net.maxeo.casadoc.photoedit.Knot
import net.maxeo.casadoc.photoedit.Light
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Graded
import net.maxeo.casadoc.video.HiddenZone
import net.maxeo.casadoc.video.Keep
import net.maxeo.casadoc.video.MadePhoto
import net.maxeo.casadoc.video.OverlayEdits
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairEdits
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairPoint
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SourceInfo
import net.maxeo.casadoc.video.TitleAlign
import net.maxeo.casadoc.video.TitleStyle
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoShape
import net.maxeo.casadoc.video.lookAt
import net.maxeo.casadoc.video.ZoneKey
import net.maxeo.casadoc.video.ZoneKind
import net.maxeo.casadoc.video.ZoneShape
import net.maxeo.casadoc.webedit.BrowserCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoCommandsTest {
    private companion object {
        const val S = 1_000_000L
    }

    private class Host : MontageHost {
        val said = ArrayList<UiText>()
        val saved = ArrayList<VideoProject>()
        val lengths = HashMap<File, Long>()
        var recorded = 0
        override var copied: Copied? = null
        override val media = object : MontageMedia {
            override fun known(file: File) = lengths[file]
            override fun length(file: File) = lengths[file] ?: (10 * S).also { lengths[file] = it }
            override fun info(file: File) = if ("rotto" in file.name) null else SourceInfo(1920, 1080, 0, 1, false, "muto" !in file.name)
            override fun light(file: File, still: Boolean, start: Long, end: Long, effects: List<Effect>) = Light(light = .2f)
            override fun freeze(p: VideoProject, at: Long) = Frozen(File("fermo.jpg"), null, 0, null, null)
            override fun unused(files: List<File>) = Unit
        }

        override fun save(w: MontageWork, p: VideoProject) { saved += p }
        override fun say(text: UiText) { said += text }
        override fun task(block: suspend () -> Unit): Job = CoroutineScope(Dispatchers.Unconfined).launch { try { block() } catch (e: FileProblem) { say(e.text) } }
        override suspend fun <T> waiting(label: UiText, block: () -> T): T = block()
        override fun file(name: String) = File(name)
        override fun record() { recorded++ }
    }

    private val host = Host()
    private val video = File("a.mp4")
    private val music = Sound("m", File("m.mp3"), 0, 0, 8 * S)
    private val start = VideoProject("p", "Prova", listOf(Clip("a", video, 0, 5 * S), Clip("b", File("b.mp4"), S, 6 * S), Clip("c", File("c.jpg"), 0, 3 * S, still = true)), sounds = listOf(music))
    private fun work(p: VideoProject = start) = MontageWork(host, p, false)
    private fun MontageWork.finish(o: VideoOrder) = runBlocking { run(o)?.join() }
    private fun again(o: VideoOrder) = VideoCommands.read(Json.parse(Json.compact(o.write())))

    private val zone = HiddenZone("z", 0, 5 * S, ZoneKind.COVER, ZoneShape.OVAL, listOf(PairPoint(.1f, .2f)), listOf(ZoneKey(0, .5f, .5f), ZoneKey(S, .6f, .5f, 1.5f, 20f)))

    @Test fun everyCommandIsWrittenAndReadBack() {
        val values = with(VideoCommands) {
            listOf(
                NAME of "Gita", SHAPE of VideoShape.SQUARE, ON of true, PIECE of "a", SOUND of "m", AT of 5, FROM of 1, TO of S, TRACK of 2, TIME of -4L, END of true, SPEED of 1.5f, TRANSITION of TransitionKind.WIPE, LENGTH of S,
                FADE_IN of S, FADE_OUT of 0, GAIN of -3f, MUTED of true, CLEAN of false, VOICE of true, DUCK of false, OVER of "o", LOOK of PairLook(x = .3f, tilt = 12f, feather = .5f), WAS of PairLook(), LAYOUT of PairLayout.HALVES,
                FRAME of PairShape.entries.last(), BORDER of PairBorder.entries.last(), SECOND of true, ZONES of listOf(zone), KEEP of Keep.of(zone, .2f), PATCH of "x", BY of -100_000L, TITLE of "t", TEXT of "Ciao\nmare",
                STYLE of TitleStyle(1.4f, 0xff0000, align = TitleAlign.LEFT), X of .2f, Y of .7f, FILES of listOf("phone:0/a.mp4"), FILE of "phone:0/b", MISSING of "abc", INSTEAD of "v",
                EFFECT of Effect(EffectKind.GRADE, 0, 0, .5f, grade = listOf(Graded(Light(light = .3f)), Graded(Curves(all = listOf(Knot(0, 0), Knot(100, 140), Knot(255, 255))), .4f))),
            )
        }
        val byName = values.associateBy { it.field.name }
        assertTrue(VideoCommands.all.size > 50)
        for (c in VideoCommands.all) {
            val written = c(*c.fields.map { f -> if (f === VideoCommands.KIND) VideoCommands.KIND of EffectKind.KEY else checkNotNull(byName[f.name]) { "${c.name}: ${f.name}" } }.toTypedArray()).write()
            assertEquals(c.name, c.fields.size + 1, written.fields.size)
            assertEquals(written, VideoCommands.read(Json.parse(Json.compact(written))).write())
            c.fields.filter { it.optional }.fold(written) { o, f -> o.without(f.name) }.let { assertEquals(it, VideoCommands.read(it).write()) }
            for (f in c.fields.filter { !it.optional }) assertEquals(f.name, assertThrows(c.name, BadCommand::class.java) { VideoCommands.read(written.without(f.name)) }.field)
        }
        assertEquals(listOf(zone), again(VideoCommands.zones(VideoCommands.PIECE of "a", VideoCommands.SECOND of false, VideoCommands.ZONES of listOf(zone))).values[VideoCommands.ZONES])
    }

    @Test fun whatComesFromOutsideIsNotTrusted() {
        fun bad(field: String?, text: String) = assertEquals(text, field, assertThrows(text, BadCommand::class.java) { VideoCommands.read(Json.parse(text)) }.field)
        bad(null, """{"do":"export"}""")
        for (v in listOf("-1", "1.5", "\"3\"", "1e30", "null")) bad("at", """{"do":"split","at":$v}""")
        bad("speed", """{"do":"speed","piece":"a","speed":9}""")
        bad("gain", """{"do":"sound","from":0,"to":5,"gain":40}""")
        bad("fadeIn", """{"do":"ends","fadeIn":999999999}""")
        bad("effect", """{"do":"effect","from":0,"to":5,"effect":{"kind":"magic"}}""")
        bad("effect", """{"do":"remove-effect","from":0,"to":5,"effect":"MAGIC"}""")
        bad("zones", """{"do":"zones","piece":"a","second":false,"zones":[{"id":"z"}]}""")
        bad("zones", """{"do":"zones","piece":"a","second":false,"zones":{}}""")
        bad("keep", """{"do":"keep","piece":"a","second":false,"keep":{"shape":"OVAL","points":[0,0],"keys":[],"soft":3}}""")
        bad("text", """{"do":"add-text","at":0,"text":"  "}""")
        bad("path", """{"do":"remove-captions","path":"/data"}""")
        bad("x", """{"do":"text","title":"t","x":3}""")
    }

    @Test fun aGestureIsOneStep() {
        val w = work()
        with(VideoCommands) {
            for (t in listOf(4 * S, 2 * S, 3 * S)) w.run(trim(PIECE of "a", END of true, TIME of t), live = true)
            assertEquals(3 * S, w.project.clips[0].length)
            assertTrue(w.moving && !w.history.canUndo && host.saved.isEmpty())
            // lo stesso comando, senza dire che si muove ancora, lo finisce
            w.run(trim(PIECE of "a", END of true, TIME of 4 * S))
            assertFalse(w.moving)
            assertEquals(Edits.trim(start, 0, true, 4 * S, 5 * S), w.project)
            w.undo()
            assertEquals(start, w.project)
            assertFalse(w.history.canUndo)
            w.redo()
            w.run(trimSound(SOUND of "m", END of true, TIME of 2 * S), live = true)
            w.cancel()
            assertEquals(8 * S, w.project.sounds[0].length)
            // finché non si sa quanto dura il file si può solo accorciare
            w.run(trim(PIECE of "a", END of true, TIME of 9 * S))
            assertEquals(4 * S, w.project.clips[0].length)
            host.lengths[video] = 7 * S
            w.run(trim(PIECE of "a", END of true, TIME of 9 * S))
            assertEquals(7 * S, w.project.clips[0].length)
        }
        assertEquals(w.project, host.saved.last())
    }

    /** La fine di uno spostamento non si somma a quello che si è già visto. */
    @Test fun aLookMovesFromWhereTheGestureBegan() {
        val pair = start.copy(clips = listOf(Clip("a", video, 0, 5 * S, second = SecondView(File("s.mp4"), 0))))
        val w = work(pair)
        val was = PairLook()
        fun to(x: Float) = with(VideoCommands) { look(PIECE of "a", WAS of was, LOOK of was.copy(x = x)) }
        for (x in listOf(.7f, .6f)) w.run(to(x), live = true)
        w.run(to(.5f))
        assertEquals(PairEdits.shift(pair.clips[0].second!!, was, was.copy(x = .5f)), w.project.clips[0].second)
        assertEquals(pair, w.history.undo().now)
        with(VideoCommands) {
            w.run(layout(PIECE of "a", WAS of was, LAYOUT of PairLayout.HALVES))
            w.run(swap(PIECE of "a"))
            assertTrue(w.project.clips[0].second!!.lookAt(S).let { it.layout == PairLayout.HALVES && it.swapped })
            host.lengths[File("s.mp4")] = 5 * S
            w.run(separate(PIECE of "a"))
        }
        assertEquals(2, w.project.clips.size)
    }

    /** «Da qui in poi» divide il pezzo e cambia la seconda parte: un passo solo, anche trascinando. */
    @Test fun aLookFromHereOnSplitsThePiece() {
        val pair = start.copy(clips = listOf(Clip("a", video, 0, 5 * S, second = SecondView(File("s.mp4"), 0))))
        with(VideoCommands) {
            val w = work(pair)
            w.run(frame(PIECE of "a", PLACE of 2 * S, FRAME of PairShape.CIRCLE))
            assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), w.project.clips.map { it.second!!.look.shape })
            assertEquals(listOf(0L, 2 * S), w.project.clips.map { it.start })
            w.undo()
            assertEquals(pair, w.project)
            val was = PairLook()
            for (x in listOf(.7f, .6f)) w.run(look(PIECE of "a", PLACE of 2 * S, WAS of was, LOOK of was.copy(x = x)), live = true)
            w.run(look(PIECE of "a", PLACE of 2 * S, WAS of was, LOOK of was.copy(x = .5f)))
            assertEquals(listOf(was.x, .5f), w.project.clips.map { it.second!!.look.x })
            assertEquals(pair, w.history.undo().now)
            // all'inizio non c'è niente da dividere
            val one = work(pair)
            assertThrows(FileProblem::class.java) { one.run(border(PIECE of "a", PLACE of 0, BORDER of PairBorder.NONE)) }
            assertEquals(pair, one.project)
            one.run(splitLooks(PIECE of "a"))
            assertFalse(one.history.canUndo)
        }
    }

    @Test fun commandsRefuseWhatTheEditorDoesNotOffer() {
        val w = work()
        fun no(o: VideoOrder) {
            assertThrows(o.command.name, FileProblem::class.java) { w.run(o) }
            assertEquals(o.command.name, start, w.project)
        }
        with(VideoCommands) {
            no(split(AT of 0))
            no(split(PIECE of "a", AT of 7 * S))
            no(delete(FROM of 0, TO of start.length))
            no(splitSound(SOUND of "m", AT of 0))
            no(separate(PIECE of "a"))
            no(relink(MISSING of "nessuno", FILE of "x"))
            no(moveSound(SOUND of "m", TRACK of 0))
            // quello che non c'è più non cambia niente
            for (o in listOf(remove(PIECE of "x"), turn(PIECE of "x"), trim(PIECE of "x", END of true, TIME of 0), text(TITLE of "x", X of .5f), paste(AT of 0), lookOf("x"))) w.run(o)
            assertEquals(start, w.project)
            val one = work(start.copy(clips = start.clips.take(1)))
            assertThrows(FileProblem::class.java) { one.run(move(PIECE of "a", TRACK of 1)) }
        }
        assertFalse(w.history.canUndo)
    }

    private fun lookOf(id: String) = with(VideoCommands) { look(PIECE of id, WAS of PairLook(), LOOK of PairLook(x = .1f)) }

    @Test fun aCommandDoesWhatTheEditorDid() {
        val w = work()
        with(VideoCommands) {
            w.run(split(AT of 2 * S))
            assertEquals(4, w.project.clips.size)
            w.run(copy(FROM of 0, TO of 2 * S))
            w.run(paste(AT of w.project.length))
            assertEquals(5, w.project.clips.size)
            assertNull(host.copied)
            w.run(move(PIECE of "b", TRACK of 1))
            assertEquals("b", w.project.overlays.single().id)
            w.run(effect(OVER of "b", FROM of 0, TO of w.project.length, EFFECT of Effect(EffectKind.BLUR, 0, 0, .3f)))
            assertNotNull(OverlayEdits.find(w.project, "b")!!.effects.singleOrNull { it.kind == EffectKind.BLUR })
            w.run(addEffect(FROM of 0, TO of S, EFFECT of Effect(EffectKind.SEPIA, 0, 0)))
            w.run(addEffect(FROM of 0, TO of S, EFFECT of Effect(EffectKind.GRAY, 0, 0)))
            assertEquals(listOf(EffectKind.GRAY), Edits.effectRuns(w.project).map { it.kind })
            w.run(sound(FROM of 0, TO of S, MUTED of true, GAIN of 3f))
            assertTrue(w.project.clips[0].sound.let { it.muted && it.gain == 3f && !it.clean })
            w.run(music(SOUND of "m", FADE_OUT of S, DUCK of false))
            assertTrue(w.project.sounds[0].let { it.fadeOut == S && !it.duck && it.fadeIn == 0L })
            w.run(addText(TEXT of " Ciao ", AT of S, STYLE of TitleStyle(2f)))
            val t = w.project.titles.single()
            assertEquals("Ciao" to 2f, t.text to t.style!!.size)
            w.run(text(TITLE of t.id, X of .2f, STYLE of TitleStyle()))
            assertTrue(w.project.titles.single().let { it.x == .2f && it.style == null && it.text == "Ciao" })
            w.run(showTrack(TRACK of 0, ON of false))
            w.run(hearTrack(TRACK of 1, ON of false))
            assertTrue(w.project.hiddenFirst && 1 in w.project.mutedTracks)
            w.run(zones(PIECE of "b", SECOND of false, ZONES of listOf(zone)))
            assertEquals(1, w.project.overlays[0].zones.size)
            w.run(ends(FADE_IN of S))
            w.run(shape(SHAPE of VideoShape.SQUARE))
            assertTrue(w.project.fadeIn == S && w.project.shape == VideoShape.SQUARE)
            w.run(record())
        }
        assertEquals(1, host.recorded)
        repeat(100) { w.undo() }
        assertEquals(start, w.project)
    }

    @Test fun workOnFilesIsAStepLikeTheOthers() {
        val w = work()
        with(VideoCommands) {
            w.finish(add(FILES of listOf("d.mp4", "e.jpg")))
            assertEquals(5, w.project.clips.size)
            w.finish(add(FILES of listOf("rotto.mp4")))
            assertEquals(5, w.project.clips.size)
            w.finish(addSound(FILE of "muto.mp4", AT of 0))
            assertEquals(1, w.project.sounds.size)
            assertEquals(2, host.said.size)
            w.finish(addSound(FILE of "n.mp3", AT of S))
            assertEquals(S, w.project.sounds[1].at)
            w.finish(freeze(AT of 2 * S))
            assertEquals("fermo.jpg", w.project.clips[1].file.name)
            w.finish(improve(PIECE of "a"))
            assertEquals(EffectKind.GRADE, w.project.clips[0].effects.single().kind)
            assertThrows(FileProblem::class.java) { w.run(improve(PIECE of "a")) }
            w.finish(relink(MISSING of tag(File("b.mp4")), FILE of "nuovo.mp4"))
            assertTrue(w.project.files.none { it.name == "b.mp4" })
        }
        // due file sono due passi
        assertEquals(1 + 6, generateSequence(w.history) { h -> h.undo().takeIf { h.canUndo } }.count())
        // un lavoro finito dopo la chiusura si butta
        val last = w.project
        w.open = false
        w.finish(VideoCommands.add(VideoCommands.FILES of listOf("f.mp4")))
        assertEquals(last, w.project)
    }

    @Test fun theOriginalPhotoComesBackOnlyIfItIsThere() {
        val here = File.createTempFile("foto", ".jpg")
        val p = start.copy(clips = start.clips.map { if (it.still) it.copy(made = MadePhoto(here, File("livelli"))) else it })
        val w = work(p)
        w.finish(VideoCommands.photoOriginal(VideoCommands.PIECE of "c"))
        assertEquals(here, w.project.clips[2].file)
        w.undo()
        here.delete()
        w.finish(VideoCommands.photoOriginal(VideoCommands.PIECE of "c"))
        assertEquals(p, w.project)
        assertEquals(1, host.said.size)
    }

    /** Un comando nuovo si aggiunge anche a quello che il browser sa fare, o si dice perché no. */
    @Test fun theBrowserKnowsEveryCommand() {
        assertEquals(VideoCommands.all.map { it.name }.toSortedSet(), (BrowserCommands.video + BrowserCommands.videoNot.keys).toSortedSet())
        assertTrue(BrowserCommands.video.none { it in BrowserCommands.videoNot })
        // microfono e fotocamera restano al telefono
        assertEquals(setOf("add-voice", "record"), BrowserCommands.videoNot.keys)
    }

    /** L'app non cambia un montaggio in nessun altro modo: chi aggiunge una modifica ne fa un comando. */
    @Test fun theAppChangesMontagesOnlyWithCommands() {
        val app = File("src/main/java/net/maxeo/casadoc")
        val files = File(app, "ui/studio").listFiles()!!.toList() + File(app, "Improving.kt") + File(app, "PhotoEditor.kt") + File(app, "VideoEditor.kt")
        val found = files.flatMap { f -> f.readLines().filter { Regex("""(session|work|\bs)\??\.(step|live)\(""").containsMatchIn(it) }.map { "${f.name}: ${it.trim()}" } }
        // la fotocamera del telefono, e l'editor di foto che riporta una foto o un fotogramma
        assertEquals(listOf("PhotoEditor.kt: fun step(next: PhotoProject) = work.step(next)", "VideoEditor.kt: fun step(changed: VideoProject) = work.step(changed)",
            "VideoEditor.kt: s.step(p)", "VideoEditor.kt: s.step(next)", "VideoEditor.kt: s.step(next)"), found)
    }
}
