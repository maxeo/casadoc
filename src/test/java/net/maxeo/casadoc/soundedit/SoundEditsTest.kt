package net.maxeo.casadoc.soundedit

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.webedit.BrowserCommands
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class SoundEditsTest {
    private val a = File("a.mp3")
    private val b = File("b.mp3")
    private val s = 1_000_000L
    private fun piece(id: String, file: File, start: Long, end: Long, total: Long = 60) = SoundPiece(id, file, start * s, end * s, total * s)
    private fun of(vararg p: SoundPiece) = SoundProject(p.toList())
    private fun spans(p: SoundProject) = p.pieces.map { Triple(it.file.name, it.start, it.end) }
    private val whole = of(piece("1", a, 0, 60))

    @Test fun splitsWhereAsked() {
        val p = SoundEdits.split(whole, 12_345_678)
        assertEquals(listOf(Triple("a.mp3", 0L, 12_345_678L), Triple("a.mp3", 12_345_678L, 60 * s)), spans(p))
        assertEquals(60 * s, p.length)
        assertEquals(2, p.pieces.map { it.id }.toSet().size)
        // troppo vicino a un bordo non nasce un pezzo che non si prende in mano
        assertSame(whole, SoundEdits.split(whole, 10_000))
        assertSame(p, SoundEdits.split(p, 12_345_678))
    }

    @Test fun splittingKeepsTheFadesOutside() {
        val p = SoundEdits.split(of(piece("1", a, 0, 60).copy(fadeIn = s, fadeOut = 2 * s, gain = 3f)), 30 * s)
        assertEquals(listOf(s to 0L, 0L to 2 * s), p.pieces.map { it.fadeIn to it.fadeOut })
        assertTrue(p.pieces.all { it.gain == 3f })
    }

    @Test fun keepsOrRemovesASpan() {
        assertEquals(listOf(Triple("a.mp3", 10 * s, 20 * s)), spans(SoundEdits.keep(whole, 10 * s, 20 * s)))
        val cut = SoundEdits.cut(whole, 10 * s, 20 * s)
        assertEquals(listOf(Triple("a.mp3", 0L, 10 * s), Triple("a.mp3", 20 * s, 60 * s)), spans(cut))
        assertEquals(2, cut.pieces.map { it.id }.toSet().size)
        // a cavallo di più pezzi
        val many = of(piece("1", a, 0, 10), piece("2", b, 5, 15), piece("3", a, 30, 40))
        assertEquals(listOf(Triple("a.mp3", 0L, 5 * s), Triple("a.mp3", 35 * s, 40 * s)), spans(SoundEdits.cut(many, 5 * s, 25 * s)))
        // tutto non si può, e gli avanzi di un niente se ne vanno
        assertSame(whole, SoundEdits.cut(whole, 0, 60 * s))
        assertEquals(listOf(Triple("a.mp3", 20 * s, 60 * s)), spans(SoundEdits.cut(whole, 5_000, 20 * s)))
    }

    @Test fun copiesAndPastes() {
        val copied = SoundEdits.span(whole, 50 * s, 55 * s)
        val p = SoundEdits.insert(whole, 10 * s, copied)
        assertEquals(listOf(Triple("a.mp3", 0L, 10 * s), Triple("a.mp3", 50 * s, 55 * s), Triple("a.mp3", 10 * s, 60 * s)), spans(p))
        // due volte, e in fondo: i nomi restano tutti diversi
        val twice = SoundEdits.insert(SoundEdits.insert(p, p.length, copied), 0, copied)
        assertEquals(5, twice.pieces.map { it.id }.toSet().size)
        assertEquals(50 * s, twice.pieces.first().start)
        assertEquals(50 * s, twice.pieces.last().start)
    }

    @Test fun movesTrimsAndRemoves() {
        val p = of(piece("1", a, 0, 10), piece("2", b, 5, 15), piece("3", a, 30, 40))
        assertEquals(listOf("2", "3", "1"), SoundEdits.move(p, "1", 2).pieces.map { it.id })
        assertEquals(listOf("3", "1", "2"), SoundEdits.move(p, "3", 0).pieces.map { it.id })
        assertEquals(listOf("2"), SoundEdits.remove(p, listOf("1", "3")).pieces.map { it.id })
        assertSame(p, SoundEdits.remove(p, listOf("1", "2", "3")))
        val longer = SoundEdits.trim(p, "2", -5 * s, 99 * s).pieces[1]
        assertEquals(0L to 60 * s, longer.start to longer.end)
        val least = SoundEdits.trim(p, "2", 20 * s, null).pieces[1]
        assertEquals(SoundEdits.SHORTEST, least.length)
    }

    @Test fun aFasterPieceIsShorterAndCutsFallInTheRightPlace() {
        val p = SoundEdits.change(of(piece("1", a, 0, 30), piece("2", b, 10, 40)), "1") { it.copy(speed = 1.5f) }
        assertEquals(listOf(0L, 20 * s, 50 * s), p.starts)
        // un istante dell'audio vale una volta e mezza nel file
        assertEquals(listOf(Triple("a.mp3", 0L, 15 * s), Triple("a.mp3", 15 * s, 30 * s), Triple("b.mp3", 10 * s, 40 * s)), spans(SoundEdits.split(p, 10 * s)))
        val cut = SoundEdits.cut(p, 10 * s, 25 * s)
        assertEquals(listOf(Triple("a.mp3", 0L, 15 * s), Triple("b.mp3", 15 * s, 40 * s)), spans(cut))
        assertEquals(35 * s, cut.length)
        assertEquals(listOf(SoundChapter(8 * s, "Uno"), SoundChapter(20 * s, "Due")), SoundChapters.of(p, mapOf(a to listOf(SoundChapter(12 * s, "Uno")), b to listOf(SoundChapter(0, "Due")))))
        // a mezza velocità quello più corto che si prende in mano viene da metà del file
        assertEquals(SoundEdits.SHORTEST / 2, SoundEdits.trim(SoundEdits.change(whole, null) { it.copy(speed = .5f) }, "1", null, 0).pieces[0].end)
    }

    @Test fun aSilenceGoesWhereAskedAndIsNotAnAudioByItself() {
        val p = SoundEdits.insert(whole, 20 * s, listOf(SoundEdits.quiet(3 * s)))
        assertEquals(63 * s, p.length)
        assertEquals(listOf(false, true, false), p.pieces.map { it.quiet })
        assertEquals(setOf(a), p.files)
        assertEquals(listOf(false, true, false), SoundJson.read(SoundJson.write(p)).pieces.map { it.quiet })
        // togliendo il resto non si resta con un silenzio solo
        assertSame(p, SoundEdits.remove(p, listOf(p.pieces[0].id, p.pieces[2].id)))
        assertSame(p, SoundEdits.keep(p, 21 * s, 22 * s))
        // quello che vale per tutto lo salta
        assertEquals(listOf(2f, 1f, 2f), SoundEdits.change(p, null) { it.copy(speed = 2f) }.pieces.map { it.speed })
        assertEquals(listOf(s to 0L, 0L to 0L, 0L to 2 * s), SoundEdits.fades(p, null, s, 2 * s).pieces.map { it.fadeIn to it.fadeOut })
    }

    @Test fun manySpansGoAwayTogether() {
        val p = of(piece("1", a, 0, 10), piece("2", b, 0, 10).copy(speed = 2f), piece("3", a, 20, 30))
        val spans = listOf(0L..s, 4 * s..5 * s, 9 * s..11 * s, 24 * s..25 * s)
        val made = SoundEdits.cutAll(p, spans)
        // uno per volta, dal fondo, viene lo stesso
        assertEquals(spans(spans.foldRight(p) { r, now -> SoundEdits.cut(now, r.first, r.last) }), spans(made))
        assertEquals(made.pieces.size, made.pieces.map { it.id }.toSet().size)
        assertEquals(20 * s, made.length)
        assertSame(p, SoundEdits.cutAll(p, listOf(0L..p.length)))
    }

    @Test fun theBedStaysUnderEveryEdit() {
        val bed = SoundBed(b, 8 * s, at = 5 * s, skip = 2 * s, gain = -12f, fadeIn = s, fadeOut = 2 * s, repeat = true)
        val p = whole.copy(bed = bed)
        val edits = listOf<(SoundProject) -> SoundProject>({ SoundEdits.split(it, 30 * s) }, { SoundEdits.cut(it, s, 2 * s) }, { SoundEdits.keep(it, s, 50 * s) }, { SoundEdits.insert(it, 0, listOf(SoundEdits.quiet(s))) }, { SoundEdits.trim(it, "1", s, null) },
            { SoundEdits.change(it, null) { x -> x.copy(speed = 2f) } }, { SoundEdits.fades(it, null, s, s) }, { SoundEdits.move(it, "1", 0) }, { SoundEdits.cutAll(it, listOf(s..2 * s)) }, { SoundEdits.measured(it, a, 59 * s) }, { SoundJson.read(SoundJson.write(it)) })
        edits.forEachIndexed { i, edit -> assertEquals("$i", bed, edit(p).bed) }
        assertEquals(setOf(a, b), p.files)
        assertEquals(7 * s, SoundEdits.measured(p, b, 7 * s).bed!!.total)
        // ricomincia da capo finché serve: la prima volta senza l'inizio, l'ultima quanto basta
        val t = bed.track(25 * s)!!
        assertEquals(25 * s, t.length)
        assertEquals(listOf(5 * s, 6 * s, 8 * s, 6 * s), t.pieces.map { it.length })
        assertEquals(listOf(0L to 0L, s to 0L, 0L to 0L, 0L to 2 * s), t.pieces.map { it.fadeIn to it.fadeOut })
        // senza ripetere, poi c'è silenzio
        assertEquals(listOf(true to 5 * s, false to 6 * s, true to 14 * s), bed.copy(repeat = false).track(25 * s)!!.pieces.map { it.quiet to it.length })
        assertEquals(null, bed.track(5 * s))
    }

    @Test fun anOldDraftStillOpens() {
        val old = Json.parse("""{"pieces":[{"id":"1","file":"a.mp3","start":0,"end":5000000,"total":9000000,"gain":-3.0,"clean":true,"voice":false,"in":100000,"out":0}]}""")
        assertEquals(SoundPiece("1", a, 0, 5 * s, 9 * s, -3f, clean = true, fadeIn = 100_000), SoundJson.read(old).pieces.single())
    }

    @Test fun knowsWhichPieceIsPlaying() {
        val p = of(piece("1", a, 0, 10), piece("2", b, 5, 15))
        assertEquals(listOf(0, 0, 1, 1, 1), listOf(0, 10 * s - 1, 10 * s, 20 * s, 99 * s).map(p::at))
    }

    @Test fun aMeasuredFileIsAsLongAsItReallyIs() {
        val p = of(piece("1", a, 0, 10), piece("2", a, 20, 60), piece("3", b, 0, 60))
        val now = SoundEdits.measured(p, a, 59_700_000)
        assertEquals(listOf(10 * s, 59_700_000, 60 * s), now.pieces.map { it.end })
        assertEquals(60_200_000L, SoundEdits.measured(p, a, 60_200_000).pieces[1].end)
        assertSame(now, SoundEdits.measured(now, a, 59_700_000))
    }

    @Test fun undoesAndRedoes() {
        val one = SoundEdits.split(whole, 10 * s)
        val h = SoundHistory(whole).add(one).add(one)
        assertEquals(1, h.past.size)
        assertSame(whole, h.undo().now)
        assertSame(one, h.undo().redo().now)
        assertTrue(h.undo().add(SoundEdits.split(whole, 20 * s)).future.isEmpty())
    }

    @Test fun goesThroughJson() {
        val p = of(piece("1", a, 0, 10).copy(gain = -3.5f, clean = true, fadeIn = 500_000), piece("2", b, 5, 15).copy(voice = true, fadeOut = 1))
        assertEquals(p, SoundJson.read(SoundJson.write(p)))
        assertTrue(runCatching { SoundJson.read(SoundJson.write(of())) }.isFailure)
    }

    @Test fun chaptersFollowTheirPieces() {
        val all = mapOf(a to listOf(SoundChapter(0, "uno"), SoundChapter(20 * s, "due"), SoundChapter(40 * s, "tre")))
        fun marks(p: SoundProject) = SoundChapters.of(p, all).map { it.at / s to it.title }
        assertEquals(listOf(0L to "uno", 20L to "due", 40L to "tre"), marks(whole))
        // togliendone un pezzo in mezzo il capitolo resta uno solo, e quelli dopo arrivano prima
        assertEquals(listOf(0L to "uno", 15L to "due", 35L to "tre"), marks(SoundEdits.cut(whole, 5 * s, 10 * s)))
        assertEquals(listOf(0L to "due", 10L to "tre"), marks(SoundEdits.keep(whole, 30 * s, 50 * s)))
        assertEquals(listOf(0L to "tre", 5L to "uno"), marks(of(piece("1", a, 50, 55), piece("2", b, 0, 0), piece("3", a, 0, 10))))
    }

    /** Un comando nuovo si aggiunge anche a quello che il browser sa fare, o si dice perché no. */
    @Test fun theBrowserKnowsEveryCommand() {
        assertEquals(SoundCommands.all.map { it.name }.toSortedSet(), (BrowserCommands.audio + BrowserCommands.audioNot.keys).toSortedSet())
        assertTrue(BrowserCommands.audio.none { it in BrowserCommands.audioNot })
    }
}
