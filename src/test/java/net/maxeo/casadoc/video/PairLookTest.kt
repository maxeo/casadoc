package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class PairLookTest {
    private val first = PairLook()
    private val moved = first.copy(x = .52f, y = .4f, size = .48f, corner = .8f, first = Framing(.3f, .4f, 3f))
    private val switched = moved.copy(layout = PairLayout.HALVES, swapped = true, shape = PairShape.CIRCLE, border = PairBorder.ACCENT)
    private val second = SecondView(File("other.mp4"), -40_000, first, listOf(PairMove(200_000, first), PairMove(1_200_000, switched)))

    @Test fun interpolaNumeriEAttendePerLeScelte() {
        assertEquals(first, second.lookAt(0))
        val halfway = second.lookAt(700_000)
        assertEquals(.65f, halfway.x, .00001f)
        assertEquals(.34f, halfway.y, .00001f)
        assertEquals(.4f, halfway.size, .00001f)
        assertEquals(.4f, halfway.corner, .00001f)
        assertEquals(2f, halfway.first.zoom, .00001f)
        assertEquals(first.layout, halfway.layout)
        assertEquals(first.shape, halfway.shape)
        assertEquals(first.border, halfway.border)
        assertFalse(halfway.swapped)
        assertEquals(switched, second.lookAt(1_200_000))
        assertEquals(switched, second.lookAt(8_000_000))
    }

    @Test fun sfoltisceUnaRettaMaConservaSvolteEScatti() {
        val points = (0..10).map { PairMove(it * 67_000L, first.copy(x = .30f + it * .02f)) }
        assertEquals(listOf(points.first(), points.last()), thinMoves(points))
        val turn = points.mapIndexed { i, point -> if (i == 5) point.copy(look = point.look.copy(x = .7f)) else point }
        assertTrue(turn[5] in thinMoves(turn))
        val cut = points.mapIndexed { i, point ->
            if (i < 5) point else point.copy(look = point.look.copy(shape = PairShape.SQUARE))
        }
        assertEquals(listOf(cut[0], cut[4], cut[5], cut[10]), thinMoves(cut))
    }

    @Test fun usaIFotogrammiELasciaFermaLaPausa() {
        val capture = PairCapture(first)
        val ns = 3_000_000_000L
        capture.sample(ns, ns + 400_000_000, first.copy(x = .7f))
        capture.sample(ns, ns + 420_000_000, first.copy(x = .68f))
        capture.sample(ns, ns + 430_000_000, first.copy(x = .66f))
        capture.sample(ns, ns + 470_000_000, first.copy(x = .62f))
        capture.sample(ns, ns + 900_000_000, first.copy(x = .60f))
        val recorded = second.copy(moves = capture.moves(40_000, 1_500_000))
        assertEquals(first.x, recorded.lookAt(370_000).x, .00001f)
        assertEquals(.62f, recorded.lookAt(650_000).x, .00001f)
        assertEquals(.60f, recorded.lookAt(940_000).x, .00001f)
        assertTrue(recorded.moves.size < 6)
    }

    @Test fun apreUnProgettoVersioneUnoEConservaINuoviCampi() {
        val json = """{"version":1,"id":"a","name":"video","changed":0,"clips":[{"id":"c","file":"a.mp4","start":0,"end":3000000,
            "second":{"file":"other.mp4","offset":-40000,"layout":"HALVES","x":0.25,"y":0.50,"swapped":true}}]}"""
        val old = VideoProjects.read(Json.parse(json))
        val ordinary = old.clips.single().second!!
        assertEquals(first.copy(layout = PairLayout.HALVES, x = .25f, y = .5f, swapped = true), ordinary.look)
        assertTrue(ordinary.moves.isEmpty())
        val changed = old.copy(clips = listOf(old.clips.single().copy(second = second)))
        assertEquals(changed, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(changed)))))
    }

    @Test fun tagliEPartiUsanoGliStessiTempiDelFile() {
        val clip = Clip("c", File("a.mp4"), 100_000, 2_000_000, second = second)
        val project = VideoProject("a", "", listOf(clip))
        val split = Edits.split(project, 600_000) { "d" }!!
        val trimmed = Edits.trim(project, 0, false, 700_000, clip.end)
        val removed = Edits.delete(project, 300_000, 600_000)!!
        val copied = Edits.copy(project, 600_000, 1_900_000)
        for (c in listOf(split.clips[1], trimmed.clips[0], removed.clips[1], copied[0])) {
            assertEquals(700_000, c.start)
            assertEquals(second.lookAt(c.start), c.second!!.lookAt(c.start))
        }
        val separate = Edits.separate(project, 0) { "d" }.clips
        val time = 900_000L
        assertEquals(second.lookAt(time).first, separate[0].framing!!.at(time))
        assertFalse(ExportPlan.plainCut(project.copy(clips = listOf(separate[0]))))
        assertNull(separate[1].framing)
        val otherFramed = second.copy(moves = second.moves.map { it.copy(look = it.look.copy(other = it.look.first)) })
        val both = Edits.separate(project.copy(clips = listOf(clip.copy(second = otherFramed))), 0) { "d" }.clips
        assertEquals(otherFramed.lookAt(time).other, both[1].framing!!.at(time + second.offset))
    }

    @Test fun spostaLInteroPercorso() {
        val at = 700_000L
        val before = second.lookAt(at)
        val shifted = second.shiftLook(before, before.copy(x = before.x + .05f, first = before.first.copy(zoom = before.first.zoom + .3f)))
        assertEquals(before.x + .05f, shifted.lookAt(at).x, .00001f)
        assertEquals(switched.x + .05f, shifted.lookAt(1_200_000).x, .00001f)
        assertEquals(switched.first.zoom + .3f, shifted.lookAt(1_200_000).first.zoom, .00001f)
        assertEquals(second.moves.map { it.at }, shifted.moves.map { it.at })
        assertTrue(shifted.lookAt(1_200_000).swapped)
    }

    @Test fun gestiSulleMetaSeguonoLaRipresa() {
        val frame = PairGeometry(16f / 9)
        val halves = first.copy(layout = PairLayout.HALVES)
        val target = frame.target(halves, PairPoint(.2f, .5f))!!
        assertEquals(PairTarget.Shot(0), target)
        assertEquals(halves, frame.drag(halves, target, { frame.aspect }, .14f, 0f, 1f, false))
        val changed = frame.drag(halves, target, { frame.aspect }, .14f, 0f, 2f, true)
        assertEquals(2f, changed.first.zoom, .00001f)
        assertTrue(changed.first.x < .5f)
        assertEquals(Framing(), changed.other)
        assertEquals(PairTarget.Shot(0), frame.target(changed.flipped(), PairPoint(.8f, .5f)))
        assertEquals(changed.first, changed.flipped().first)
        val portrait = PairGeometry(9f / 16)
        assertEquals(PairTarget.Shot(1), portrait.target(halves, PairPoint(.4f, .75f)))
    }

    @Test fun ritaglioEBordiRestanoNelleImmagini() {
        val frame = PairGeometry(16f / 9)
        val halves = first.copy(layout = PairLayout.HALVES)
        val right = frame.slot(halves, 1)!!
        val crop = frame.window(right, frame.aspect, Framing(1f, 0f, 2f))
        assertEquals(PairRect(.75f, 0f, 1f, .5f), crop)
        val separated = frame.window(PairRect.FULL, frame.aspect, Framing(.25f, .5f), keepCenter = true)
        assertEquals(.25f, separated.x, .00001f)
        assertEquals(.5f, separated.width, .00001f)
        val circle = first.copy(shape = PairShape.CIRCLE, size = .6f, x = 1f, y = 0f)
        val rect = frame.inset(circle)
        assertEquals(1f, rect.right, .00001f)
        assertEquals(0f, rect.top, .00001f)
        assertEquals(rect.width * frame.aspect, rect.height, .00001f)
        assertFalse(frame.hitInset(circle, PairPoint(rect.right - .01f, .01f)))
        assertEquals(PairTarget.Inset, frame.target(circle, PairPoint(rect.x, rect.y)))
        val smaller = frame.drag(circle, PairTarget.Inset, { 1f }, 0f, 0f, .1f, true)
        assertEquals(PairLook.MIN_SIZE, smaller.size)
        val reframed = frame.drag(circle, PairTarget.Inset, { frame.aspect }, .05f, 0f, 1f, true)
        assertEquals(circle.size, reframed.size)
        assertTrue(reframed.other.x < circle.other.x)
        assertEquals(circle.first, reframed.first)
        val dragged = frame.drag(smaller, PairTarget.Inset, { 1f }, -.5f, .8f, 1f, false)
        assertTrue(dragged.x < smaller.x)
        assertTrue(dragged.y > smaller.y)
        assertEquals(.32f, frame.inset(first).width, .00001f)
        assertEquals(.32f, frame.inset(first).height, .00001f)
    }
}
