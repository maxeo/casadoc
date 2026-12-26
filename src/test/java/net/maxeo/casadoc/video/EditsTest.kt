package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Test
import java.io.File

class EditsTest {
    private var n = 0
    private val id = { "n${n++}" }
    private val a = File("/v/a.mp4")
    private val b = File("/v/b.mp4")
    private val s = 1_000_000L

    /** Tre pezzi da 6, 5 e 6 secondi; un effetto e una transizione. */
    private fun project() = VideoProject(
        "p", "Vacanze", listOf(
            Clip("c0", a, 10 * s, 16 * s, effects = listOf(Effect(EffectKind.GRAY, 14 * s, 16 * s))),
            Clip("c1", b, 0, 5 * s, transition = Transition(TransitionKind.DISSOLVE, s), sound = ClipSound(gain = -3f)),
            Clip("c2", a, 20 * s, 26 * s, effects = listOf(Effect(EffectKind.SEPIA, 20 * s, 22 * s))),
        ),
        titles = listOf(Title("t", "Ciao", 12 * s, 14 * s)),
        sounds = listOf(Sound("m", File("/m.mp3"), 13 * s, 0, 3 * s)),
    )

    @Test fun pezzoSottoUnIstante() {
        val p = project()
        assertEquals(0, Edits.clipAt(p, 0))
        assertEquals(0, Edits.clipAt(p, 6 * s - 1))
        assertEquals(1, Edits.clipAt(p, 6 * s))
        assertEquals(2, Edits.clipAt(p, p.length))
    }

    @Test fun dividendoOgniParteTieneISuoiEffetti() {
        val p = Edits.split(project(), 5 * s, id)!!
        assertEquals(4, p.clips.size)
        assertEquals(p.length, project().length)
        assertEquals(listOf(Effect(EffectKind.GRAY, 14 * s, 15 * s)), p.clips[0].effects)
        assertEquals(listOf(Effect(EffectKind.GRAY, 15 * s, 16 * s)), p.clips[1].effects)
        assertEquals(15 * s, p.clips[1].start)
        // la transizione resta al suo taglio
        assertNull(p.clips[1].transition)
        assertEquals(TransitionKind.DISSOLVE, p.clips[2].transition?.kind)
    }

    @Test fun vicinoAlBordoNonSiDivide() {
        assertNull(Edits.split(project(), 6 * s - 50_000, id))
        assertNull(Edits.split(project(), 0, id))
    }

    @Test fun eliminandoUnTrattoTestiEMusicaSiSpostano() {
        // dal secondo 2 al 4: dentro il primo pezzo
        val p = Edits.delete(project(), 2 * s, 4 * s)!!
        assertEquals(project().length - 2 * s, p.length)
        assertEquals(listOf(10 * s to 12 * s, 14 * s to 16 * s), p.clips.take(2).map { it.start to it.end })
        assertEquals(10 * s to 12 * s, p.titles.single().let { it.start to it.end })
        assertEquals(11 * s, p.sounds.single().at)
        // l'effetto segue il suo pezzo
        assertEquals(listOf(Effect(EffectKind.GRAY, 14 * s, 16 * s)), p.clips[1].effects)
    }

    @Test fun laTransizioneRestaSoloDoveRestaIlSuoTaglio() {
        // si toglie il tratto a cavallo del primo taglio: il taglio cambia
        val p = Edits.delete(project(), 5 * s, 7 * s)!!
        assertTrue(p.clips.none { it.transition != null })
        // si toglie qualcosa lontano: il taglio resta
        val q = Edits.delete(project(), 13 * s, 14 * s)!!
        assertEquals(TransitionKind.DISSOLVE, q.clips[1].transition?.kind)
        // si toglie la fine del primo pezzo fino al taglio: il taglio non è più lo stesso
        val r = Edits.delete(project(), 5 * s, 6 * s)!!
        assertNull(r.clips[1].transition)
    }

    @Test fun nonSiEliminaTutto() {
        assertNull(Edits.delete(project(), 0, project().length))
    }

