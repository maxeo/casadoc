package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.format.JsonException
import net.maxeo.casadoc.video.exchange.LossKind
import net.maxeo.casadoc.video.exchange.OutTimeline
import net.maxeo.casadoc.video.exchange.Tally
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** «Tieni solo questa parte»: segue la sua immagine in ogni modifica, si scrive solo se c'è, e se non si capisce il progetto non si legge. */
class VideoKeepTest {
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val other = File("b.mp4")
    private val round = List(32) { i -> (2 * PI * i / 32).let { PairPoint(ZonePoints.tidy(.2f * cos(it).toFloat()), ZonePoints.tidy(.1f * sin(it).toFloat())) } }
    private val keep = Keep(ZoneShape.OVAL, listOf(PairPoint(.1f, .2f)), listOf(ZoneKey(s, .2f, .4f), ZoneKey(3 * s, .6f, .8f, 2f, 90f)), .25f)
    private val free = Keep(ZoneShape.FREE, round, listOf(ZoneKey(-s, .5f, .5f), ZoneKey(s, 1.5f, -.5f, .5f, 359f, round.map { PairPoint(it.x / 2, it.y) })), 0f)
    private val zone = HiddenZone("z", 0, 4 * s, ZoneKind.BLUR, ZoneShape.OVAL, listOf(PairPoint(.1f, .2f)), listOf(ZoneKey(0, .5f, .5f)))

    private fun clip(id: String = "c") = Clip(id, file, 0, 4 * s, keep = keep)
    private fun project(vararg clips: Clip) = VideoProject("0a", "Mare", clips.toList())
    private var made = 0
    private fun id() = "n${made++}"

    @Test fun itMovesBetweenCorrectionsAndStaysStillOutside() {
        keep.at(2 * s).let { assertEquals(.4f, it.zone.x, 1e-4f); assertEquals(1.5f, it.zone.scale, 1e-4f); assertEquals(.25f, it.soft) }
        assertEquals(keep.at(s), keep.at(-9 * s))
        assertEquals(keep.at(3 * s), keep.at(400 * s))
        assertEquals(keep, keep.later(5).later(-5))
    }

    @Test fun montageOperationsKeepItOnItsFrames() {
        val p = project(clip(), clip("d").copy(keep = null))
        assertEquals(listOf(keep, keep, null), checkNotNull(Edits.split(p, 2 * s) { id() }).clips.map { it.keep })
        assertEquals(keep, Edits.trim(p, 0, true, 2 * s, 9 * s).clips[0].keep)
        assertTrue(Edits.paste(p, 4 * s, checkNotNull(Edits.copy(p, 0, 3 * s))) { id() }.clips.count { it.keep == keep } == 2)
        // da A a un'altra traccia, lì diviso e accorciato, e ritorno
        val up = checkNotNull(OverlayEdits.toSecond(p, 0))
        assertEquals(keep, up.overlays.single().keep)
        assertEquals(listOf(keep, keep), checkNotNull(OverlayEdits.split(up, "c", 2 * s) { id() }).overlays.map { it.keep })
        assertEquals(keep, OverlayEdits.trim(up, "c", false, s, 9 * s).overlays.single().keep)
        assertEquals(keep, OverlayEdits.toFirst(up, "c").clips.single { it.id == "c" }.keep)
        assertEquals(keep, OverlayEdits.speed(up, "c", .5f).overlays.single().keep)
        assertEquals(keep, checkNotNull(OverlayEdits.paste(up.copy(clips = up.clips + clip("e")), up.overlays[0], 4 * s, ::id)).overlays.last().keep)
    }

    /** I tempi di una foto non sono di nessun file: allungandola dall'inizio si spostano, e la forma con loro. */
    @Test fun stretchingAPhotoFromItsStartShiftsTheKeys() {
        val p = project(clip("d").copy(keep = null)).copy(overlays = listOf(Overlay("o", file, 2 * s, 0, s, still = true, keep = keep)))
        val o = OverlayEdits.trim(p, "o", false, -s, 0).overlays.single()
        assertEquals(keep.later(o.end - s), o.keep)
        assertTrue(o.end > s)
    }

    @Test fun theOtherTakeHasItsOwn() {
        val p = project(clip().copy(second = SecondView(other, 300_000, zones = listOf(zone), keep = free)))
        assertEquals(mapOf("c" to keep, "c/2" to free), KeepEdits.all(p))
        val apart = Edits.separate(p, 0, 9 * s) { id() }
        assertEquals(listOf(keep, free.later(300_000)), apart.clips.map { it.keep })
        assertEquals(free, KeepEdits.of(p, "c", true))
        val without = KeepEdits.change(p, "c", true, null)
        assertNull(without.clips[0].second?.keep)
        assertEquals(keep, without.clips[0].keep)
        // le zone nascoste non le tocca nessuno
        assertEquals(listOf(zone), without.clips[0].second?.zones)
        // il pezzo sopra, visto come seconda ripresa
        val over = project(clip("d").copy(keep = null)).copy(overlays = listOf(Overlay("o", other, s, 2 * s, 4 * s, keep = keep)))
        assertEquals(keep.later(-s), over.flattened().first { it.overs.isNotEmpty() }.clip.second?.keep)
    }

