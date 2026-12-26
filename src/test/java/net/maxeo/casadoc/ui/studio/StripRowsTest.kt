package net.maxeo.casadoc.ui.studio

import net.maxeo.casadoc.ui.studio.StripRows.Kind
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class StripRowsTest {
    private val f = File("a.mp4")
    private fun project(video: List<Int>, sounds: List<Int> = emptyList()) = VideoProject("p", "", listOf(Clip("a", f, 0, 9_000_000)),
        overlays = video.mapIndexed { i, t -> Overlay("o$i", f, 0, 0, 1_000_000, track = t) }, sounds = sounds.mapIndexed { i, t -> Sound("s$i", f, 0, 0, 1_000_000, track = t) })
    private fun StripRows.names() = all.map { "${it.kind.name.first()}${it.track}" + if (it.fresh) "+" else "" }

    @Test fun conDueTracceEComePrima() {
        val rows = StripRows.of(project(listOf(1)), false)
        assertEquals(listOf(TOP, TOP + 52, TOP + 104, TOP + 140), rows.all.map { it.top })
        assertEquals(StripRows.window(false), rows.bottom)
        assertEquals(rows.all, StripRows.of(project(emptyList()), false).all)
        assertEquals(StripRows.window(true), StripRows.of(project(emptyList()), true).bottom)
    }

    @Test fun ordine() {
        assertEquals(listOf("V0", "V1", "V2", "V3", "F0", "S1", "S2", "L0"), StripRows.of(project(listOf(1, 2, 3), listOf(1, 2)), false).names())
    }

    @Test fun ilPostoPerUnaNuova() {
        val p = project(listOf(1, 2, 2), listOf(1, 2))
        fun fresh(held: Held, of: VideoProject = p) = StripRows.of(of, false, held).all.filter { it.fresh }.map { it.kind to it.track }
        assertEquals(listOf(Kind.VIDEO to 3), fresh(Held(0, null)))
        assertEquals(listOf(Kind.VIDEO to 3), fresh(Held(-1, "o1")))
        assertEquals(listOf(Kind.SOUND to 3), fresh(Held(-1, "s0", true)))
        // da solo nell'ultima tornerebbe dov'era; dalla B invece si sale
        assertEquals(emptyList<Any>(), fresh(Held(-1, "s1", true)))
        assertEquals(emptyList<Any>(), fresh(Held(-1, "o1"), project(listOf(1, 2))))
        assertEquals(listOf(Kind.VIDEO to 2), fresh(Held(-1, "o0"), project(listOf(1))))
    }

    @Test fun sottoIlDito() {
        val rows = StripRows.of(project(listOf(1, 2), listOf(1)), false)
        assertNull(rows.at(5f))
        assertEquals(0, rows.at(TOP + 10f)!!.track)
        assertEquals(2, rows.at(TOP + 110f)!!.track)
        assertEquals(2, rows.nearest(900f, Held(0, null))!!.track)
        assertEquals(Kind.SOUND, rows.nearest(0f, Held(-1, "s0", true))!!.kind)
    }

    @Test fun quellaSceltaSiVede() {
        val rows = StripRows.of(project(List(6) { it + 1 }), false)
        val window = StripRows.window(false)
        val last = rows.video(6)!!
        val scroll = rows.reveal(last, 0f, window)
        assertTrue(last.top - scroll >= TOP && last.bottom - scroll <= window)
        assertEquals(scroll, rows.reveal(last, scroll, window), 0f)
        assertEquals(0f, rows.reveal(rows.video(0)!!, scroll, window), 0f)
    }
}