    @Test fun copiaEIncolla() {
        val p = project()
        // da metà del primo a metà del secondo: due pezzi, col loro audio e i loro effetti
        val copied = Edits.copy(p, 4 * s, 8 * s)
        assertEquals(2, copied.size)
        assertEquals(listOf(Effect(EffectKind.GRAY, 14 * s, 16 * s)), copied[0].effects)
        assertEquals(-3f, copied[1].sound.gain)
        // il taglio dentro il tratto copiato resta, con la sua transizione
        assertEquals(TransitionKind.DISSOLVE, copied[1].transition?.kind)
        assertNull(Edits.copy(p, 7 * s, 12 * s).first().transition)
        val q = Edits.paste(p, 16 * s, copied, id)
        assertEquals(p.length + 4 * s, q.length)
        assertEquals(5, q.clips.size)
        // incollato dopo l'ultimo pezzo (si era nella sua seconda metà)
        assertEquals(14 * s, q.clips[3].start)
        // incollando prima del secondo pezzo, il suo taglio perde la transizione; il testo dopo si sposta
        val r = Edits.paste(p, 6 * s + 100_000, copied, id)
        assertNull(r.clips[3].transition)
        assertEquals(16 * s, r.titles.single().start)
        assertEquals(17 * s, r.sounds.single().at)
    }

    @Test fun copiandoUnTaglioIntero() {
        val copied = Edits.copy(project(), 0, 11 * s)
        assertEquals(TransitionKind.DISSOLVE, copied[1].transition?.kind)
    }

    @Test fun unEffettoSuPiuPezziVaInOgnuno() {
        val p = Edits.effect(project(), 5 * s, 12 * s, EffectKind.BLUR)
        assertEquals(Effect(EffectKind.BLUR, 15 * s, 16 * s), p.clips[0].effects.single { it.kind == EffectKind.BLUR })
        assertEquals(Effect(EffectKind.BLUR, 0, 5 * s), p.clips[1].effects.single())
        assertEquals(Effect(EffectKind.BLUR, 20 * s, 21 * s), p.clips[2].effects.single { it.kind == EffectKind.BLUR })
        // e nel montaggio si vede come uno solo
        assertEquals(Edits.EffectRun(EffectKind.BLUR, 5 * s, 12 * s), Edits.effectRuns(p).single { it.kind == EffectKind.BLUR })
        // cambiarlo lo cambia tutto
        val q = Edits.changeEffect(p, Edits.EffectRun(EffectKind.BLUR, 5 * s, 12 * s), EffectKind.VIVID)
        assertEquals(Edits.EffectRun(EffectKind.VIVID, 5 * s, 12 * s), Edits.effectRuns(q).single { it.kind == EffectKind.VIVID })
        assertTrue(Edits.effectRuns(q).none { it.kind == EffectKind.BLUR })
        val r = Edits.changeEffect(q, Edits.EffectRun(EffectKind.VIVID, 5 * s, 12 * s), null)
        assertEquals(Edits.effectRuns(project()), Edits.effectRuns(r))
    }

    @Test fun lEffettoRipetutoNonSiDoppia() {
        val p = Edits.effect(Edits.effect(project(), 0, 3 * s, EffectKind.GRAY), 2 * s, 5 * s, EffectKind.GRAY)
        assertEquals(listOf(Effect(EffectKind.GRAY, 10 * s, 16 * s)), p.clips[0].effects)
    }

    @Test fun laTransizioneNonSuperaMetaDelPezzoPiuCorto() {
        val p = Edits.transition(project(), 2, TransitionKind.WIPE, 9 * s)
        assertEquals(5 * s / 2, p.clips[2].transition!!.length)
        assertEquals(project().length, p.length)
        // accorciando un pezzo si accorcia anche lei
        val q = Edits.trim(p, 1, true, 2 * s, 5 * s)
        assertEquals(s, q.clips[2].transition!!.length)
        assertEquals(s, q.clips[1].transition!!.length)
        val gone = Edits.trim(q, 1, true, 150_000, 5 * s)
        assertNull(gone.clips[1].transition)
    }

    @Test fun iBordiSiTrascinanoFinoAlFile() {
        val p = Edits.trim(project(), 1, true, 9 * s, 7 * s)
        assertEquals(7 * s, p.clips[1].end)
        assertEquals(project().length + 2 * s, p.length)
        // testo e musica vengono dopo il pezzo: si spostano con lui
        assertEquals(14 * s, p.titles.single().start)
        assertEquals(15 * s, p.sounds.single().at)
        val q = Edits.trim(project(), 0, false, 0, 20 * s)
        assertEquals(0L, q.clips[0].start)
        val r = Edits.trim(project(), 0, false, 16 * s, 20 * s)
        assertEquals(16 * s - Edits.SHORTEST, r.clips[0].start)
        // gli effetti fuori dal nuovo tratto spariscono
        val t = Edits.trim(project(), 0, true, 13 * s, 20 * s)
        assertTrue(t.clips[0].effects.isEmpty())
    }

