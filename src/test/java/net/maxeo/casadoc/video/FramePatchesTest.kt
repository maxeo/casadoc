package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.CasadocFormat
import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonObject
import net.maxeo.casadoc.photoedit.Adjust
import net.maxeo.casadoc.photoedit.ClipPlace
import net.maxeo.casadoc.photoedit.DraftInfo
import net.maxeo.casadoc.photoedit.Drafts
import net.maxeo.casadoc.photoedit.FramePlace
import net.maxeo.casadoc.photoedit.Invert
import net.maxeo.casadoc.photoedit.Layer
import net.maxeo.casadoc.photoedit.PhotoPlace
import net.maxeo.casadoc.photoedit.PhotoProject
import net.maxeo.casadoc.photoedit.ReadyPhoto
import net.maxeo.casadoc.video.exchange.LossKind
import net.maxeo.casadoc.video.exchange.MediaInfo
import net.maxeo.casadoc.video.exchange.MediaKind
import net.maxeo.casadoc.video.exchange.OutTimeline
import net.maxeo.casadoc.video.exchange.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.math.abs

/** I fotogrammi ritoccati: che cosa si tiene di un'immagine cambiata, dove valgono montando, e quando non si devono vedere. */
class FramePatchesTest {
    @get:Rule val temp = TemporaryFolder()
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val image = File("r.png")
    private val patch = FramePatch("r", image, 2 * s, 2 * s, 4 * s)
    private var made = 0
    private fun id() = "n${made++}"

    private fun project(vararg patches: FramePatch, clip: Clip = Clip("c", file, s, 6 * s)) = VideoProject("0a", "Mare", listOf(clip.copy(patches = patches.toList())))
    private fun zone(start: Long, end: Long, vararg keys: ZoneKey = arrayOf(ZoneKey(start, .2f, .2f), ZoneKey(end, .8f, .8f))) =
        HiddenZone("z", start, end, ZoneKind.COVER, ZoneShape.OVAL, listOf(PairPoint(.1f, .1f)), keys.toList())

    // ---------------------------------------------------------------- che cosa è cambiato

    private class Image(val w: Int, val h: Int, val at: (Int, Int) -> Int) : PatchDiff.Rows {
        override fun read(y: Int, row: IntArray) { for (x in 0 until w) row[x] = at(x, y) }
    }

    private fun gray(v: Int) = 255 shl 24 or (v * 0x10101)

    /** Il ritocco, e quello che si vede rimettendolo sull'immagine [on]. */
    private fun diff(before: Image, after: Image, on: Image = before): Triple<PatchDiff, List<IntArray>, List<IntArray>> {
        val d = PatchDiff(before.w, before.h).also { it.compare(before, after) }
        val (a, b, c) = List(3) { IntArray(before.w) }
        val patch = List(before.h) { y -> IntArray(before.w).also { before.read(y, a); after.read(y, b); d.row(y, a, b, it) } }
        return Triple(d, patch, patch.mapIndexed { y, row -> on.read(y, c); IntArray(before.w) { x -> PatchDiff.over(row[x], c[x]) } })
    }

    private val noisy = Image(40, 30) { x, y -> gray((x * 7 + y * 13) % 200) }

    @Test fun onlyWhatChangedIsKept() {
        val inside = { x: Int, y: Int -> x in 10..19 && y in 5..14 }
        val drawn = Image(40, 30) { x, y -> if (inside(x, y)) gray(255) else noisy.at(x, y) }
        val (d, patch, back) = diff(noisy, drawn)
        assertEquals(100f / 1200, d.share, 1e-6f)
        for (y in 0 until 30) for (x in 0 until 40) {
            assertEquals("$x $y", if (inside(x, y)) 255 else 0, patch[y][x] ushr 24)
            assertEquals(drawn.at(x, y), back[y][x])
        }
    }

    @Test fun roundingIsNotAChange() {
        val d = diff(noisy, Image(40, 30) { x, y -> gray((x * 7 + y * 13) % 200 + x % 3) }).first
        assertEquals(0f, d.share, 0f)
        assertEquals(0f, diff(noisy, noisy).first.share, 0f)
    }

