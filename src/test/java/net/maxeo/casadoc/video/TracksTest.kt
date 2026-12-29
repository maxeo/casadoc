package net.maxeo.casadoc.video

import net.maxeo.casadoc.format.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TracksTest {
    private val s = 1_000_000L
    private val room = File("stanza.mp4")
    private val face = File("volto.mp4")
    private val song = File("musica.mp3")
    private var n = 0
    private val id = { "n${n++}" }

    private fun clip(id: String, length: Long) = Clip(id, room, 0, length)
    private fun over(id: String, track: Int, at: Long, length: Long, look: PairLook = PairLook()) = Overlay(id, face, at, 0, length, look = look, track = track)
    private fun sound(id: String, track: Int, at: Long, length: Long) = Sound(id, song, at, 0, length, track = track)
    private val base = VideoProject("p", "", listOf(clip("a", 20 * s)))
    private fun VideoProject.over(vararg all: Overlay) = copy(overlays = all.toList())
    private fun VideoProject.heard(vararg all: Sound) = copy(sounds = all.toList())
    private fun VideoProject.places() = sounds.associate { it.id to (it.track to it.at..it.until) }

    @Test fun lettere() {
        assertEquals(listOf("A", "B", "C", "Z", "AA", "AB", "BA"), listOf(0, 1, 2, 25, 26, 27, 52).map(Tracks::letter))
    }

    @Test fun ognunaHaLeSueRegole() {
        val p = base.over(over("x", 1, 0, 5 * s), over("y", 2, 2 * s, 5 * s))
        assertEquals(p, OverlayEdits.settle(p))
        assertEquals("y", OverlayEdits.at(p, 3 * s)!!.id)
        assertEquals("x", OverlayEdits.at(p, 3 * s, 1)!!.id)
        // nascosta, si sceglie quella che si vede
        assertEquals("x", OverlayEdits.at(Tracks.hide(p, 2, true), 3 * s)!!.id)
        // nella B è occupato fino a 5: si ferma al bordo; in una nuova ci sta dov'è
        assertEquals(1 to 5 * s, OverlayEdits.move(p, "y", 3 * s, 1).overlays.first { it.id == "y" }.let { it.track to it.at })
        assertEquals(3 to 3 * s, OverlayEdits.move(p, "y", 3 * s, 3).overlays.first { it.id == "y" }.let { it.track to it.at })
        assertEquals(OverlayEdits.Landing(5 * s, 10 * s), OverlayEdits.landing(p, -1, "y", 1, 3 * s))
        assertEquals(OverlayEdits.Landing(3 * s, 8 * s), OverlayEdits.landing(p, -1, "y", 3, 3 * s))
        // il bordo si ferma solo contro i vicini della sua traccia
        assertEquals(10 * s, OverlayEdits.trim(p, "x", true, 10 * s, 30 * s).overlays.first { it.id == "x" }.until)
    }

    @Test fun nessunLimite() {
        val p = base.over(*Array(40) { over("o$it", it + 1, 0, 5 * s) }).heard(*Array(40) { sound("s$it", it + 1, 0, 5 * s) })
        assertEquals(p, Tracks.compact(OverlayEdits.settle(p)))
        assertEquals(40, p.flattened().first().overs.size)
        assertEquals("AO", Tracks.letter(Tracks.last(p)))
        assertEquals(p, VideoProjects.read(Json.parse(Json.write(VideoProjects.write(p)))))
    }

    @Test fun leVuoteSpariscono() {
        val p = base.over(over("x", 3, 0, s), over("y", 5, 0, s)).heard(sound("m", 2, 0, s), sound("k", 4, 0, s))
            .copy(hiddenSecond = true, hiddenTracks = setOf(4, 5), mutedTracks = setOf(1, 3, 4), mutedSounds = setOf(1, 4))
        val q = Tracks.compact(p)
        // la B resta, vuota, con quello che aveva
        assertEquals(listOf(2, 3), q.overlays.map { it.track })
        assertEquals(listOf(1, 2), q.sounds.map { it.track })
        assertTrue(q.hiddenSecond)
        assertEquals(setOf(3), q.hiddenTracks)
        assertEquals(setOf(1, 2), q.mutedTracks)
        assertEquals(setOf(2), q.mutedSounds)
        assertSame(q, Tracks.compact(q))
    }

    @Test fun diAInUnaTracciaNuova() {
        val p = base.copy(clips = listOf(clip("a", 20 * s), clip("b", 4 * s))).over(over("x", 1, 0, 20 * s))
        assertNull(OverlayEdits.toSecond(p, 1, 2 * s, 1))
        val q = OverlayEdits.toSecond(p, 1, 2 * s, 2)!!
        assertEquals(2 to 2 * s, OverlayEdits.find(q, "b")!!.let { it.track to it.at })
        assertEquals("b", OverlayEdits.find(q, "b")!!.id)
        assertEquals(p, OverlayEdits.toFirst(q, "b", 20 * s))
    }

    @Test fun laRipresaADueCamereOccupaSoloLaB() {
        val p = base.copy(clips = listOf(clip("a", 20 * s).copy(second = SecondView(face, 0)))).over(over("x", 1, 0, s), over("y", 2, 0, s))
        assertEquals(listOf("y"), OverlayEdits.settle(p).overlays.map { it.id })
        assertFalse(Tracks.restsOnFirst(p, p.overlays[1]))
        assertNull(Tracks.below(OverlayEdits.settle(p), 2, 0))
    }

    @Test fun quandoCambiaATuttiSeguono() {
        val p = base.over(over("x", 1, 10 * s, 2 * s), over("y", 2, 11 * s, 2 * s))
        assertEquals(listOf(8 * s, 9 * s), Edits.delete(p, 2 * s, 4 * s)!!.overlays.map { it.at })
    }

    @Test fun gliAudioNonSiSovrappongono() {
        val p = SoundEdits.add(base.heard(sound("m", 1, 0, 10 * s)), sound("k", 1, 5 * s, 3 * s))
        assertEquals(mapOf("m" to (1 to 0L..10 * s), "k" to (2 to 5 * s..8 * s)), p.places())
        assertEquals(1, SoundEdits.add(p, sound("z", 9, 12 * s, 2 * s)).sounds.last().track)
        // nella prima non c'è posto fino a 10; più in là della fine del video non va
        assertEquals(1 to 10 * s..13 * s, SoundEdits.move(p, "k", 1, 4 * s).places()["k"])
        assertEquals(2 to 17 * s..20 * s, SoundEdits.move(p, "k", 2, 30 * s).places()["k"])
        assertEquals(p, SoundEdits.move(p.heard(sound("m", 1, 0, 18 * s), sound("k", 2, 0, 5 * s)), "k", 1, 0).let { p })
        // spostando la musica dall'inizio si ferma dove comincia la seguente
        val row = base.heard(sound("m", 1, 4 * s, 2 * s), sound("k", 1, 10 * s, 2 * s))
        assertEquals(1 to 0L..10 * s, SoundEdits.place(row, "m", 0, 60 * s).places()["m"])
        assertEquals(2 to 11 * s..20 * s, SoundEdits.place(row, "m", 11 * s, 60 * s).places()["m"])
        assertEquals(1 to 4 * s..10 * s, SoundEdits.trim(row, "m", true, 60 * s, 60 * s).places()["m"])
        assertEquals(listOf(4 * s..5 * s, 5 * s..6 * s), SoundEdits.split(row, "m", 5 * s, id)!!.sounds.take(2).map { it.at..it.until })
        assertNull(SoundEdits.split(row, "m", 4 * s, id))
    }

    @Test fun gliAudioDiPrimaSiDividonoSenzaPerderne() {
        val p = base.heard(sound("m", 1, 0, 20 * s), sound("k", 1, 5 * s, 3 * s), sound("z", 1, 9 * s, 3 * s))
        val q = SoundEdits.settle(p)
        assertEquals(mapOf("m" to 1, "k" to 2, "z" to 2), q.sounds.associate { it.id to it.track })
        assertEquals(p, q.copy(sounds = q.sounds.map { it.copy(track = 1) }))
    }

    @Test fun ritagliConPiuPezzi() {
        val p = base.over(over("x", 1, 2 * s, 4 * s), over("y", 2, 4 * s, 4 * s), over("z", 1, 12 * s, 2 * s))
        val flat = p.flattened()
        assertEquals(listOf(0L..2 * s, 2 * s..8 * s, 8 * s..12 * s, 12 * s..14 * s, 14 * s..20 * s), flat.map { it.clip.start..it.clip.end })
        assertEquals(listOf(emptyList(), listOf("x", "y"), emptyList(), listOf("z"), emptyList()), flat.map { f -> f.overs.map { it.id } })
        // da solo resta la seconda ripresa di prima
        assertNull(flat[1].clip.second)
        assertEquals(face, flat[3].clip.second!!.file)
        // nascosta la C, sotto la B è come se non ci fosse
        val hidden = Tracks.hide(p, 2, true).visible().flattened()
        assertEquals(listOf(emptyList(), listOf("x"), emptyList(), listOf("z"), emptyList()), hidden.map { f -> f.overs.map { it.id } })
    }

    @Test fun nascosteEMute() {
        val p = base.over(over("x", 1, 0, s), over("y", 2, 0, s)).heard(sound("m", 1, 0, s), sound("k", 2, 0, s))
        val q = Tracks.muteSound(Tracks.mute(Tracks.hide(p, 2, true), 1, true), 1, true).visible()
        assertEquals(listOf(true, false), q.overlays.map { it.sound.muted })
        assertEquals(listOf("k"), q.sounds.map { it.id })
        // il riquadro sopra B resta un riquadro anche se A è nascosta: sotto non c'è il nero
        val dark = p.copy(hiddenFirst = true).visible()
        assertEquals(listOf(PairLayout.INSET, PairLayout.INSET), dark.overlays.map { it.look.layout })
        assertEquals("x", Tracks.below(p, 2, 0)!!.id)
        assertNull(Tracks.below(p, 1, 0))
    }

    /** Una B e un audio: il file è quello della 0.4.10, byte per byte. */
    @Test fun ilFileDiPrimaNonCambia() {
        val p = base.over(over("x", 1, 0, s)).heard(sound("m", 1, 0, s)).copy(hiddenSecond = true)
        val text = Json.write(VideoProjects.write(p))
        for (field in listOf("track", "Tracks", "mutedSounds")) assertFalse(field, field in text)
        val full = Tracks.muteSound(p.over(over("x", 1, 0, s), over("y", 2, 0, s)).heard(sound("m", 1, 0, s), sound("k", 2, 0, s))
            .copy(hiddenTracks = setOf(2), mutedTracks = setOf(1)), 2, true)
        val back = VideoProjects.write(full)
        assertEquals(full, VideoProjects.read(Json.parse(Json.write(back))))
        assertTrue("\"track\":2" in Json.compact(back))
        assertTrue("\"hiddenTracks\":[2]" in Json.compact(back))
        assertEquals(listOf("tracce"), VideoDocument.requires(full))
        assertEquals(emptyList<String>(), VideoDocument.requires(p))
        // un numero senza senso vale come se non ci fosse
        val odd = Json.compact(back).replace("\"track\":2", "\"track\":-7")
        assertEquals(listOf(1, 1), VideoProjects.read(Json.parse(odd)).overlays.map { it.track })
    }

    @Test fun saltiEQuelloCheCeQui() {
        val p = base.over(over("x", 1, 2 * s, 4 * s), over("y", 2, 3 * s, 4 * s)).heard(sound("m", 1, 9 * s, s))
        assertEquals(listOf(0, 2, 3, 6, 7, 9, 10, 20).map { it * s }, Edits.points(p))
        assertEquals(listOf("y", "x"), Edits.here(p, 4 * s).filterIsInstance<Edits.Here.Over>().map { it.overlay.id })
    }
}
