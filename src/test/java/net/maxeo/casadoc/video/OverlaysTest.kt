package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class OverlaysTest {
    private val s = 1_000_000L
    private val room = File("stanza.mp4")
    private val face = File("volto.mp4")
    private var n = 0
    private val id = { "n${n++}" }

    private fun clip(id: String, file: File, start: Long, end: Long, transition: Transition? = null) = Clip(id, file, start, end, transition = transition)
    private fun over(id: String, at: Long, length: Long, start: Long = 0, look: PairLook = PairLook()) = Overlay(id, face, at, start, start + length, look = look)
    private fun project(vararg clips: Clip, overlays: List<Overlay> = emptyList()) = VideoProject("p", "", clips.toList(), overlays = overlays)
    private fun VideoProject.spans() = overlays.map { it.id to it.at..it.until }

    private val inLine = project(clip("a", room, 0, 38 * s), clip("b", face, 0, 38 * s))

    @Test fun ilVoltoSopraLaStanzaInUnTocco() {
        val p = OverlayEdits.toSecond(inLine, 1)!!
        assertEquals(listOf("a"), p.clips.map { it.id })
        assertEquals(38 * s, p.length)
        // sotto, a 0:38, non c'è più video: torna indietro finché ci sta tutto
        assertEquals(Overlay("b", face, 0, 0, 38 * s), p.overlays.single())
        val flat = p.flattened().single()
        assertEquals(38 * s, flat.clip.length)
        assertEquals(SecondView(face, 0, effects = emptyList()), flat.clip.second)
        assertEquals(inLine, OverlayEdits.toFirst(p, "b", 38 * s))
        assertEquals(setOf(room, face), p.files.toSet())
    }

    @Test fun restaDoveSiVedevaSeSottoCEVideo() {
        val p = project(clip("a", room, 0, 5 * s), clip("b", face, 2 * s, 4 * s), clip("c", room, 5 * s, 20 * s))
        val q = OverlayEdits.toSecond(p, 1)!!
        assertEquals(listOf("b" to 5 * s..7 * s), q.spans())
        assertEquals(20 * s, q.length)
        // più lungo di tutta A parte da zero, e quello che avanza non si perde
        val long = OverlayEdits.toSecond(project(clip("a", room, 0, 5 * s), clip("b", face, 0, 9 * s)), 1)!!
        assertEquals(listOf("b" to 0L..9 * s), long.spans())
        assertEquals(5 * s, long.flattened().sumOf { it.clip.length })
        assertEquals(long, Edits.fit(long))
    }

    @Test fun nonSiPuoSpostareTutto() {
        assertNull(OverlayEdits.toSecond(project(clip("a", room, 0, 5 * s)), 0))
        val pair = clip("b", room, 0, 3 * s).copy(second = SecondView(face, 0))
        assertNull(OverlayEdits.toSecond(project(clip("a", room, 0, 5 * s), pair), 1))
        // su B c'è già un pezzo per tutta la durata: non c'è posto
        assertNull(OverlayEdits.toSecond(project(clip("a", room, 0, 3 * s), clip("b", face, 0, 3 * s), overlays = listOf(over("o", 0, 3 * s))), 1))
    }

    @Test fun scritteEAudioSeguonoIlPezzo() {
        val p = project(clip("a", room, 0, 10 * s), clip("b", face, 0, 4 * s)).copy(
            titles = listOf(Title("t", "volto", 11 * s, 12 * s), Title("u", "stanza", 0, s)), sounds = listOf(Sound("m", File("m.mp3"), 0, 0, 14 * s)))
        val q = OverlayEdits.toSecond(p, 1)!!
        assertEquals(listOf("b" to 6 * s..10 * s), q.spans())
        assertEquals(setOf("t" to 7 * s, "u" to 0L), q.titles.map { it.id to it.start }.toSet())
        assertEquals(10 * s, q.sounds.single().end)
    }

    @Test fun inquadraturaAndataERitorno() {
        val track = FramingTrack(Framing(.4f, .5f, 2f), listOf(FramingMove(s, Framing(.6f, .5f, 1.5f))))
        val b = clip("b", face, 0, 4 * s).copy(framing = track, effects = listOf(Effect(EffectKind.SEPIA, s, 2 * s)), sound = ClipSound(-3f, voice = true))
        val p = project(clip("a", room, 0, 10 * s), b)
        val q = OverlayEdits.toSecond(p, 1)!!
        assertEquals(track.at(500_000), q.overlays.single().lookAt(500_000).other)
        assertEquals(b, OverlayEdits.toFirst(q, "b", 10 * s).clips[1])
    }

    @Test fun duePezziNonSiSovrappongono() {
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(over("x", 2 * s, 3 * s), over("y", 10 * s, 3 * s)))
        assertEquals(5 * s, OverlayEdits.move(p, "y", 3 * s).overlays[1].at)
        assertEquals(7 * s, OverlayEdits.move(p, "x", 8 * s).overlays[0].at)
        // oltre la metà del vicino passa dall'altra parte
        assertEquals(listOf("y", "x"), OverlayEdits.move(p, "x", 12 * s).overlays.map { it.id })
        assertEquals(0, OverlayEdits.move(p, "x", -s).overlays[0].at)
        // in fondo può avanzare, ma un po' si deve vedere
        assertEquals(20 * s - Edits.SHORTEST, OverlayEdits.move(p, "y", 40 * s).overlays[1].at)
        assertEquals(16 * s, OverlayEdits.paste(p, over("z", 0, 3 * s), 16 * s, id)!!.overlays[2].at)
    }

    @Test fun unaRipresaADueCamereOccupaB() {
        val pair = clip("b", room, 0, 5 * s).copy(second = SecondView(face, 0))
        val p = project(clip("a", room, 0, 5 * s), pair, clip("c", room, 0, 5 * s), overlays = listOf(over("x", 0, 2 * s)))
        assertEquals(3 * s, OverlayEdits.move(p, "x", 6 * s).overlays[0].at)
        assertEquals(10 * s, OverlayEdits.move(p, "x", 8 * s).overlays[0].at)
        // la ripresa arriva dopo, sotto un pezzo che avanzava: vince lei
        val late = OverlayEdits.settle(project(clip("a", room, 0, 5 * s), pair, clip("c", room, 0, 5 * s), overlays = listOf(over("x", 3 * s, 9 * s))))
        assertEquals(listOf(3 * s..5 * s, 10 * s..12 * s), late.overlays.map { it.at..it.until })
        assertEquals(7 * s, late.overlays[1].start)
    }

    @Test fun bordi() {
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(over("x", 2 * s, 3 * s), over("y", 10 * s, 3 * s, start = 6 * s)))
        // dall'inizio l'immagine resta ferma, e ci si ferma al vicino
        OverlayEdits.trim(p, "y", false, 8 * s, 30 * s).overlays[1].let { assertEquals(12 * s..13 * s, it.at..it.until); assertEquals(8 * s, it.start) }
        OverlayEdits.trim(p, "y", false, 0, 30 * s).overlays[1].let { assertEquals(5 * s..13 * s, it.at..it.until); assertEquals(s, it.start) }
        assertEquals(10 * s, OverlayEdits.trim(p, "x", true, 40 * s, 30 * s).overlays[0].until)
        assertEquals(4 * s, OverlayEdits.trim(p, "x", true, 40 * s, 4 * s).overlays[0].end)
        assertEquals(Edits.SHORTEST, OverlayEdits.trim(p, "x", true, 0, 30 * s).overlays[0].length)
        // una foto si allunga anche all'indietro, e i suoi movimenti restano al loro istante
        val look = PairLook(x = .2f)
        val photo = Overlay("f", File("f.jpg"), 5 * s, 0, 3 * s, true, moves = listOf(PairMove(s, look)))
        OverlayEdits.trim(project(clip("a", room, 0, 20 * s), overlays = listOf(photo)), "f", false, -2 * s, 0).overlays[0].let {
            assertEquals(3 * s..8 * s, it.at..it.until)
            assertEquals(0, it.start)
            assertEquals(3 * s, it.moves.single().at)
        }
    }

    @Test fun divisione() {
        val o = over("x", 2 * s, 4 * s, start = s).copy(effects = listOf(Effect(EffectKind.GRAY, 2 * s, 4 * s)), moves = listOf(PairMove(3 * s, PairLook(x = .1f))))
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(o))
        val q = OverlayEdits.split(p, "x", 4 * s, id)!!
        assertEquals(listOf(2 * s..4 * s, 4 * s..6 * s), q.overlays.map { it.at..it.until })
        assertEquals(listOf(Effect(EffectKind.GRAY, 2 * s, 3 * s)), q.overlays[0].effects)
        assertEquals(listOf(Effect(EffectKind.GRAY, 3 * s, 4 * s)), q.overlays[1].effects)
        for (t in 2 * s until 6 * s step 100_000) OverlayEdits.at(q, t)!!.let { assertEquals(o.lookAt(o.start + t - o.at), it.lookAt(it.start + t - it.at)) }
        assertNull(OverlayEdits.split(p, "x", 2 * s + 10, id))
        assertNull(OverlayEdits.split(p, "x", 9 * s, id))
    }

    @Test fun quandoCambiaABSegueLaSuaImmagine() {
        val p = project(clip("a", room, 0, 10 * s), clip("c", room, 10 * s, 20 * s), overlays = listOf(over("x", s, 2 * s), over("y", 4 * s, 4 * s), over("z", 12 * s, 2 * s)))
        val cut = Edits.delete(p, 5 * s, 6 * s)!!
        assertEquals(listOf(s..3 * s, 4 * s..5 * s, 5 * s..7 * s, 11 * s..13 * s), cut.overlays.map { it.at..it.until })
        assertEquals(2 * s, cut.overlays[2].start)
        assertEquals(cut.overlays.size, cut.overlays.map { it.id }.toSet().size)
        // incollando in mezzo, quello che viene dopo si sposta
        assertEquals(listOf(s, 4 * s, 15 * s), Edits.paste(p, 9 * s, listOf(clip("n", room, 0, 3 * s)), id).overlays.map { it.at })
        // accorciando la fine di A un pezzo che avanza resta intero
        val tail = Edits.trim(p, 1, true, 13 * s, 20 * s)
        assertEquals(listOf(s..3 * s, 4 * s..8 * s, 12 * s..14 * s), tail.overlays.map { it.at..it.until })
        assertEquals(p.overlays, Edits.trim(tail, 1, true, 20 * s, 20 * s).overlays)
        // riallungando l'inizio del primo pezzo B resta sulla sua immagine
        val later = project(clip("a", room, 3 * s, 10 * s), overlays = listOf(over("x", 0, 2 * s)))
        assertEquals(3 * s, Edits.trim(later, 0, false, 0, 10 * s).overlays[0].at)
    }

    @Test fun riordino() {
        val p = project(clip("a", room, 0, 4 * s), clip("b", face, 0, 2 * s), clip("c", room, 4 * s, 9 * s))
        assertEquals(listOf("b", "a", "c"), OverlayEdits.reorder(p, 1, s).clips.map { it.id })
        assertEquals(listOf("a", "c", "b"), OverlayEdits.reorder(p, 1, 11 * s).clips.map { it.id })
        assertSame(p, OverlayEdits.reorder(p, 1, 5 * s))
        // il pezzo di B che stava sopra resta
        val q = OverlayEdits.reorder(p.copy(overlays = listOf(over("x", 4 * s, 2 * s))), 1, s)
        assertEquals(1, q.overlays.size)
    }

    /** Che cosa si vede di A all'istante [t]: file, istante del file, effetti e transizione. */
    private fun seen(p: VideoProject, t: Long): List<Any?> {
        val i = Edits.clipAt(p, t)
        return listOf(p.clips[i].file, p.clips[i].start + t - p.starts[i], ClipLooks(p, i).at(t - p.starts[i]))
    }

    @Test fun doveBNonCENonCambiaNiente() {
        val a = clip("a", room, s, 9 * s).copy(effects = listOf(Effect(EffectKind.SEPIA, 2 * s, 6 * s)), framing = FramingTrack(Framing(.4f, .5f, 2f), emptyList()))
        val c = clip("c", room, 0, 6 * s, Transition(TransitionKind.DISSOLVE, 2 * s))
        // uno finisce dentro la dissolvenza, uno sta a cavallo di un taglio, uno è attaccato al vicino
        val overs = listOf(over("x", 3 * s, 4 * s + 300_000), over("y", 7 * s + 330_000, 2 * s, start = s), over("z", 9 * s + 330_000, 9 * s))
        val p = project(a, c, overlays = overs)
        val plain = p.copy(overlays = emptyList())
        assertEquals(plain.clips, plain.flattened().map { it.clip })
        val flat = p.flattened()
        assertEquals(p.length, flat.sumOf { it.clip.length })
        assertTrue(flat.all { it.clip.length >= Edits.SHORTEST })
        var at = 0L
        for (f in flat) {
            // le transizioni si calcolano sul pezzo intero: tagliandolo non si accorciano
            for (t in at until at + f.clip.length step 33_333) {
                assertEquals(seen(plain, t), listOf(f.clip.file, f.clip.start + t - at, ClipLooks(p, f.index).at(t - p.starts[f.index])))
                val o = OverlayEdits.at(p, t)
                if (o != null) assertEquals("$t", o.id, f.over?.id)
                f.clip.second?.let { second ->
                    val over = f.over!!
                    val file = f.clip.start + t - at
                    assertEquals(over.start + t - over.at, file + second.offset)
                    assertEquals(over.lookAt(file + second.offset), second.lookAt(file))
                }
            }
            if (f.over == null) assertNull(f.clip.second)
            assertEquals(p.clips[f.index].framing, f.clip.framing)
            at += f.clip.length
        }
    }

    @Test fun ritagliTroppoCortiNonSiFanno() {
        val p = project(clip("a", room, 0, 10 * s), clip("c", room, 0, 10 * s), overlays = listOf(over("x", 50_000, 2 * s), over("y", 2 * s + 90_000, s), over("z", 10 * s - 40_000, s)))
        val flat = p.flattened()
        assertEquals(20 * s, flat.sumOf { it.clip.length })
        assertTrue(flat.toString(), flat.all { it.clip.length >= Edits.SHORTEST })
        assertEquals(listOf("x", "y", null, "z", "z", null), flat.map { it.over?.id })
    }

    @Test fun striscieNascoste() {
        val swapped = PairLook(swapped = true)
        val pair = clip("b", room, 0, 5 * s).copy(second = SecondView(face, 0, swapped, listOf(PairMove(s, PairLook(PairLayout.HALVES)))))
        val p = project(clip("a", room, 0, 5 * s), pair, overlays = listOf(over("x", 0, 2 * s, look = swapped)))
        assertSame(p, p.visible())
        p.copy(hiddenSecond = true).visible().let { q ->
            assertTrue(q.flattened().all { it.over == null })
            assertEquals(PairLayout.FIRST, q.clips[1].second!!.lookAt(0).layout)
            assertEquals(PairLayout.FIRST, q.clips[1].second!!.lookAt(2 * s).layout)
        }
        p.copy(hiddenFirst = true).visible().let { q ->
            assertEquals(PairLayout.SECOND, q.overlays[0].look.layout)
            assertEquals(PairLayout.HALVES, q.clips[1].second!!.lookAt(2 * s).layout)
        }
        assertTrue(p.copy(mutedFirst = true).visible().clips.all { it.sound.muted })
        assertFalse(ExportPlan.plainCut(project(clip("a", room, 0, 5 * s)).copy(hiddenFirst = true)))
        assertNotNull(project(clip("a", room, 0, 5 * s)).asRecorded)
        assertNull(project(clip("a", room, 0, 5 * s)).copy(mutedFirst = true).asRecorded)
    }

    @Test fun doveCade() {
        assertEquals(OverlayEdits.Landing(false, 0, 38 * s), OverlayEdits.landing(inLine, 1, null, false, 38 * s))
        assertEquals(OverlayEdits.Landing(true, 38 * s, 38 * s), OverlayEdits.landing(inLine, 0, null, true, 30 * s))
        assertNull(OverlayEdits.landing(project(clip("a", room, 0, 5 * s)), 0, null, false, 0))
    }

    @Test fun effettiDiB() {
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(over("x", 2 * s, 4 * s, start = s)))
        val on = OverlayEdits.effect(p, "x", 0, 4 * s, EffectKind.GRAY)
        assertEquals(listOf(Effect(EffectKind.GRAY, s, 3 * s)), on.overlays[0].effects)
        assertEquals(p, OverlayEdits.effect(on, "x", 0, 20 * s, EffectKind.GRAY, false))
        assertEquals(emptyList<Effect>(), on.clips[0].effects)
    }

    @Test fun fileMancantiEModifichePrimaEDopo() {
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(over("x", 2 * s, 4 * s)))
        assertEquals(2 * s, Edits.firstMissing(p, setOf(face)))
        assertEquals(face, Edits.missingAt(p, 3 * s, setOf(face)))
        assertNull(Edits.missingAt(p, 7 * s, setOf(face)))
        assertTrue(Edits.removeMissing(p, 3 * s, face)!!.overlays.isEmpty())
        assertEquals(File("n.mp4"), Edits.relink(p, face, File("n.mp4")).overlays[0].file)
        assertEquals(listOf(0, 2 * s, 6 * s, 20 * s), Edits.points(p))
        assertTrue(Edits.here(p, 3 * s).single() is Edits.Here.Over)
    }

    @Test fun iMovimentiSiModificanoComeQuelliDiUnaRipresa() {
        val o = over("x", 2 * s, 4 * s, start = s)
        val span = PairSpan(2 * s, 4 * s)
        val moved: Overlay = PairEdits.show(o, span, PairLayout.SECOND, o.look)
        assertEquals(PairLayout.INSET, moved.lookAt(s).layout)
        assertEquals(PairLayout.SECOND, moved.lookAt(3 * s).layout)
        assertEquals(PairLayout.INSET, moved.lookAt(4 * s).layout)
        assertEquals(PairEdits.show(SecondView(face, 0), span, PairLayout.SECOND, o.look).moves, moved.moves)
    }

    @Test fun mascheraSfumata() {
        val g = PairGeometry(16f / 9)
        val look = PairLook(x = .5f, y = .5f, size = .5f, shape = PairShape.CIRCLE, feather = .5f, opacity = .8f)
        assertTrue(look.soft)
        assertEquals(.8f, g.cover(look, PairPoint(.5f, .5f), .001f), .001f)
        assertEquals(0f, g.cover(look, PairPoint(.95f, .5f), .001f), .001f)
        // a metà della sfumatura copre la metà
        assertEquals(.4f, g.cover(look, PairPoint(.5f, .5f - .25f + .0625f), .001f), .01f)
        val halves = PairLook(PairLayout.HALVES, feather = .4f, opacity = .3f)
        assertEquals(.5f, g.cover(halves, PairPoint(.5f, .3f), .001f), .001f)
        assertEquals(1f, g.cover(halves, PairPoint(.2f, .3f), .001f), .001f)
        assertEquals(0f, g.cover(halves.copy(swapped = true), PairPoint(.2f, .3f), .001f), .001f)
        val half = PairLook().interpolate(PairLook(feather = 1f, opacity = 0f), .5f)
        assertEquals(.5f to .5f, half.feather to half.opacity)
        assertFalse(PairLook(PairLayout.SECOND, opacity = .5f).soft)
    }

    @Test fun siSalvaESiRilegge() {
        val look = PairLook(shape = PairShape.CIRCLE, feather = .25f, opacity = .5f)
        val p = project(clip("a", room, 0, 20 * s).copy(second = SecondView(face, 0, effects = listOf(Effect(EffectKind.BLUR, 0, s)))), clip("c", room, 0, 20 * s),
            overlays = listOf(Overlay("x", face, 22 * s, s, 5 * s, false, look, listOf(PairMove(2 * s, look.copy(x = .1f))), ClipSound(-3f, clean = true), listOf(Effect(EffectKind.SEPIA, s, 2 * s))),
                Overlay("f", File("f.jpg"), 30 * s, 0, 3 * s, true))).copy(hiddenSecond = true, mutedFirst = true)
        assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
        // un progetto di prima, senza i campi nuovi
        val old = VideoProjects.write(project(clip("a", room, 0, s))).without("overlays").without("hiddenFirst").without("hiddenSecond").without("mutedFirst")
        assertEquals(project(clip("a", room, 0, s)), VideoProjects.read(old))
    }

    @Test fun gliEffettiDiUnPezzoDiB() {
        val a = clip("a", room, 0, 20 * s).copy(effects = listOf(Effect(EffectKind.GRAY, 0, 20 * s)))
        val p = project(a, overlays = listOf(over("x", 2 * s, 4 * s, start = s)))
        // solo il tratto che cade sul pezzo, coi tempi del suo file; A resta com'è
        val q = OverlayEdits.effect(p, "x", s, 4 * s, Effect(EffectKind.GLOW, 0, 0, .4f))
        assertEquals(listOf(Effect(EffectKind.GLOW, s, 3 * s, .4f)), q.overlays.single().effects)
        assertEquals(p.clips, q.clips)
        assertEquals(.4f, OverlayEdits.effectOver(q, "x", 2 * s, 4 * s, EffectKind.GLOW)!!.amount)
        assertNull(OverlayEdits.effectOver(q, "x", 2 * s, 5 * s, EffectKind.GLOW))
        // la stessa forza lì accanto si unisce, un'altra no
        assertEquals(1, OverlayEdits.effect(q, "x", 4 * s, 6 * s, Effect(EffectKind.GLOW, 0, 0, .4f)).overlays[0].effects.size)
        assertEquals(2, OverlayEdits.effect(q, "x", 3 * s, 6 * s, Effect(EffectKind.GLOW, 0, 0, .9f)).overlays[0].effects.size)
        // un aspetto pronto prende il posto dell'altro
        val sepia = OverlayEdits.choose(q, "x", 2 * s, 6 * s, Effect(EffectKind.SEPIA, 0, 0))
        val vivid = OverlayEdits.choose(sepia, "x", 2 * s, 6 * s, Effect(EffectKind.VIVID, 0, 0, .5f))
        assertEquals(setOf(EffectKind.GLOW, EffectKind.VIVID), vivid.overlays[0].effects.map { it.kind }.toSet())
        assertEquals(q, OverlayEdits.removeEffect(vivid, "x", 2 * s, 6 * s, EffectKind.VIVID))
        assertEquals(p, OverlayEdits.effect(p, "manca", s, 4 * s, Effect(EffectKind.GLOW, 0, 0)))
    }

    @Test fun trattiDegliEffettiDiB() {
        val x = over("x", 2 * s, 10 * s, start = s).copy(effects = listOf(Effect(EffectKind.SEPIA, 2 * s, 9 * s)))
        val p = project(clip("a", room, 0, 8 * s), overlays = listOf(x))
        val run = OverlayEdits.effectRuns(p).single()
        // si ferma dove finisce A
        assertEquals(listOf(3 * s, 8 * s), listOf(run.start, run.end))
        assertEquals("x", run.over)
        assertTrue(Edits.effectRuns(p).isEmpty())
        assertTrue(3 * s in Edits.points(p))
        assertEquals(listOf(run), Edits.here(p, 4 * s).filterIsInstance<Edits.Here.Look>().map { it.run })
        assertTrue(Edits.here(p, 2 * s).none { it is Edits.Here.Look })
    }

    @Test fun ilColoreSiToglieAChiStaDavanti() {
        assertEquals(1, PairLook().front)
        assertEquals(0, PairLook(swapped = true).front)
        assertEquals(1, PairLook(PairLayout.SECOND, swapped = true).front)
        assertNull(PairLook(PairLayout.FIRST).front)
        assertNull(PairLook(PairLayout.HALVES).front)

        val key = Effect(EffectKind.KEY, 0, 20 * s, key = ColorKey(0x00B140))
        val gray = Effect(EffectKind.GRAY, 0, 20 * s)
        val p = project(clip("a", room, 0, 20 * s).copy(effects = listOf(key, gray)), overlays = listOf(over("x", 2 * s, 4 * s).copy(effects = listOf(key.copy(end = 4 * s)))))
        val under = p.flattened().single { it.over != null }.clip
        // sotto B, ad A non si toglie niente
        assertEquals(listOf(EffectKind.GRAY), under.effects.map { it.kind })
        assertEquals(listOf(EffectKind.KEY), under.second!!.effects!!.map { it.kind })
        assertTrue(ClipLooks.baked(under, under.effects))
        assertFalse(ClipLooks.baked(p.clips[0], listOf(gray)))
        // tornando su A non ha più niente sotto
        assertTrue(OverlayEdits.toFirst(p, "x").clips.first { it.id == "x" }.effects.isEmpty())
    }

    @Test fun effettiDiBSiSalvanoInteri() {
        val all = listOf(Effect(EffectKind.COLOR, 0, s, .7f, ColorTuning(-.2f, .3f, 1f, -1f)), Effect(EffectKind.KEY, s, 2 * s, key = ColorKey(0x0A00FF, .1f, .9f, 0f)), Effect(EffectKind.GRAIN, 0, s, .25f))
        val p = project(clip("a", room, 0, 5 * s).copy(second = SecondView(face, 0, effects = all)), clip("c", room, 0, 9 * s), overlays = listOf(over("x", 6 * s, 4 * s).copy(effects = all)))
        assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
    }

    @Test fun annullaERifaiUnEffettoDiB() {
        val p = project(clip("a", room, 0, 20 * s), overlays = listOf(over("x", 2 * s, 4 * s)))
        val q = OverlayEdits.choose(p, "x", 2 * s, 6 * s, Effect(EffectKind.KEY, 0, 0))
        val h = History(p).add(q)
        assertEquals(p, h.undo().now)
        assertEquals(q, h.undo().redo().now)
    }
}