    /** Una sfumatura leggera si tiene in parte, ma sul suo fotogramma torna com'è stata fatta. */
    @Test fun softEdgesComeBackTheSame() {
        val soft = Image(40, 30) { x, y -> gray((x * 7 + y * 13) % 200 + x) }
        val (_, patch, back) = diff(noisy, soft)
        assertTrue(patch.any { row -> row.any { it ushr 24 in 1..254 } })
        for (y in 0 until 30) for (x in 0 until 40) assertTrue("$x $y", abs((back[y][x] and 255) - (soft.at(x, y) and 255)) <= PatchDiff.NOISE)
    }

    @Test fun whatIsTransparentShowsTheFrame() = assertEquals(0f, diff(noisy, Image(40, 30) { _, _ -> 0 }).first.share, 0f)

    @Test fun aFilterChangesEverything() {
        assertTrue(diff(noisy, Image(40, 30) { x, y -> gray(255 - (x * 7 + y * 13) % 200) }).first.share > PatchDiff.WHOLE)
        assertFalse(diff(noisy, Image(40, 30) { x, y -> if (x < 20) gray(255) else noisy.at(x, y) }).first.share > PatchDiff.WHOLE)
    }

    /** Un punto dove il tratto ha per caso il colore di sotto non è un buco, e il bordo del tratto resta dov'è. */
    @Test fun smallHolesAreClosed() {
        val before = Image(800, 720) { x, y -> if (x == 400 && y == 300) gray(255) else gray(90) }
        val after = Image(800, 720) { x, y -> if (x in 300..500 && y in 200..400) gray(255) else before.at(x, y) }
        val (d, patch) = diff(before, after)
        assertEquals(255, patch[300][400] ushr 24)
        assertEquals((201 * 201 - 1) / (800f * 720), d.share, 1e-6f)
        assertEquals(201 * 201, patch.sumOf { row -> row.count { it != 0 } })
    }

    // ---------------------------------------------------------------- dove vale

    @Test fun aNewOneLastsTwoSecondsOfMontage() {
        assertEquals(2 * s to 4 * s, PatchEdits.span(Clip("c", file, s, 6 * s), 2 * s))
        assertEquals(2 * s to 6 * s, PatchEdits.span(Clip("c", file, s, 9 * s, speed = 2f), 2 * s))
        // in fondo al pezzo comincia prima, e in uno corto lo prende tutto
        assertEquals(4 * s to 6 * s, PatchEdits.span(Clip("c", file, s, 6 * s), 5_500_000))
        assertEquals(s to 2 * s, PatchEdits.span(Clip("c", file, s, 2 * s), 1_500_000))
        // il fotogramma del bordo può essere cominciato prima del pezzo
        assertEquals(s - 20_000 to 3 * s - 20_000, PatchEdits.span(Clip("c", file, s, 6 * s), s - 20_000))
    }

    @Test fun putChangeAndRemove() {
        val p = PatchEdits.put(project(), "c", null, image, 2 * s, ::id)!!
        val made = p.clips[0].patches.single()
        assertEquals(FramePatch(made.id, image, 2 * s, 2 * s, 4 * s), made)
        // un altro sopra sa di averlo sotto
        val two = PatchEdits.put(p, "c", null, File("r2.png"), 3 * s, ::id)!!
        assertEquals(listOf(emptyList(), listOf(2 * s)), two.clips[0].patches.map { it.seen })
        assertEquals(listOf(2 * s), PatchEdits.put(two, "c", two.clips[0].patches[1].id, File("r3.png"), 3 * s, ::id)!!.clips[0].patches[1].seen)
        val moved = PatchEdits.bounds(p, "c", made.id, start = 3 * s)
        val again = PatchEdits.put(moved, "c", made.id, File("nuovo.png"), 2 * s, ::id)!!.clips[0].patches.single()
        assertEquals(made.copy(file = File("nuovo.png"), start = 3 * s), again)
        // riaperto e svuotato se ne va
        assertEquals(emptyList<FramePatch>(), PatchEdits.put(p, "c", made.id, null, 2 * s, ::id)!!.clips[0].patches)
        assertEquals(project(), PatchEdits.remove(p, "c", made.id))
        assertNull(PatchEdits.put(p, "altro", null, image, 2 * s, ::id))
        assertNull(PatchEdits.put(p, "c", "sparito", image, 2 * s, ::id))
        assertNull(PatchEdits.put(project(clip = Clip("c", file, 0, s, still = true)), "c", null, image, 0, ::id))
        val full = project(*Array(PatchEdits.MOST) { patch.copy(id = "$it") })
        assertNull(PatchEdits.put(full, "c", null, image, 2 * s, ::id))
    }

