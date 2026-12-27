package net.maxeo.casadoc.video

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

class VoiceTakesTest {
    private val s = 1_000_000L
    private val base = VideoProject("p", "", listOf(Clip("a", File("stanza.mp4"), 0, 20 * s)))
    private fun sound(id: String, track: Int, at: Long, length: Long) = Sound(id, File("$id.m4a"), at, 0, length, track = track)
    private fun VideoProject.track(id: String) = SoundEdits.find(this, id)!!.track

    @Test fun laPrimaTracciaLibera() {
        assertEquals(1, VoiceTakes.add(base, sound("v", 9, 0, 5 * s)).track("v"))
        val p = base.copy(sounds = listOf(sound("m", 1, 0, 6 * s), sound("k", 2, 10 * s, 5 * s)))
        // nella 1 è occupato; nella 2 c'è posto fino a 10 s
        assertEquals(2, VoiceTakes.add(p, sound("v", 1, 5 * s, 5 * s)).track("v"))
        assertEquals(1, VoiceTakes.add(p, sound("v", 1, 6 * s, 5 * s)).track("v"))
        // fra 5 e 11 s sono occupate tutte e due: una nuova
        assertEquals(3, VoiceTakes.add(p, sound("v", 1, 5 * s, 6 * s)).track("v"))
        // in una traccia muta non si sentirebbe
        assertEquals(2, VoiceTakes.add(base.copy(sounds = listOf(sound("m", 1, 0, s)), mutedSounds = setOf(1)), sound("v", 1, 5 * s, s)).track("v"))
    }

    /** Il microfono parte a [mic] µs, il video a [video]; le letture arrivano ogni 40 ms, qualcuna in ritardo. */
    private fun clock(from: Long, mic: Long, video: Long, stuck: Long = 0, readings: Int = 60) = VoiceClock(from, 48_000).apply {
        for (i in 0 until readings) {
            val now = video + i * 40_000L
            // il lettore dice di andare, ma per [stuck] non si muove; e a volte lo si legge tardi
            val late = if (i % 7 == 3) 25_000L else 0L
            video(from + maxOf(0, now - video - stuck), (now + late) * 1000)
            sound((now - mic) * 48 / 1000, now * 1000)
        }
    }

    @Test fun compensaIlRitardo() {
        for ((mic, video, stuck) in listOf(Triple(0L, 350_000L, 0L), Triple(1_000L, 2_400_000L, 180_000L), Triple(90_000L, 90_000L, 60_000L))) {
            val start = clock(7 * s, mic, video, stuck).start()!!
            assertTrue("$start", abs(start - (video + stuck - mic)) < 1_000)
        }
        // la voce detta quando il video era a 7 s resta a 7 s
        val v = VoiceTakes.place(base, sound("v", 1, 0, 0), 7 * s, 350_000, 5 * s, 4 * s)!!
        assertEquals(listOf(7 * s, 350_000L, 5 * s), listOf(v.at, v.start, v.end))
    }

    @Test fun seIlVideoParteprima() {
        val start = clock(0, 500_000, 100_000).start()!!
        assertTrue("$start", abs(start + 400_000) < 1_000)
        val v = VoiceTakes.place(base, sound("v", 1, 0, 0), 0, start, 3 * s, 3 * s)!!
        assertEquals(0, v.start)
        assertEquals(-start, v.at)
    }

    @Test fun ancheBrevissima() {
        // meno di 200 ms di video: basta la prima lettura che si muove
        assertTrue(abs(clock(0, 0, 300_000, readings = 4).start()!! - 300_000) < 30_000)
        assertNull(VoiceClock(0, 48_000).start())
        assertNull(VoiceTakes.place(base, sound("v", 1, 0, 0), 0, 300_000, 310_000, 10_000))
    }

    @Test fun nonPerdeQuelloCheSiEDetto() {
        // il microfono in ritardo ha dato 700 ms in due secondi di video, e il punto calcolato cade oltre: si tiene tutto
        val v = VoiceTakes.place(base, sound("v", 1, 0, 0), 3 * s, 900_000, 700_000, 2 * s)!!
        assertEquals(listOf(3 * s, 0L, 700_000L), listOf(v.at, v.start, v.end))
        assertNull(VoiceTakes.place(base, sound("v", 1, 0, 0), 3 * s, 900_000, 0, 2 * s))
    }

    @Test fun nonVaOltreLaFine() {
        val v = VoiceTakes.place(base, sound("v", 1, 0, 0), 18 * s, 200_000, 4 * s, 2 * s)!!
        assertEquals(20 * s, v.until)
        assertTrue(VoiceTakes.ended(base, 20 * s) && VoiceTakes.ended(base, 19_960_000) && !VoiceTakes.ended(base, 12 * s))
    }

    @Test fun rifareSostituisceEUnAnnullaToglieTutto() {
        val p = base.copy(sounds = listOf(sound("m", 1, 0, 20 * s)))
        val first = History(p).let { it.replace(null, VoiceTakes.add(it.now, sound("v1", 1, 2 * s, 3 * s))) }
        assertEquals(2, first.now.track("v1"))
        val again = first.replace("v1", VoiceTakes.add(first.now, sound("v2", 1, 2 * s, 4 * s), "v1"))
        assertEquals(listOf("m", "v2"), again.now.sounds.map { it.id })
        assertEquals(2, again.now.track("v2"))
        assertEquals(p, again.undo().now)
        assertFalse(again.undo().canUndo)
        assertEquals(again.now, again.undo().redo().now)
        // senza quella che si rifà non resta una traccia vuota
        assertEquals(p, VoiceTakes.without(first.now, "v1"))
    }

    @Test fun dopoUnAltraModificaRifareEUnPassoSuo() {
        val first = History(base).add(VoiceTakes.add(base, sound("v1", 1, 0, 3 * s)))
        val louder = first.add(SoundEdits.change(first.now, "v1") { it.copy(gain = 3f) })
        val again = louder.replace("v1", VoiceTakes.add(louder.now, sound("v2", 1, 0, 3 * s), "v1"))
        assertEquals(louder.now, again.undo().now)
    }
}
