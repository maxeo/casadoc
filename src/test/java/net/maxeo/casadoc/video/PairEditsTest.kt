package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.sin

class PairEditsTest {
    private val s = 1_000_000L
    private val inset = PairLook()
    private val halves = inset.copy(layout = PairLayout.HALVES, split = .4f)
    private val circle = inset.copy(shape = PairShape.CIRCLE)

    private fun view(vararg moves: PairMove, look: PairLook = inset, offset: Long = 0) = SecondView(File("b.mp4"), offset, look, moves.toList())
    private fun clip(second: SecondView, start: Long = 0, end: Long = 8 * s) = Clip("c", File("a.mp4"), start, end, second = second)
    private fun over(moves: List<PairMove> = emptyList(), speed: Float = 1f) = Overlay("o", File("b.mp4"), 2 * s, 0, 5 * s, look = inset, moves = moves, speed = speed)
    private fun project(vararg overlays: Overlay, second: SecondView? = null) = VideoProject("p", "", listOf(Clip("a", File("a.mp4"), 0, 20 * s, second = second)), overlays = overlays.toList())

    /** Trenta fotogrammi al secondo. */
    private fun times(end: Long) = (0..end step 33_333).toList()
    private fun close(a: PairLook, b: PairLook) = a.sameChoices(b) && a.distance(b) < .00001f

    /** Come si modificava prima: [look] vale da [at] in poi, con un salto. */
    private fun jump(at: Long, before: PairLook, look: PairLook) = listOf(PairMove(at - 1, before), PairMove(at, look))

    /** Il volto seguito nella seconda ripresa per tutto il pezzo, con le due metà da cinque secondi. */
    private val face = view(*Array(240) { i ->
        val at = i * 33_333L + 20_000
        PairMove(at, (if (at < 5 * s) inset else halves).copy(other = Framing(.5f + .2f * sin(i / 9f), .5f + .1f * sin(i / 5f), 1.4f)))
    })

    private var made = 0
    private fun name() = "nuovo${++made}"

    @Test fun unaFormaValePerTuttoIlPezzo() {
        // il riquadro che a 1,7 secondi diventava un cerchio, e a 0,7 era di nuovo un rettangolo
        val after = PairEdits.edit(view()) { it.copy(shape = PairShape.CIRCLE) }
        assertTrue(after.moves.isEmpty())
        for (t in times(8 * s)) assertEquals(PairShape.CIRCLE, after.lookAt(t).shape)
        // anche fuori dal pezzo di adesso: riallungandolo non torna fuori la forma di prima
        val late = PairEdits.edit(view(PairMove(9 * s, inset.copy(x = .1f)))) { it.copy(shape = PairShape.CIRCLE) }
        assertEquals(PairShape.CIRCLE, late.lookAt(9 * s).shape)
        assertEquals(.1f, late.lookAt(9 * s).x)
        val same = view()
        assertSame(same, PairEdits.edit(same) { it })
    }