    @Test fun theEdgesStayInsideAndApart() {
        val p = project(patch)
        fun after(start: Long? = null, end: Long? = null) = PatchEdits.bounds(p, "c", "r", start, end).clips[0].patches.single().let { it.start to it.end }
        assertEquals(s to 4 * s, after(start = 0))
        assertEquals(4 * s - PatchEdits.SHORTEST to 4 * s, after(start = 5 * s))
        assertEquals(2 * s to 6 * s, after(end = 9 * s))
        assertEquals(2 * s to 2 * s + PatchEdits.SHORTEST, after(end = s))
        // un decimo di secondo del montaggio, a doppia velocità, sono due del file
        val fast = project(patch, clip = Clip("c", file, s, 6 * s, speed = 2f))
        assertEquals(4_200_000L, PatchEdits.nudge(fast, "c", "r", true, 100_000).clips[0].patches.single().end)
        assertEquals(1_800_000L, PatchEdits.nudge(fast, "c", "r", false, -100_000).clips[0].patches.single().start)
        // fino al fotogramma sotto l'indicatore, compreso, e il dopo no
        val until = after(end = PatchEdits.until(3 * s)).second
        assertEquals(1, PatchEdits.at(listOf(patch.copy(end = until)), 3 * s).size)
        assertEquals(0, PatchEdits.at(listOf(patch.copy(end = until)), 3 * s + 33_333).size)
    }

    /** Dividendo, tagliando i bordi e cambiando traccia resta sullo stesso punto della ripresa. */
    @Test fun itFollowsTheClip() {
        val p = project(patch)
        val cut = Edits.split(p, 2 * s, ::id)!!
        assertEquals(listOf(listOf(patch), listOf(patch)), cut.clips.map { it.patches })
        assertEquals(1 * s..2 * s, PatchEdits.find(cut, cut.clips[0].id)!!.shown(patch))
        assertEquals(2 * s..3 * s, PatchEdits.find(cut, cut.clips[1].id)!!.shown(patch))
        assertEquals(listOf(patch), Edits.trim(p, 0, true, 3 * s, 9 * s).clips[0].patches)
        val slow = Edits.speed(p, 0, .5f)
        assertEquals(listOf(patch), slow.clips[0].patches)
        assertEquals(2 * s..6 * s, PatchEdits.find(slow, "c")!!.shown(patch))

        val two = p.copy(clips = p.clips + Clip("d", File("b.mp4"), 0, 9 * s))
        val over = OverlayEdits.toSecond(two, 0, 0)!!
        val o = over.overlays.single()
        assertEquals(listOf(patch), o.patches)
        val under = o.under(o, o.at)
        assertEquals(PatchEdits.at(o.patches, 3 * s).map { it.id }, PatchEdits.at(under.patches, 3 * s - under.offset).map { it.id })
        assertNull(PatchEdits.find(project(patch.copy(start = 0, end = s / 2)), "c")!!.shown(patch.copy(start = 0, end = s / 2)))
    }

    // ---------------------------------------------------------------- le zone nascoste

