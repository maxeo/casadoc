package net.maxeo.casadoc.camera

import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.SecondView
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class RecordingTest {
    @Test fun orientamentoNelleQuattroPosizioni() {
        val positions = listOf(0, 90, 180, 270)
        assertEquals(listOf(90, 0, 270, 180), positions.map { recordingRotation(90, it, false) })
        assertEquals(listOf(270, 0, 90, 180), positions.map { recordingRotation(270, it, true) })
        assertEquals(listOf(0, 270, 180, 90), positions.map { recordingRotation(0, it, false) })
    }

    @Test fun laSecondaParteDopo() {
        val files = listOf(File("video.mp4"), File("video_2.mp4"))
        val clip = recordedClip(files, 50_000_123, listOf(2_000_000_000L, 2_042_700_000L), EffectKind.GRAY,
            PairLayout.INSET, .27f, .29f, true)
        assertEquals(files.first(), clip.file)
        assertEquals(0L, clip.start)
        assertEquals(50_000_123L, clip.length)
        assertEquals(SecondView(files.last(), -42_700, PairLayout.INSET, .27f, .29f, true), clip.second)
        assertEquals(listOf(Effect(EffectKind.GRAY, 0, clip.end)), clip.effects)
    }

    @Test fun laudioCominciaPrimaDelleImmagini() {
        val files = listOf(File("video.mp4"), File("video_2.mp4"))
        val clip = recordedClip(files, 5_000_000, listOf(2_000_000_000L, 2_042_700_000L), null, PairLayout.INSET, .27f, .29f, false, listOf(142_500, 0))
        assertEquals(142_500L, clip.start)
        assertEquals(-185_200L, clip.second!!.offset)
    }

    @Test fun laSecondaPartePrimaOSenzaMisura() {
        assertEquals(29_500L, secondOffset(9_000_029_500_000L, 9_000_000_000_000L))
        assertEquals(0L, secondOffset(10_000L, 10_000L))
        assertEquals(0L, secondOffset(0, 4_000_000L))
        assertEquals(0L, secondOffset(4_000_000L, 0))
    }

    @Test fun singolaSenzaEffetto() {
        val clip = recordedClip(listOf(File("solo.mp4")), 1_000_000, emptyList(), null, PairLayout.SECOND, .8f, .2f, true)
        assertNull(clip.second)
        assertTrue(clip.effects.isEmpty())
    }

    @Test fun ilPiccoDelMicrofonoNonEsceDallaScala() {
        assertEquals(0f, amplitude(0), 0f)
        assertEquals(.5f, amplitude(16384), .0001f)
        assertEquals(1f, amplitude(32768), 0f)
    }
}
