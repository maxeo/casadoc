package net.maxeo.casadoc.studio

import net.maxeo.casadoc.format.Json
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.SoundEdits
import net.maxeo.casadoc.video.VideoProject
import net.maxeo.casadoc.video.VideoProjects
import net.maxeo.casadoc.video.sound.DuckCurve
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Chi si ascolta per abbassare la musica, e chi si abbassa. */
class DuckVoicesTest {
    private val s = 1_000_000L
    private val room = File("stanza.mp4")
    private val face = File("volto.mp4")
    private val said = File("voce.m4a")
    private val song = Sound("m", File("musica.mp3"), 0, 0, 10 * s)
    private val voice = Sound("v", said, 3 * s, s, 4 * s, duck = false, track = 2, recorded = true)
    private val base = VideoProject("p", "", listOf(Clip("a", room, 0, 10 * s)), sounds = listOf(song, voice))
    private val first = listOf(VoicePiece(room, 0, 10 * s))

    @Test fun siAscoltanoLeVociRegistrateENonLaMusica() {
        assertEquals(listOf(first, listOf(VoicePiece(said, 0, 3 * s, true), VoicePiece(said, s, 4 * s))), DuckCurves.voices(base))
        assertEquals(listOf(first), DuckCurves.voices(base.copy(sounds = listOf(song, voice.copy(recorded = false)))))
        // i vuoti fra due voci della stessa traccia, e quello che avanza oltre la fine
        val two = DuckCurves.voices(base.copy(sounds = listOf(voice.copy(id = "w", at = 8 * s), voice)))[1]
        assertEquals(listOf(3 * s, 3 * s, 2 * s, 2 * s), two.map { it.end - it.start })
        assertEquals(listOf(true, false, true, false), two.map { it.muted })
    }

    @Test fun quelleMuteNonContano() {
        assertEquals(listOf(first), DuckCurves.voices(base.copy(mutedSounds = setOf(2))))
        assertEquals(2, DuckCurves.voices(base.copy(mutedSounds = setOf(1))).size)
        assertTrue(DuckCurves.voices(base.copy(mutedFirst = true))[0].single().muted)
        val over = base.copy(overlays = listOf(Overlay("o", face, s, 0, 2 * s, sound = ClipSound(muted = true))))
        assertTrue(DuckCurves.voices(over)[1].all { it.muted })
        assertEquals(2, DuckCurves.voices(over.copy(mutedTracks = setOf(1))).size)
    }

    @Test fun unaVoceNonSiAbbassaMai() {
        val curves = DuckCurves(DuckCurve(s, FloatArray(10) { .2f }))
        assertEquals(.2f, curves.of(song)(2 * s), 0f)
        assertEquals(1f, curves.of(song.copy(duck = false))(2 * s), 0f)
        // nemmeno in un file che lo chiede
        assertEquals(1f, curves.of(voice.copy(duck = true))(2 * s), 0f)
    }

    @Test fun nelFileSoloSeServe() {
        fun text(p: VideoProject) = Json.write(VideoProjects.write(p))
        val plain = base.copy(sounds = listOf(song))
        for (word in listOf("recorded", "clean", "\"voice\"")) assertFalse(word, word in text(plain).substringAfter("\"sounds\""))
        assertEquals(plain, VideoProjects.read(Json.parse(text(plain))))
        val full = base.copy(sounds = listOf(song.copy(clean = true), voice.copy(clean = true, voice = true)))
        assertEquals(full, VideoProjects.read(Json.parse(text(full))))
    }

    @Test fun divisaRestaUnaVoce() {
        val parts = SoundEdits.split(base.copy(sounds = listOf(voice.copy(clean = true))), "v", 4 * s) { "w" }!!.sounds
        assertTrue(parts.size == 2 && parts.all { it.recorded && it.clean })
    }
}