    /**
     * Una zona insegue un volto; il ritocco viene da un fotogramma e resta fermo. Dove il volto era in quel fotogramma va bucato, anche se la zona è arrivata dopo: se no,
     * appena la zona si sposta, lo si rivede.
     */
    @Test fun aRetouchNeverHoldsWhatAZoneHides() {
        val z = zone(0, 8 * s)
        fun shown(zones: List<HiddenZone>, time: Long, p: FramePatch = patch) = PatchEdits.shown(listOf(p), zones, time, s, 6 * s)
        assertEquals(listOf(PatchNow(image, emptyList())), shown(emptyList(), 3 * s))
        assertEquals(listOf(PatchNow(image, listOf(z.at(2 * s)))), shown(listOf(z), 3 * s))
        // anche dai ritocchi che ci si vedevano sopra
        assertEquals(listOf(PatchNow(image, listOf(z.at(2 * s), z.at(5 * s)))), shown(listOf(z), 3 * s, patch.copy(seen = listOf(5 * s))))
        // la zona comincia dopo il fotogramma da cui viene: dov'era il volto non si sa. Finché c'è lei, niente ritocco
        val late = zone(3 * s, 8 * s)
        assertEquals(1, shown(listOf(late), 2_500_000).size)
        for (t in listOf(3 * s - ZoneTimes.EDGE, 3 * s, 3_900_000)) assertEquals("$t", emptyList<PatchNow>(), shown(listOf(late), t))
        // «da qui» comincia un filo dopo il fotogramma che si vede: è lo stesso posto
        assertEquals(1, shown(listOf(zone(2 * s + 20_000, 8 * s)), 3 * s).size)
        // una zona che arriva al bordo copre anche quello che è oltre, ma da lì non si sa dov'era
        assertEquals(emptyList<PatchNow>(), shown(listOf(zone(s, 6 * s)), 3 * s, patch.copy(at = 7 * s)))
        val piece = PatchEdits.find(project(patch).let { p -> p.copy(clips = p.clips.map { it.copy(zones = listOf(late)) }) }, "c")!!
        assertTrue(PatchEdits.covered(piece, patch))
        assertFalse(PatchEdits.covered(piece, patch.copy(end = 2_900_000)))
    }

    // ---------------------------------------------------------------- nel progetto

    @Test fun writtenAndReadBack() {
        val full = patch.copy(seen = listOf(s, 3 * s))
        val p = project(full).copy(overlays = listOf(Overlay("o", File("b.mp4"), 0, 0, 3 * s, patches = listOf(patch))))
        assertEquals(p, VideoProjects.read(Json.parse(Json.compact(VideoProjects.write(p)))))
        assertFalse("patches" in Json.compact(VideoProjects.write(project())))
        assertFalse("seen" in Json.compact(VideoProjects.write(project(patch))))
        val folder = temp.newFolder()
        val saved = VideoProjects(folder) { 5 }.save(p)
        assertEquals(saved, VideoProjects(folder).load("0a"))
    }

    /** Uno che non si capisce si lascia, e gli altri restano: sotto c'è la ripresa con le sue zone. */
    @Test fun damagedOnesAreSkipped() {
        val text = Json.compact(VideoProjects.write(project(patch.copy(seen = listOf(s)), patch.copy(id = "r2"))))
        fun read(from: String, to: String) = VideoProjects.read(Json.parse(text.replaceFirst(from, to).also { assertTrue(it != text) }) as JsonObject).clips[0].patches.map { it.id }
        assertEquals(listOf("r2"), read("\"at\":2000000", "\"at\":\"x\""))
        assertEquals(listOf("r2"), read("\"seen\":[1000000]", "\"seen\":[\"x\"]"))
        assertEquals(listOf("r2"), read("\"seen\":[1000000]", "\"seen\":4"))
        assertEquals(listOf("r2"), read("{\"id\":\"r\"", "{\"id\":7"))
        assertEquals(emptyList<String>(), read("\"still\":false", "\"still\":true"))
        for (bad in listOf(patch.copy(start = -1), patch.copy(end = patch.start), patch.copy(at = -1), patch.copy(end = 99 * s), patch.copy(seen = listOf(-1)))) assertFalse("$bad", PatchEdits.sound(bad, 60 * s))
        assertTrue(PatchEdits.sound(patch, 60 * s))
    }