    @Test fun cambiaSoloQuelloCheSiTocca() {
        val old = view(*jump(3 * s, inset, circle.copy(x = .2f, border = PairBorder.ACCENT)).toTypedArray())
        val now = old.lookAt(5 * s)
        val after = PairEdits.shift(old, now, now.copy(y = .7f))
        for (t in times(8 * s)) assertTrue("$t", close(old.lookAt(t).copy(y = .7f), after.lookAt(t)))
        // una misura diversa nelle due parti diventa quella scelta, dappertutto
        val moved = PairEdits.shift(old, now, now.copy(x = .5f))
        assertEquals(listOf(.5f, .5f), listOf(moved.lookAt(s).x, moved.lookAt(5 * s).x))
        assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), listOf(moved.lookAt(s).shape, moved.lookAt(5 * s).shape))
        val bordered = PairEdits.edit(old) { it.copy(border = PairBorder.NONE) }
        assertEquals(listOf(PairShape.TALL, PairShape.CIRCLE), listOf(bordered.lookAt(s).shape, bordered.lookAt(5 * s).shape))
    }

    @Test fun ilMovimentoRestaESiSpostaInsieme() {
        val from = face.lookAt(2 * s)
        val placed = PairEdits.shift(face, from, from.copy(x = from.x - .3f))
        for (t in times(7 * s)) if (t >= 20_000) {
            assertEquals(from.x - .3f, placed.lookAt(t).x, .00001f)
            assertEquals(face.lookAt(t).other.x, placed.lookAt(t).other.x, .00001f)
        }
        // spostando l'inquadratura il volto continua a muoversi
        val framed = PairEdits.shift(face, from, from.copy(other = from.other.copy(y = from.other.y + .1f)))
        assertEquals(face.lookAt(2_500_000).other.y + .1f, framed.lookAt(2_500_000).other.y, .00001f)
        assertEquals(face.lookAt(2_500_000).other.x, framed.lookAt(2_500_000).other.x, .00001f)
        // i giri della linea si contano tutti
        val turned = view(PairMove(0, halves), PairMove(8 * s, halves.copy(tilt = 1440f)), look = halves)
        val at = turned.lookAt(4 * s)
        val after = PairEdits.shift(turned, at, at.copy(tilt = at.tilt + 400))
        assertEquals(listOf(400f, 1120f, 1840f), listOf(0L, 4 * s, 8 * s).map { after.lookAt(it).tilt })
    }

    @Test fun laVistaEIlCambioDOrdine() {
        val first = inset.copy(layout = PairLayout.FIRST)
        val second = view(PairMove(2 * s, inset.copy(swapped = true)), PairMove(3 * s, first), PairMove(4 * s, first.copy(swapped = true)))
        // passando dalla ripresa sola al riquadro l'ordine nascosto non salta fuori
        val shown = PairEdits.show(second, PairLayout.INSET, first)
        assertEquals(1, shown.moves.map { it.look.layout }.distinct().size)
        assertEquals(listOf(true, false, false), shown.moves.map { it.look.swapped })
        val swapped = PairEdits.swap(second)
        for (t in times(5 * s)) assertEquals(!second.lookAt(t).swapped, swapped.lookAt(t).swapped)
        assertTrue(face.moves.map { it.at } == PairEdits.show(face, PairLayout.SECOND, face.lookAt(s)).moves.map { it.at })
    }

    @Test fun rimetteAPostoSenzaPerdereIlVolto() {
        val lost = PairEdits.edit(face) { it.copy(x = 1f, y = 1f, size = 4f, first = Framing(.2f, .2f, 3f), split = .2f) }
        val back = PairEdits.reset(lost, PairLayout.INSET)
        for (t in times(7 * s)) if (t >= 20_000) {
            val look = back.lookAt(t)
            assertEquals(listOf(inset.x, inset.y, inset.size), listOf(look.x, look.y, look.size))
            assertEquals(Framing(), look.first)
            assertEquals(.2f, look.split, .00001f)
            assertEquals(face.lookAt(t).other.x, look.other.x, .00001f)
        }
        assertEquals(PairLook(layout = PairLayout.HALVES), PairEdits.reset(view(look = halves.copy(tilt = 900f, other = Framing(.1f, .5f, 2f))), PairLayout.HALVES).look)
    }

    @Test fun daQuiInPoiDivideIlPezzo() {
        val p = project(over())
        val (parted, id) = PairEdits.part(p, "o", 4 * s, ::name)!!
        assertEquals(listOf("o", id), parted.overlays.map { it.id })
        assertEquals(listOf(2 * s to 4 * s, 4 * s to 7 * s), parted.overlays.map { it.at to it.until })
        // alla giunta il file continua da dov'era
        assertEquals(parted.overlays[0].end, parted.overlays[1].start)
        // all'inizio, fuori e troppo vicino a un bordo non si può
        for (at in listOf(2 * s, 2 * s + 50_000, s, 7 * s, 7 * s - 50_000)) assertNull("$at", PairEdits.part(p, "o", at, ::name))
        // un pezzo di A a due camere, non quello accanto
        val two = VideoProject("p", "", listOf(clip(view()), Clip("d", File("a.mp4"), 0, 4 * s)))
        assertEquals(listOf("c", "d").size + 1, PairEdits.part(two, "c", 3 * s, ::name)!!.first.clips.size)
        assertNull(PairEdits.part(two, "c", 10 * s, ::name))
        assertNull(PairEdits.part(two, "nessuno", s, ::name))
    }

    @Test fun iCambiDiPrimaSiTrovanoESiDividono() {
        val old = over(jump(1_700_000, inset, circle) + jump(3 * s, circle, circle.copy(x = .2f)))
        assertEquals(listOf(1_700_000, 3 * s), PairEdits.changes(old, old))
        val p = project(old)
        val parted = PairEdits.partAtChanges(p, "o", ::name)
        assertEquals(listOf(0L, 1_700_000, 3 * s), parted.overlays.map { it.start })
        assertEquals("o", parted.overlays[0].id)
        assertTrue(parted.overlays.all { PairEdits.changes(it, it).isEmpty() })
        // riallungando una parte non torna l'aspetto di quella dopo
        assertTrue(parted.overlays.dropLast(1).all { o -> o.moves.none { it.at >= o.end } })
        assertTrue(parted.overlays.drop(1).all { o -> o.moves.none { it.at <= o.start } && o.look == o.lookAt(o.start) })
        // si vede tutto come prima
        for (t in times(5 * s - 1)) {
            val at = 2 * s + t
            val now = OverlayEdits.at(parted, at)!!
            assertTrue("$t", close(old.lookAt(t), now.lookAt(now.fileAt(at - now.at))))
        }
        // un movimento vero non è un cambio, e un salto fuori dal pezzo nemmeno
        assertTrue(PairEdits.changes(view(PairMove(s, inset), PairMove(3 * s, inset.copy(x = .1f))), clip(view())).isEmpty())
        assertTrue(PairEdits.changes(view(*jump(9 * s, inset, circle).toTypedArray()), clip(view())).isEmpty())
        // anche a mezza velocità e in una ripresa a due camere
        val slow = over(jump(2 * s, inset, circle), speed = .5f)
        assertEquals(listOf(0L, 2 * s), PairEdits.partAtChanges(project(slow), "o", ::name).overlays.map { it.start })
        val both = project(second = view(*jump(5 * s, inset, halves).toTypedArray()))
        assertEquals(listOf(0L, 5 * s), PairEdits.partAtChanges(both, "a", ::name).clips.map { it.start })
    }

    @Test fun doveCiSonoTutteEDue() {
        assertEquals(PairSpan(700_000, 5_700_000), PairEdits.covered(clip(face.copy(offset = -700_000)), 5 * s))
        assertEquals(PairSpan(0, 4_100_000), PairEdits.covered(clip(face.copy(offset = 900_000)), 5 * s))
        assertEquals(PairSpan(0, 8 * s), PairEdits.covered(clip(face.copy(offset = 40_000)), 8 * s))
        assertEquals(PairSpan(0, 8 * s), PairEdits.covered(clip(face), 0))
        assertNull(PairEdits.covered(clip(face, 6 * s), 5 * s))
    }

    @Test fun iTrattiConLaStessaVista() {
        val first = inset.copy(layout = PairLayout.FIRST)
        val second = view(PairMove(s, circle), PairMove(2 * s, inset.copy(swapped = true)), PairMove(3 * s, first), PairMove(4 * s, first.copy(swapped = true)), PairMove(9 * s, halves))
        assertEquals(listOf(PairSpan(500_000, 2 * s), PairSpan(2 * s, 3 * s), PairSpan(3 * s, 8 * s)), PairEdits.views(second, PairSpan(500_000, 8 * s)).map { it.span })
    }

    @Test fun salvaERilegge() {
        val spun = halves.copy(tilt = 1085.37f, split = .3333333f)
        val turned = view(PairMove(s, halves), PairMove(6 * s, spun), look = halves)
        val from = turned.lookAt(3 * s)
        for (second in listOf(PairEdits.show(face, PairLayout.SECOND, inset), PairEdits.shift(turned, from, from.copy(tilt = from.tilt + 725.5f)))) {
            val p = VideoProject("a", "", listOf(clip(second)))
            assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
        }
    }

    @Test fun sottoUnPuntoCEQuelloCheSiVede() {
        val g = PairGeometry(16f / 9)
        val low = over()
        val high = over().copy(id = "alto", track = 2, look = circle.copy(x = .7f, y = .3f, size = .5f))
        val p = project(low, high)
        fun ids(x: Float, y: Float, q: VideoProject = p) = q.seenAt(3 * s, PairPoint(x, y), g).map { it.id to it.inset }
        assertEquals(listOf("alto" to true, "o" to true, "a" to false), ids(.72f, .3f))
        assertEquals(listOf("a" to false), ids(.1f, .9f))
        // fuori dal cerchio, ma dentro il suo quadrato
        assertEquals(listOf("o" to true, "a" to false), ids(.83f, .15f))
        assertEquals(listOf("o" to true, "a" to false), ids(.72f, .3f, p.copy(hiddenTracks = setOf(2))))
        // una ripresa a due camere conta una volta sola
        assertEquals(listOf("a" to true), ids(.78f, .28f, project(second = view())))
    }

    @Test fun unAngoloIngrandisceTenendoLeProporzioni() {
        val g = PairGeometry(16f / 9)
        val rect = g.inset(inset)
        val corner = PairPoint(rect.right, rect.bottom)
        assertTrue(g.corner(inset, corner, .05f))
        assertFalse(g.corner(inset, PairPoint(inset.x, inset.y), .05f))
        assertFalse(g.corner(halves, corner, .05f))
        // il dito allontana l'angolo del doppio dal centro: il riquadro raddoppia, e il centro resta
        val to = PairPoint(rect.x + (corner.x - rect.x) * 2, rect.y + (corner.y - rect.y) * 2)
        val grown = g.drag(inset, PairTarget.Corner, { 1f }, PairStep(to.x - corner.x, to.y - corner.y, at = to))
        assertEquals(inset.size * 2, grown.size, .0001f)
        assertEquals(inset.x to inset.y, grown.x to grown.y)
    }
}