    @Test fun unaFotoSiAllunga() {
        val p = VideoProject("p", "x", listOf(Clip("f", File("/f.jpg"), 0, Edits.PHOTO, still = true)))
        assertEquals(10 * s, Edits.trim(p, 0, true, 10 * s, 0).length)
        assertEquals(Edits.MAX_STILL, Edits.trim(p, 0, true, 999 * s, 0).length)
    }

    @Test fun lAudioDiUnTrattoDivideIPezzi() {
        val p = Edits.sound(project(), 2 * s, 4 * s, id) { it.copy(muted = true) }
        assertEquals(5, p.clips.size)
        assertEquals(listOf(false, true, false, false, false), p.clips.map { it.sound.muted })
        assertEquals(project().length, p.length)
    }

    @Test fun separareLeDueRiprese() {
        val p = project().copy(clips = project().clips.mapIndexed { i, c -> if (i == 1) c.copy(second = SecondView(File("/v/c.mp4"), 500_000)) else c })
        val q = Edits.separate(p, 1, newId = id)
        assertEquals(4, q.clips.size)
        assertNull(q.clips[1].second)
        assertEquals(Clip("n0", File("/v/c.mp4"), 500_000, 5_500_000, sound = ClipSound(muted = true)), q.clips[2])
        assertEquals(p.length + 5 * s, q.length)
        assertEquals(18 * s, q.sounds.single().at)
    }

    @Test fun puntiDiModificaESalti() {
        val p = project()
        val points = Edits.points(p)
        assertEquals(listOf(0L, 4 * s, 6 * s, 11 * s, 12 * s, 13 * s, 14 * s, 17 * s), points)
        assertEquals(4 * s, Edits.next(p, 0))
        assertEquals(6 * s, Edits.next(p, 4 * s))
        assertEquals(4 * s, Edits.previous(p, 6 * s))
        assertEquals(0L, Edits.previous(p, 10_000))
        assertEquals(p.length, Edits.next(p, p.length))
        assertEquals(6 * s, Edits.snap(p, 6 * s + 80_000, 100_000))
        assertNull(Edits.snap(p, 6 * s + 300_000, 100_000))
    }

    @Test fun cheCosaCeQui() {
        val p = project()
        val near = Edits.here(p, 6 * s + 200_000)
        assertEquals(Edits.Here.Cut(1, Transition(TransitionKind.DISSOLVE, s)), near.first())
        val at = Edits.here(p, 13 * s + 500_000)
        assertTrue(at.any { it is Edits.Here.Text })
        assertTrue(at.any { it is Edits.Here.Music })
        assertTrue(Edits.here(p, 5 * s).any { it is Edits.Here.Look })
        assertTrue(Edits.here(p, 9 * s).isEmpty())
    }

    @Test fun unTestoInFondoSiLegge() {
        val p = project()
        fun added(at: Long) = Edits.addTitle(p, "x", "Fine", at, 3 * s).titles.last().let { it.start to it.end }
        assertEquals(p.length - 3 * s to p.length, added(p.length))
        // con almeno un secondo davanti resta dov'è il segno
        assertEquals(p.length - 2 * s to p.length, added(p.length - 2 * s))
        assertEquals(4 * s to 7 * s, added(4 * s))
    }

    @Test fun cambiareFileANelProgetto() {
        val p = Edits.relink(project(), a, File("/nuovo/a.mp4"))
        assertEquals(listOf("/nuovo/a.mp4", "/v/b.mp4", "/nuovo/a.mp4"), p.clips.map { it.file.path.replace('\\', '/') })
    }

    @Test fun annullaERipeti() {
        var h = History(project())
        val split = Edits.split(h.now, 3 * s, id)!!
        h = h.add(split)
        assertTrue(h.canUndo)
        h = h.undo()
        assertEquals(project(), h.now)
        assertTrue(h.canRedo)
        h = h.redo()
        assertEquals(split, h.now)
        // uguale non conta
        assertEquals(h, h.add(split))
        h = h.undo().add(project().copy(name = "altro"))
        assertFalse(h.canRedo)
    }
}
