package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FaceFollowTest {
    private val frame = PairGeometry(9f / 16)
    private val circle = frame.inset(PairLook(shape = PairShape.CIRCLE))

    private fun follow(follow: FaceFollow, from: Framing, face: PairPoint, rect: PairRect = circle, frames: Int = 120): Framing {
        var framing = from
        for (i in 0 until frames) framing = follow.next(frame, rect, frame.aspect, framing, face, start + i * 33L)
        start += frames * 33L
        return framing
    }
    private var start = 1_000L

    @Test fun ilPuntoDelSensoreGiraConLImmagine() {
        val p = PairPoint(.2f, .3f)
        assertEquals(PairPoint(.7f, .2f), p.turned(90))
        assertEquals(PairPoint(.3f, .8f), p.turned(270))
        assertEquals(p.turned(180), p.turned(90).turned(90))
        assertEquals(p, p.turned(0))
    }

    @Test fun portaIlVoltoAlCentroSenzaSalti() {
        val follow = FaceFollow()
        val face = PairPoint(.4f, .35f)
        val first = follow.next(frame, circle, frame.aspect, Framing(), face, 1_000)
        assertTrue(abs(first.y - .5f) < .06f)
        val end = follow(follow, first, face)
        val seen = frame.window(circle, frame.aspect, end)
        assertEquals(face.x, seen.x, .02f)
        assertEquals(face.y, seen.y, .02f)
        assertTrue(end.zoom in 1.2f..1.3f)
        assertEquals(1f, follow.chosen(end).zoom)
        // tornato in mezzo, l'ingrandimento se ne va
        assertEquals(1f, follow(follow, end, PairPoint(.5f, .5f)).zoom, .05f)
    }

    @Test fun nonTremaENonEsceDallImmagine() {
        val follow = FaceFollow()
        assertEquals(Framing(), follow(follow, Framing(), PairPoint(.5f, .52f)))
        val edge = follow(follow, Framing(), PairPoint(-.2f, 1.3f))
        val seen = frame.window(circle, frame.aspect, edge)
        assertTrue(edge.zoom <= 1.8001f && seen.left >= 0 && seen.bottom <= 1.0001f)
    }

    @Test fun loZoomSceltoConLeDitaResta() {
        val follow = FaceFollow()
        val end = follow(follow, Framing(zoom = 3f), PairPoint(.4f, .4f))
        assertEquals(3f, end.zoom, .001f)
    }
}