    @Test fun posingAndFreezingFollowThePicture() {
        val p = project(clip())
        val turned = p.posed("c", Pose::turned).clips[0].keep!!
        assertEquals(PairPoint(.2f, .1f), turned.points.single())
        assertEquals(.6f, turned.keys[0].x, 1e-4f)
        val back = (1..3).fold(p.posed("c", Pose::turned)) { x, _ -> x.posed("c", Pose::turned) }.clips[0].keep!!
        assertEquals(keep.keys[1].x, back.keys[1].x, 1e-4f)
        val still = checkNotNull(Freeze.insert(p, 2 * s, File("f.jpg"), null, 0, ::id, shown = 2 * s - 30_000)).clips[1].keep!!
        for (at in listOf(0L, Edits.MAX_STILL)) assertEquals(keep.at(2 * s - 30_000).zone.x, still.at(at).zone.x, 1e-4f)
        assertEquals(keep.soft, still.soft)
    }

    /** «Sposta sopra gli altri»: intero, su una traccia libera, con sotto quello che resta di A. */
    @Test fun liftingPutsItWholeAboveTheOthers() {
        val p = project(clip("d").copy(keep = null), clip())
        val up = checkNotNull(KeepEdits.lift(p, 1))
        assertEquals(listOf("d"), up.clips.map { it.id })
        up.overlays.single().let { assertEquals("c", it.id); assertEquals(PairLayout.SECOND, it.look.layout); assertEquals(keep, it.keep); assertTrue(it.at < up.length) }
        // la B è già piena: va nella traccia dopo
        val full = p.copy(overlays = listOf(Overlay("o", other, 0, 0, 8 * s)))
        assertEquals(2, checkNotNull(KeepEdits.lift(full, 1)).overlays.single { it.id == "c" }.track)
        assertNull(KeepEdits.lift(project(clip()), 0))
        assertNull(KeepEdits.lift(project(clip().copy(second = SecondView(other, 0)), clip("d")), 0))
    }

    @Test fun itNeedsEncodingAndIsDeclared() {
        val plain = project(clip().copy(keep = null))
        assertTrue(ExportPlan.plainCut(plain))
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain))
        for (p in listOf(project(clip()), project(clip().copy(keep = null, second = SecondView(other, 0, keep = keep))), plain.copy(overlays = listOf(Overlay("o", file, 0, 0, s, keep = keep))))) {
            assertFalse(ExportPlan.plainCut(p))
            assertNull(p.asRecorded)
            assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
            assertEquals(listOf("montaggio-2"), VideoDocument.requires(p))
            // agli altri programmi non passa, e lo si dice
            val losses = Tally<LossKind>()
            OutTimeline.of(p, { null }, losses)
            assertEquals(1, losses.list { kind, n -> kind to n }.toMap()[LossKind.KEEP])
        }
        val wide = SourceInfo(1920, 1080, 0, 8_000_000, false, true)
        for (f in listOf(SaveFormat.MP4, SaveFormat.MKV)) assertFalse(checkNotNull(ExportPlan.of(project(clip()), { wide }, false, f)).plainCut)
        // nei fermi i colori vanno messi prima di ritagliare
        assertTrue(ClipLooks.baked(clip(), emptyList()))
    }

    private fun text(p: VideoProject) = Json.write(VideoProjects.write(p)).replace(Regex("\\s+"), "")
    private fun read(p: VideoProject, change: (String) -> String = { it }) = VideoProjects.read(Json.parse(change(text(p))))

    @Test fun writtenOnlyWhenUsedAndReadBack() {
        assertFalse("keep" in text(project(clip().copy(keep = null, zones = listOf(zone)))))
        val p = project(clip().copy(zones = listOf(zone), second = SecondView(other, 5, keep = free))).copy(overlays = listOf(Overlay("o", file, 0, 0, s, track = 2, keep = free)))
        assertEquals(p, read(p))
        // quello che è scritto è solo quello che serve
        assertFalse("\"kind\"" in text(project(clip())).substringAfter("\"keep\""))
        assertTrue(VideoDocument.weight(p) > VideoDocument.weight(project(clip())))
    }

    /** Saltata in silenzio farebbe vedere tutto quello che era rimasto fuori. */
    @Test fun whatIsNotUnderstoodStopsTheReading() {
        val p = project(clip())
        val bad = mapOf<String, (String) -> String>(
            "forma" to { it.replace("\"OVAL\"", "\"star\"") }, "fuori" to { it.replace("\"x\":0.2", "\"x\":7") }, "schiacciata" to { it.replace("\"points\":[0.1,0.2]", "\"points\":[0,0.2]") },
            "stesso istante" to { it.replace("\"at\":3000000", "\"at\":1000000") }, "non un oggetto" to { it.replace("\"keep\":{", "\"keep\":3,\"x\":{") },
            "senza bordo" to { it.replace(",\"soft\":0.25", "") }, "bordo impossibile" to { it.replace("\"soft\":0.25", "\"soft\":2") }, "bordo a parole" to { it.replace("\"soft\":0.25", "\"soft\":\"tanto\"") },
        )
        for ((name, change) in bad) {
            assertFalse("$name non cambia niente", change(text(p)) == text(p))
            assertTrue(name, runCatching { read(p, change) }.exceptionOrNull() is JsonException)
        }
        assertNotNull(read(p))
        val over = project(clip().copy(keep = null)).copy(overlays = listOf(Overlay("o", file, 0, 0, s, keep = keep)))
        assertTrue(runCatching { read(over) { it.replace("\"OVAL\"", "\"star\"") } }.exceptionOrNull() is JsonException)
    }
}
