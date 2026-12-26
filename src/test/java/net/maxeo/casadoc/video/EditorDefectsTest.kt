package net.maxeo.casadoc.video

import net.maxeo.casadoc.camera.SecondShot
import net.maxeo.casadoc.camera.recordedClips
import org.junit.Assert.*
import org.junit.Test
import java.io.File

/** Difetti trovati nella revisione dell'editor: ogni prova dice il comportamento giusto. */
class EditorDefectsTest {
    private var n = 0
    private val id = { "n${n++}" }
    private val s = 1_000_000L
    private val a = File("/v/a.mp4")
    private val b = File("/v/b.mp4")

    @Test fun ilBordoSiCalcolaDallInizioDelGesto() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s, effects = listOf(Effect(EffectKind.GRAY, 7 * s, 9 * s)))),
            titles = listOf(Title("t", "Fine", 7 * s, 9 * s)))
        // accorciando effetto e testo se ne vanno; lo stesso gesto riportato indietro parte da p e li ritrova
        val short = Edits.trim(p, 0, true, 5 * s, 10 * s)
        assertTrue(short.titles.isEmpty() && short.clips.single().effects.isEmpty())
        assertEquals(p, Edits.trim(p, 0, true, 10 * s, 10 * s))
    }

    @Test fun accorciandoInFondoIlTestoNonPassaAlPezzoDopo() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s), Clip("d", b, 0, 10 * s)), listOf(Title("t", "uno", 7 * s, 9 * s), Title("u", "due", 12 * s, 14 * s)))
        assertEquals(listOf(Title("u", "due", 7 * s, 9 * s)), Edits.trim(p, 0, true, 5 * s, 10 * s).titles)
    }

    @Test fun riallungandoLInizioITestiSeguonoLImmagine() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 2 * s, 10 * s)), listOf(Title("t", "Ciao", 3 * s, 5 * s)), listOf(Sound("m", b, 0, 0, 8 * s)))
        val q = Edits.trim(p, 0, false, 0, 10 * s)
        assertEquals(5 * s to 7 * s, q.titles.single().let { it.start to it.end })
        assertEquals(0L, q.sounds.single().at)
    }

    @Test fun accorciandoLaMusicaNonResteraPiuLungaDelVideo() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 20 * s)), sounds = listOf(Sound("m", b, 0, 0, 20 * s)))
        val q = Edits.trim(p, 0, true, 10 * s, 20 * s)
        val end = q.sounds.maxOfOrNull { it.at + it.end - it.start } ?: 0
        assertTrue("musica fino a $end, video ${q.length}", end <= q.length)
    }

    @Test fun togliendoLInizioITestiSeguonoLImmagine() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s)), titles = listOf(Title("t", "Ciao", 5 * s, 7 * s)))
        val deleted = Edits.delete(p, 0, 2 * s)!!
        val trimmed = Edits.trim(p, 0, false, 2 * s, 10 * s)
        assertEquals(deleted.clips.single().start, trimmed.clips.single().start)
        assertEquals(deleted.titles, trimmed.titles)
    }

    @Test fun pezzoCortoAllInizioDelFile() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 60_000), Clip("d", b, 0, s)))
        Edits.trim(p, 0, false, 10_000, s)
    }

    @Test fun ilPezzoCortoSiCreaEliminando() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s)))
        val q = Edits.delete(p, 60_000, 5 * s)!!
        assertTrue(q.clips.all { it.length >= Edits.SHORTEST })
    }

    private fun pair(offset: Long, start: Long = 0, end: Long = 5 * s) = Clip("c", a, start, end, second = SecondView(b, offset))

    @Test fun laSecondaRipresaDuraQuantoLaPrima() {
        for (c in listOf(pair(0), pair(-300_000), pair(200_000), pair(-2 * s), pair(9 * s), pair(-9 * s), pair(0, 3 * s, 8 * s), recordedClips(a, 5 * s, 2_000_000_000L, 0, null, PairLook(PairLayout.INSET, .7f, .3f), null,
            listOf(SecondShot(b, 2_300_000_000L, 7_000_000_000L, 0, fromStart = true, toEnd = true))).single())) {
            for (length in listOf(0L, 2 * s, 5 * s, 20 * s)) {
                val x = SecondSpan.of(c, length)!!
                assertEquals("$c $length", c.length, x.lead + x.shown + x.tail)
                assertTrue("$x", x.lead >= 0 && x.shown >= 0 && x.tail >= 0 && x.from >= 0 && (length == 0L || x.to <= length))
                // l'istante mostrato è quello giusto
                if (x.shown > 0) assertEquals(c.start + x.lead + c.second!!.offset, x.from)
            }
        }
        assertNull(SecondSpan.of(Clip("c", a, 0, s), s))
    }

    @Test fun doveLaSecondaMancaALungoSiVedeSoloLaPrima() {
        // partita 0,3 s dopo: il primo fotogramma resta fermo, la disposizione non cambia
        val late = SecondSpan.of(pair(-300_000), 5 * s)!!
        assertFalse(late.missing(0))
        // interrotta a 2 s su 5
        val short = SecondSpan.of(pair(0), 2 * s)!!
        assertFalse(short.missing(s))
        assertTrue(short.missing(3 * s))
        assertTrue(SecondSpan.of(pair(9 * s), 5 * s)!!.missing(0))
    }

    @Test fun ilFileDiRicambioDeveAndareBene() {
        val video = SourceInfo(1920, 1080, 0, 8_000_000, false, true)
        val song = SourceInfo(0, 0, 0, 0, false, true)
        val p = VideoProject("p", "", listOf(pair(0), Clip("f", File("/f.jpg"), 0, s, still = true)), sounds = listOf(Sound("m", File("/m.mp3"), 0, 0, 4 * s)))
        assertTrue(Edits.replaces(p, a, video, 5 * s, false))
        assertFalse(Edits.replaces(p, a, video, 4 * s, false))
        assertFalse(Edits.replaces(p, a, song, 5 * s, false))
        assertFalse(Edits.replaces(p, a, video, 5 * s, true))
        assertFalse(Edits.replaces(p, a, null, 0, false))
        assertTrue(Edits.replaces(p, b, video, s, false))
        assertTrue(Edits.replaces(p, File("/f.jpg"), video, 0, true))
        assertTrue(Edits.replaces(p, File("/m.mp3"), song, 4 * s, false))
        assertFalse(Edits.replaces(p, File("/m.mp3"), song, s, false))
    }

    @Test fun siTrovaESiTogliequelloCheManca() {
        val m = File("/m.mp3")
        val p = VideoProject("p", "", listOf(Clip("x", a, 0, 5 * s), Clip("c", a, 0, 5 * s, second = SecondView(b, 0))), sounds = listOf(Sound("m", m, 8 * s, 0, s)))
        assertNull(Edits.firstMissing(p, emptySet()))
        assertEquals(5 * s, Edits.firstMissing(p, setOf(b, m)))
        assertEquals(b, Edits.missingAt(p, 6 * s, setOf(b, m)))
        assertEquals(m, Edits.missingAt(p, 8 * s, setOf(m)))
        assertNull(Edits.missingAt(p, s, setOf(b, m)))
        assertTrue(Edits.removeMissing(p, 6 * s, b)!!.clips.none { it.second != null })
        assertTrue(Edits.removeMissing(p, 8 * s, m)!!.sounds.isEmpty())
        assertEquals(1, Edits.removeMissing(p, s, a)!!.clips.size)
    }

    @Test fun ripetiEAnnullaConTanteModifiche() {
        var h = History(VideoProject("p", "0"))
        repeat(150) { h = h.add(VideoProject("p", "${it + 1}")) }
        repeat(100) { h = h.undo() }
        repeat(100) { h = h.redo() }
        assertEquals("150", h.now.name)
    }

    @Test fun salvatoERiletto() {
        val p = VideoProject("abc", "Prova «è»", listOf(Clip("c", a, 0, 5 * s, second = SecondView(b, -300_000, PairLook(), listOf(PairMove(s, PairLook(x = .2f)))),
            effects = listOf(Effect(EffectKind.FILM, 0, s)), sound = ClipSound(-3f, true, true, true)),
            Clip("d", b, 0, 5 * s, transition = Transition(TransitionKind.WIPE, s))), listOf(Title("t", "x", 0, s)), listOf(Sound("m", a, 0, 0, s)))
        assertEquals(p, VideoProjects.read(VideoProjects.write(p)))
    }

    @Test fun laMusicaSiSposta() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s)), sounds = listOf(Sound("m", b, 9 * s, 0, s)))
        assertEquals(Sound("m", b, 0, 0, 10 * s), Edits.placeSound(p, "m", 0, 60 * s).sounds.single())
        assertEquals(Sound("m", b, 4 * s, 0, 6 * s), Edits.placeSound(p, "m", 4 * s, 60 * s).sounds.single())
        // più corta del video: tutta, e basta
        assertEquals(Sound("m", b, 0, 0, 3 * s), Edits.placeSound(p, "m", 0, 3 * s).sounds.single())
    }

    @Test fun separandoLaSecondaNonSuperaIlSuoFile() {
        val c = Clip("c", File("/v/a.mp4"), 0, 4_000_000, second = SecondView(File("/v/b.mp4"), 0))
        val p = VideoProject("p", "", listOf(c))
        assertEquals(2_000_000L, Edits.separate(p, 0, 2_000_000) { "n" }.clips[1].end)
        assertEquals("dove la seconda non c'è non si separa", p, Edits.separate(p.copy(clips = listOf(c.copy(start = 3_000_000))), 0, 2_000_000) { "n" }.copy(clips = p.clips))
    }

    @Test fun ilRicambioPiuCortoAccorciaIlPezzo() {
        val a = File("/v/a.mp4")
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 5_000_000)))
        assertEquals(4_910_000L, Edits.relink(p, a, File("/v/b.mp4"), 4_910_000).clips[0].end)
    }

    @Test fun correggereUnTestoCortoNonLoCancella() {
        val whole = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s)), listOf(Title("t", "Ciao", 4 * s, 7 * s)))
        val p = Edits.trim(whole, 0, true, 4 * s + 400_000, 10 * s)
        val t = Edits.editTitle(p, "t", "Ciao!", null).titles.single()
        assertEquals("Ciao!" to 4 * s + 400_000, t.text to t.end)
        assertEquals("la durata scelta conta", 6 * s, Edits.editTitle(whole, "t", "Ciao", 2 * s).titles.single().end)
    }

    @Test fun separandoGliEffettiRestanoAncheSullaSeconda() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 4 * s, second = SecondView(b, 500_000), effects = listOf(Effect(EffectKind.GRAY, 1 * s, 2 * s)))))
        assertEquals(listOf(Effect(EffectKind.GRAY, 1_500_000, 2_500_000)), Edits.separate(p, 0, 10 * s) { "n" }.clips[1].effects)
    }

    @Test fun unaPanoramicaNonSuperaIl4K() {
        fun plan(w: Int, h: Int) = ExportPlan.of(VideoProject("p", "", listOf(Clip("f", File("/f.jpg"), 0, s, still = true))), { SourceInfo(w, h, 0, 8_000_000, false, false) }, false)!!
        assertEquals(3840 to 800, plan(12000, 2500).let { it.width to it.height })
        assertEquals(2880 to 2160, plan(4000, 3000).let { it.width to it.height })
    }

    @Test fun laMusicaCheFinivaColVideoSiRiallungaConLui() {
        val m = File("/v/m.m4a")
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 10 * s)), sounds = listOf(Sound("m", m, 0, 0, 10 * s)))
        val short = Edits.trim(p, 0, true, 6 * s, 10 * s)
        assertEquals(10 * s, Edits.trim(short, 0, true, 10 * s, 10 * s) { 30 * s }.sounds.single().end)
        assertEquals("non oltre il suo file", 8 * s, Edits.trim(short, 0, true, 10 * s, 10 * s) { 8 * s }.sounds.single().end)
        val early = p.copy(sounds = listOf(Sound("m", m, 0, 0, 3 * s)))
        assertEquals("una che finiva prima resta com'è", 3 * s, Edits.trim(early, 0, true, 12 * s, 12 * s) { 30 * s }.sounds.single().end)
    }

    @Test fun togliendoIlPrimoPezzoLaCanzoneTieneIlSuoAttacco() {
        val p = VideoProject("p", "", listOf(Clip("c", a, 0, 2 * s), Clip("d", b, 0, 8 * s)), sounds = listOf(Sound("m", File("/v/m.m4a"), 0, 0, 10 * s)))
        assertEquals(listOf(0L, 0L, 8 * s), Edits.delete(p, 0, 2 * s)!!.sounds.single().let { listOf(it.at, it.start, it.end) })
    }
}
