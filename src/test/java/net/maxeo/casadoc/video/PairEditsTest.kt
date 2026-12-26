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

    private fun view(vararg moves: PairMove, look: PairLook = inset, offset: Long = 0) = SecondView(File("b.mp4"), offset, look, moves.toList())
    private fun clip(second: SecondView, start: Long = 0, end: Long = 8 * s) = Clip("c", File("a.mp4"), start, end, second = second)
    private fun Clip.span() = PairSpan(start, end)
    private fun here(c: Clip, at: Long) = PairEdits.fromHere(PairEdits.views(c.second!!, c.span()), at)

    /** Trenta fotogrammi al secondo, più i microsecondi attorno ai bordi. */
    private fun times(end: Long, vararg edges: Long) = ((0..end step 33_333) + edges.flatMap { listOf(it - 1, it, it + 1) }).filter { it in 0..end }.sorted()

    private fun close(a: PairLook, b: PairLook) = a.sameChoices(b) && a.distance(b) < .00001f

    /** Fuori da [span] si vede come prima, istante per istante, e i campioni di prima ci sono ancora tali e quali. */
    private fun untouched(before: SecondView, after: SecondView, span: PairSpan, end: Long = 10 * s) {
        for (t in times(end, span.start, span.end)) if (t !in span) assertTrue("a $t", close(before.lookAt(t), after.lookAt(t)))
        assertEquals(before.look, after.look)
        assertEquals(before.moves.filter { it.at !in span }, after.moves.filter { m -> m.at !in span && before.moves.any { it.at == m.at } })
        assertEquals(after.moves.map { it.at }.distinct().sorted(), after.moves.map { it.at })
    }

    /** Il volto seguito nella seconda ripresa per tutto il pezzo, con le due metà da cinque secondi. */
    private val face = view(*Array(240) { i ->
        val at = i * 33_333L + 20_000
        PairMove(at, (if (at < 5 * s) inset else halves).copy(other = Framing(.5f + .2f * sin(i / 9f), .5f + .1f * sin(i / 5f), 1.4f)))
    })

    @Test fun daDueACinqueSecondiSoloLaSeconda() {
        val span = here(clip(face), 2 * s)
        assertEquals(PairSpan(2 * s, face.moves.first { it.at >= 5 * s }.at), span)
        val after = PairEdits.show(face, span, PairLayout.SECOND, face.lookAt(2 * s))
        untouched(face, after, span)
        for (t in times(8 * s, span.start, span.end)) if (t in span) {
            // cambia solo la vista: sotto, il volto si muove come prima
            assertEquals(PairLayout.SECOND, after.lookAt(t).layout)
            assertTrue(close(face.lookAt(t), after.lookAt(t).copy(layout = face.lookAt(t).layout)))
        }
        assertEquals(face.moves.size + 3, after.moves.size)
        assertEquals(listOf(PairLayout.INSET, PairLayout.SECOND, PairLayout.HALVES), PairEdits.views(after, PairSpan(0, 8 * s)).map { it.layout })
        // rifacendolo nello stesso tratto i campioni non crescono, e la scelta già fatta non cambia niente
        val again = PairEdits.show(after, span, PairLayout.FIRST, after.lookAt(2 * s))
        assertEquals(after.moves.map { it.at }, again.moves.map { it.at })
        assertSame(after, PairEdits.show(after, span, PairLayout.SECOND, after.lookAt(2 * s)))
    }

    @Test fun tracciaVuota() {
        val plain = view()
        val span = here(clip(plain), 3 * s)
        assertEquals(PairSpan(3 * s, 8 * s), span)
        val after = PairEdits.shift(plain, PairSpan(3 * s, 5 * s), inset, inset.copy(x = .2f))
        assertEquals(listOf(3 * s - 1, 3 * s, 5 * s - 1, 5 * s), after.moves.map { it.at })
        untouched(plain, after, PairSpan(3 * s, 5 * s))
        assertEquals(.2f, after.lookAt(4 * s).x, .00001f)
        // dall'inizio del file non c'è un prima
        val start = PairEdits.show(plain, PairSpan(0, s), PairLayout.SECOND, inset)
        assertEquals(listOf(0L, s - 1, s), start.moves.map { it.at })
        assertEquals(PairLayout.SECOND, start.lookAt(0).layout)
        assertSame(plain, PairEdits.shift(plain, span, inset, inset))
        assertSame(plain, PairEdits.show(plain, PairSpan(s, s), PairLayout.SECOND, inset))
    }

    @Test fun primoCampioneTardivo() {
        // fino a sei secondi vale la disposizione di partenza, poi si salta: non deve nascere una scivolata
        val late = view(PairMove(6 * s, inset.copy(x = .1f, size = .6f)), PairMove(7 * s, inset.copy(x = .3f, size = .6f)))
        for (span in listOf(PairSpan(2 * s, 4 * s), PairSpan(2 * s, 8 * s), PairSpan(6 * s, 7 * s), PairSpan(0, 6 * s), PairSpan(6 * s - 1, 6 * s + 5))) {
            val after = PairEdits.shift(late, span, inset, inset.copy(y = .5f))
            untouched(late, after, span)
            for (t in times(8 * s, span.start, span.end)) if (t in span) assertTrue(close(late.lookAt(t).copy(y = .5f), after.lookAt(t)))
        }
        assertTrue(PairEdits.edit(late, PairSpan(2 * s, 4 * s)) { it.copy(y = .5f) }.moves.any { it.at == 6 * s - 1 && it.look == inset })
    }

    @Test fun ilMovimentoRestaESiSpostaInsieme() {
        val span = PairSpan(2 * s + 11, 3 * s + 7)
        val from = face.lookAt(span.start)
        val after = PairEdits.shift(face, span, from, from.copy(x = from.x - .3f))
        untouched(face, after, span)
        for (t in times(8 * s, span.start, span.end)) if (t in span) {
            assertEquals(face.lookAt(t).x - .3f, after.lookAt(t).x, .00001f)
            assertEquals(face.lookAt(t).other.x, after.lookAt(t).other.x, .00001f)
        }
        // spostando l'inquadratura il volto continua a muoversi, finché non tocca un bordo
        val framed = PairEdits.shift(face, span, from, from.copy(other = from.other.copy(y = from.other.y + .1f)))
        assertEquals(face.lookAt(2_500_000).other.y + .1f, framed.lookAt(2_500_000).other.y, .00001f)
        assertEquals(face.lookAt(2_500_000).other.x, framed.lookAt(2_500_000).other.x, .00001f)
        assertEquals(1f, PairEdits.shift(face, span, from, from.copy(x = 5f)).lookAt(2_500_000).x)
    }

    @Test fun tagliaERiallunga() {
        val whole = clip(face)
        val short = Edits.trim(VideoProject("p", "", listOf(whole)), 0, true, 4 * s, 8 * s).clips[0].let { it.copy(start = s) }
        val span = here(short, 2 * s)
        assertEquals(PairSpan(2 * s, 4 * s), span)
        val changed = short.copy(second = PairEdits.show(face, span, PairLayout.FIRST, inset))
        val long = Edits.trim(VideoProject("p", "", listOf(changed)), 0, true, 8 * s, 8 * s).clips[0]
        untouched(face, long.second!!, span)
        assertEquals(PairLayout.INSET, long.second!!.lookAt(4 * s).layout)
        val all = PairEdits.show(face, short.span(), PairLayout.FIRST, inset)
        untouched(face, all, short.span())
        // dividendo proprio sul cambio, il pezzo di destra comincia già cambiato e quello di sinistra non lo vede
        val split = Edits.split(VideoProject("p", "", listOf(changed)), s) { "d" }!!.clips
        assertEquals(PairLayout.FIRST, split[1].second!!.lookAt(split[1].start).layout)
        assertEquals(1, PairEdits.views(split[0].second!!, split[0].span()).size)
        assertEquals(1, PairEdits.views(split[1].second!!, split[1].span()).size)
    }

    @Test fun loScartoDellaSecondaNonSpostaITempi() {
        for (offset in listOf(-700_000L, 0L, 900_000L)) {
            val second = face.copy(offset = offset)
            val span = here(clip(second), 2 * s)
            assertEquals(face.copy(offset = offset, moves = PairEdits.show(face, span, PairLayout.SECOND, inset).moves), PairEdits.show(second, span, PairLayout.SECOND, inset))
        }
        // la seconda parte dopo e finisce prima: si modifica solo dove ci sono tutte e due
        assertEquals(PairSpan(700_000, 5_700_000), PairEdits.covered(clip(face.copy(offset = -700_000)), 5 * s))
        assertEquals(PairSpan(0, 4_100_000), PairEdits.covered(clip(face.copy(offset = 900_000)), 5 * s))
        assertEquals(PairSpan(0, 8 * s), PairEdits.covered(clip(face.copy(offset = 40_000)), 8 * s))
        assertEquals(PairSpan(0, 8 * s), PairEdits.covered(clip(face), 0))
        assertNull(PairEdits.covered(clip(face, 6 * s), 5 * s))
    }

    @Test fun salvaERilegge() {
        val span = here(clip(face), 2 * s)
        val spun = halves.copy(tilt = 1085.37f, split = .3333333f)
        val turned = view(PairMove(s, halves), PairMove(6 * s, spun), look = halves)
        val from = turned.lookAt(3 * s)
        val views = listOf(PairEdits.show(face, span, PairLayout.SECOND, inset), PairEdits.shift(turned, PairSpan(3 * s, 4 * s), from, from.copy(tilt = from.tilt + 725.5f)))
        for (second in views) {
            val p = VideoProject("a", "", listOf(clip(second)))
            assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
        }
    }

    @Test fun iGiriDellaLineaSiContanoTutti() {
        val turned = view(PairMove(0, halves), PairMove(8 * s, halves.copy(tilt = 1440f)), look = halves)
        val span = PairSpan(4 * s, 6 * s)
        val from = turned.lookAt(span.start)
        assertEquals(720f, from.tilt, .01f)
        val after = PairEdits.shift(turned, span, from, from.copy(tilt = from.tilt + 400))
        untouched(turned, after, span)
        assertEquals(1120f, after.lookAt(4 * s).tilt, .01f)
        assertEquals(1300f, after.lookAt(5 * s).tilt, .01f)
        assertEquals(1080f, after.lookAt(6 * s).tilt, .01f)
        // un tratto di pochi fotogrammi in mezzo a tanti giri
        assertEquals(1, PairEdits.views(after, PairSpan(0, 8 * s)).size)
    }

    @Test fun iCambiDiVista() {
        val first = inset.copy(layout = PairLayout.FIRST)
        val second = view(PairMove(s, inset.copy(shape = PairShape.CIRCLE)), PairMove(2 * s, inset.copy(swapped = true)), PairMove(3 * s, first),
            PairMove(4 * s, first.copy(swapped = true)), PairMove(9 * s, halves))
        val views = PairEdits.views(second, PairSpan(500_000, 8 * s))
        assertEquals(listOf(PairSpan(500_000, 2 * s), PairSpan(2 * s, 3 * s), PairSpan(3 * s, 8 * s)), views.map { it.span })
        // sul cambio vale il tratto che comincia, e in fondo quello che finisce
        assertEquals(PairSpan(2 * s, 3 * s), PairEdits.fromHere(views, 2 * s))
        assertEquals(PairSpan(1_500_000, 2 * s), PairEdits.fromHere(views, 1_500_000))
        assertEquals(PairSpan(3 * s, 8 * s), PairEdits.fromHere(views, 8 * s))
        assertEquals(PairSpan(500_000, 2 * s), PairEdits.fromHere(views, 0))
        // passando dalla ripresa sola al riquadro l'ordine nascosto non deve saltare fuori a metà
        val shown = PairEdits.show(second, PairSpan(3 * s, 8 * s), PairLayout.INSET, first)
        assertTrue(times(8 * s).filter { it >= 3 * s && it < 8 * s }.none { shown.lookAt(it).swapped })
        // tutto il pezzo: anche le viste degli altri tratti, ma solo quelle
        val whole = PairEdits.show(second, PairSpan(500_000, 8 * s), PairLayout.HALVES, second.lookAt(2 * s))
        assertEquals(1, PairEdits.views(whole, PairSpan(500_000, 8 * s)).size)
        assertEquals(PairShape.CIRCLE, whole.lookAt(s).shape)
        assertEquals(second.lookAt(0), whole.lookAt(0))
        val swapped = PairEdits.swap(second, PairSpan(2 * s, 3 * s))
        assertFalse(swapped.lookAt(2 * s).swapped)
        untouched(second, swapped, PairSpan(2 * s, 3 * s))
    }

    @Test fun rimetteAPostoSenzaPerdereIlVolto() {
        val span = PairSpan(2 * s, 4 * s)
        val lost = PairEdits.edit(face, span) { it.copy(x = 1f, y = 1f, size = 4f, first = Framing(.2f, .2f, 3f), split = .2f) }
        val back = PairEdits.reset(lost, span, PairLayout.INSET)
        for (t in times(8 * s, span.start, span.end)) if (t in span) {
            val look = back.lookAt(t)
            assertEquals(listOf(inset.x, inset.y, inset.size), listOf(look.x, look.y, look.size))
            assertEquals(Framing(), look.first)
            assertEquals(.2f, look.split, .00001f)
            assertEquals(face.lookAt(t).other.x, look.other.x, .00001f)
        }
        untouched(face, back, span)
        val line = PairEdits.reset(view(look = halves.copy(tilt = 900f, other = Framing(.1f, .5f, 2f))), PairSpan(0, s), PairLayout.HALVES)
        assertEquals(PairLook(layout = PairLayout.HALVES), line.lookAt(500_000))
    }

    @Test fun tracceLunghe() {
        // dieci minuti di volto seguito: cinquanta modifiche aggiungono solo i loro bordi
        var second = view(*Array(18_000) { PairMove(it * 33_333L, inset.copy(other = Framing(.5f + .2f * sin(it / 9f), .5f, 1.4f))) })
        val clip = clip(second, end = 600 * s)
        repeat(50) { i ->
            val at = (i * 11 + 5) * s + 7
            val views = PairEdits.views(second, clip.span())
            second = PairEdits.show(second, PairEdits.fromHere(views, at).let { it.copy(end = minOf(it.end, at + 4 * s)) }, PairLayout.SECOND, inset)
        }
        assertEquals(18_000 + 200, second.moves.size)
        assertEquals(101, PairEdits.views(second, clip.span()).size)
    }
}
