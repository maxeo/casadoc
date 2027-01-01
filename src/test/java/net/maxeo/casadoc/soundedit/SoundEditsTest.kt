package net.maxeo.casadoc.soundedit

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