    @Test fun itIsAnEditAndNeedsTheNewVersion() {
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(project(patch)))
        assertEquals(listOf(CasadocFormat.EDITING), ProjectNeeds.of(project().copy(overlays = listOf(Overlay("o", file, 0, 0, s, patches = listOf(patch))))))
        assertEquals(emptyList<String>(), ProjectNeeds.of(project()))
        assertTrue(ExportPlan.plainCut(project()))
        assertFalse(ExportPlan.plainCut(project(patch)))
        assertNull(project(patch, clip = Clip("c", file, 0, s)).asRecorded)
    }

    /** Il suo file è del progetto come gli altri: si sposta, si cerca, si toglie. */
    @Test fun itsFileBelongsToTheProject() {
        val p = project(patch).copy(overlays = listOf(Overlay("o", File("b.mp4"), 0, 0, 3 * s, patches = listOf(patch.copy(file = File("s.png"))))))
        assertEquals(listOf("a.mp4", "r.png", "b.mp4", "s.png").map(::File).toSet(), p.files.toSet())
        assertEquals(p.files, p.media)
        assertEquals(p.files.map { File("dentro", it.name) }.toSet(), p.withFiles { File("dentro", it.name) }.files.toSet())
        assertTrue(image in p.clips[0].files && File("s.png") in p.overlays[0].files)
        val missing = setOf(image)
        assertEquals(0L, Edits.firstMissing(p, missing))
        assertEquals(image, Edits.missingAt(p, 2 * s, missing))
        val without = Edits.removeMissing(p, 2 * s, image)!!
        assertEquals(emptyList<FramePatch>(), without.clips[0].patches)
        assertEquals(p.overlays, without.overlays)
        val there = Edits.relink(p, image, File("ritrovato.png"))
        assertEquals(File("ritrovato.png"), there.clips[0].patches.single().file)
        assertEquals(file, there.clips[0].file)
        val info = SourceInfo(100, 100, 0, 0, false, false)
        assertTrue(Edits.replaces(p, image, info, 0, photo = true))
        assertFalse(Edits.replaces(p, image, info, 9 * s, photo = false))
    }

    /** Agli altri programmi va la ripresa com'era, e lo si dice. */
    @Test fun otherProgramsGetThePlainTake() {
        val losses = Tally<LossKind>()
        val asked = ArrayList<File>()
        OutTimeline.of(project(patch, patch.copy(id = "r2")), { asked += it; MediaInfo(MediaKind.VIDEO, 9 * s, 30.0, width = 640, height = 480) }, losses)
        assertEquals(2, losses.list { k, n -> k to n }.toMap()[LossKind.FRAME_EDITS])
        assertFalse(image in asked)
    }

    /** La bozza sa di che fotogramma è, e quello che è finito resta valido anche senza livelli o svuotato. */
    @Test fun theDraftRemembersTheFrame() {
        val drafts = Drafts(temp.newFolder())
        val photo = temp.newFile("fatto.png").apply { writeText("x") }
        val place = PhotoPlace(null, clip = ClipPlace("p", "c", FramePlace(2 * s, "r", Pose(90, true))))
        for (ready in listOf(ReadyPhoto(photo.path, null, whole = true), ReadyPhoto(null, null))) {
            val info = DraftInfo("Mare", place, ready = ready)
            drafts.save("d", PhotoProject(4, 4, listOf(Layer("a", "", Adjust(Invert)))), info)
            assertEquals(info, drafts.load("d")!!.second)
        }
        drafts.save("d", PhotoProject(4, 4, listOf(Layer("a", "", Adjust(Invert)))), DraftInfo("Mare", place, ready = ReadyPhoto(photo.path, null)))
        photo.delete()
        assertNull(drafts.load("d")!!.second.ready)
    }
}
