package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.view.text.Cue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Scritte con stile e sottotitoli. */
class TitlesTest {
    private val s = 1_000_000L
    private val file = File("a.mp4")
    private val plain = VideoProject("0a", "Mare", listOf(Clip("c", file, 0, 10 * s)), titles = listOf(Title("t", "Ciao", 0, 2 * s)))
    private val styled = TitleStyle(1.4f, 0xFFD400, TitleBack.BOX, false, TitleAlign.LEFT)
    private var n = 0
    private fun id() = "n${n++}"

    private fun written(p: VideoProject) = Json.write(VideoProjects.write(p))

    @Test fun aPlainTextIsTheSameFileAsBefore() {
        val o = written(plain)
        for (name in listOf("style", "caption")) assertFalse(name, "\"$name\"" in o)
        // lo stile di sempre non si scrive
        assertEquals(o, written(plain.copy(titles = listOf(plain.titles[0].copy(style = TitleStyle())))))
        assertEquals(emptyList<String>(), ProjectNeeds.of(plain))
        assertNull(TitleStyle().orNull())
    }

    @Test fun styleAndCaptionAreDeclaredAndReadBack() {
        for (title in listOf(plain.titles[0].copy(style = styled), plain.titles[0].copy(caption = true), plain.titles[0].copy(style = TitleStyle(color = 0)))) {
            val p = plain.copy(titles = listOf(title))
            assertEquals(listOf("montaggio-2"), ProjectNeeds.of(p))
            assertFalse(ExportPlan.plainCut(p))
            assertEquals(p, VideoProjects.read(Json.parse(written(p))))
            val document = VideoDocument.write(p, mapOf(file to "file-0"), emptyList())
            assertEquals(title, VideoProjects.read(Json.parse(written(p))).titles.single())
            assertTrue("\"titles\"" in Json.write(document))
        }
    }

    @Test fun unknownOrWildValuesFallBack() {
        val text = written(plain.copy(titles = listOf(plain.titles[0].copy(style = styled))))
            .replace("\"box\"", "\"neon\"").replace("\"LEFT\"", "\"spiral\"").replace("\"BOX\"", "\"neon\"").replace("1.4", "90")
        val style = checkNotNull(VideoProjects.read(Json.parse(text)).titles.single().style)
        assertEquals(TitleStyle.SIZE.endInclusive, style.size)
        assertEquals(TitleBack.SHADOW, style.back)
        assertEquals(0xFFD400, style.color)
    }

    @Test fun cuesBecomeTextsAtTheBottom() {
        val cues = listOf(Cue(4_000, 5_500, "seconda"), Cue(1_000, 2_000, "prima"), Cue(6_000, -1, "senza fine"), Cue(7_000, -1, "ultima"),
            Cue(9_950, 20_000, "troppo corta"), Cue(12_000, 13_000, "oltre la fine"), Cue(8_000, 30_000, "sborda"))
        val made = Captions.from(plain, cues, ::id)
        assertEquals(listOf("prima", "seconda", "senza fine", "ultima", "sborda"), made.map { it.text })
        assertEquals(listOf(1 * s to 2 * s, 4 * s to 5_500_000L, 6 * s to 7 * s, 7 * s to 8 * s, 8 * s to 10 * s), made.map { it.start to it.end })
        assertTrue(made.all { it.caption && it.y == Captions.Y && it.style == null })
        // i nuovi prendono lo stile di quelli che ci sono già
        val again = Captions.from(plain.copy(titles = Captions.style(plain.copy(titles = made), styled).titles), cues, ::id)
        assertTrue(again.all { it.style == styled })
    }

    @Test fun styleAndRemoveTouchOnlyCaptions() {
        val p = plain.copy(titles = plain.titles + Captions.from(plain, listOf(Cue(1_000, 2_000, "a"), Cue(3_000, 4_000, "b")), ::id))
        val changed = Captions.style(p, styled)
        assertEquals(listOf(null, styled, styled), changed.titles.map { it.style })
        assertEquals(plain.titles, Captions.remove(changed).titles)
    }

    @Test fun tooManyDoNotFitInADocument() {
        fun with(count: Int) = plain.copy(titles = (0 until count).map { Title("id-$it", "Una battuta abbastanza normale numero $it", 0, s, caption = true) })
        assertTrue(Captions.fits(with(1_000)))
        assertFalse(Captions.fits(with(20_000)))
    }

    @Test fun readsAnOldEncoding() {
        val srt = File.createTempFile("sub", ".srt")
        try {
            srt.writeBytes("1\r\n00:00:01,000 --> 00:00:02,500\r\nPerché così\r\n".toByteArray(charset("windows-1252")))
            val cue = Captions.read(srt).single()
            assertEquals("Perché così", cue.text)
            assertEquals(1_000L to 2_500L, cue.start to cue.end)
        } finally {
            srt.delete()
        }
    }

    @Test fun cuttingKeepsTheStyle() {
        val p = plain.copy(titles = listOf(Title("t", "Ciao", 4 * s, 6 * s, style = styled, caption = true)))
        val cut = checkNotNull(Edits.delete(p, 1 * s, 2 * s))
        assertEquals(styled to true, cut.titles.single().let { it.style to it.caption })
    }
}
