package net.maxeo.casadoc.studio

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Edits
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Sound
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CancellationException
import kotlin.math.abs

/**
 * L'esportazione vera, coi file messi in `/data/local/tmp/studio` (fatti con ffmpeg sul PC). I video fatti restano in `files/studio-out`
 * dell'app, da controllare sul PC con ffprobe e coi fotogrammi.
 */
@RunWith(AndroidJUnit4::class)
class MontageDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    // i campioni vanno copiati qui (run-as): da /data/local/tmp il lettore dei metadati di sistema non può leggerli
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private var n = 0

    private fun f(name: String) = File(samples, name).also { assumeTrue("manca $name", it.canRead()) }
    private fun clip(name: String, from: Long, to: Long, vararg effects: Effect, transition: Transition? = null, sound: ClipSound = ClipSound(), second: SecondView? = null, still: Boolean = false) =
        Clip("c${n++}", f(name), from, to, still, second, effects.toList(), transition, sound)

    private fun export(name: String, p: VideoProject, light: Boolean = false, cancelAt: Int = -1): File {
        File(out, "$name.mp4").delete()
        var cancel: Progress? = null
        val progress = Progress { done, _, _ -> if (cancelAt in 0..done.toInt()) cancel?.cancel() }
        cancel = progress
        val started = System.currentTimeMillis()
        val made = MontageExport(context, sources, p.copy(name = name), light, out).run(progress)
        Log.i("StudioTest", "$name: ${made.length()} byte in ${System.currentTimeMillis() - started} ms")
        val length = sources.length(made)
        assertTrue("$name dura $length invece di ${p.length}", abs(length - p.length) < 300_000)
        return made
    }

    @Test fun montaggioMisto() {
        val p = VideoProject("m", "", listOf(
            clip("portrait.mp4", 0, 3 * s, Effect(EffectKind.SEPIA, 2 * s, 3 * s)),
            clip("land.mp4", s, 4 * s, transition = Transition(TransitionKind.DISSOLVE, s)),
            clip("rot90.mp4", 0, 2 * s, transition = Transition(TransitionKind.WIPE, s)),
            clip("fps60.mp4", s, 3 * s, Effect(EffectKind.GRAY, 1_500_000, 2_500_000), transition = Transition(TransitionKind.BLACK, s)),
            clip("mono44.mp4", 0, 2 * s, sound = ClipSound(gain = 6f), transition = Transition(TransitionKind.FLASH, s)),
            clip("noaudio.mp4", 0, 2 * s, Effect(EffectKind.BLUR, 0, 2 * s), transition = Transition(TransitionKind.STREAK, s)),
            clip("photo.jpg", 0, Edits.PHOTO, Effect(EffectKind.VIVID, 0, Edits.PHOTO), transition = Transition(TransitionKind.BLUR, s), still = true),
        ), titles = listOf(Title("t", "Ciao «mare»", s, 3 * s, .5f, .8f)))
        export("misto", p)
    }

    @Test fun dueRiprese() {
        fun pair(layout: PairLayout, swapped: Boolean = false, from: Long) = clip("land.mp4", from, from + 2 * s, second = SecondView(f("portrait.mp4"), 0, layout, .75f, .3f, swapped))
        val p = VideoProject("d", "", listOf(pair(PairLayout.INSET, from = 0), pair(PairLayout.HALVES, from = 2 * s), pair(PairLayout.SECOND, from = 4 * s),
            pair(PairLayout.INSET, true, from = 6 * s), clip("land.mp4", 0, 2 * s)))
        export("riprese", p)
    }

    @Test fun soloUnTaglioNonRicomprime() {
        // col 1080p: per il 4K il taglio ricodifica il primo gruppo di fotogrammi, e il codificatore dell'emulatore non arriva al 4K
        val made = export("taglio", VideoProject("k", "", listOf(clip("land.mp4", 500_000, 2_500_000))))
        assertTrue(made.length() > 0)
    }

    @Test fun piuLeggero() {
        export("leggero4k", VideoProject("k", "", listOf(clip("k4.mp4", 0, 3 * s, Effect(EffectKind.FILM, 0, s)))), light = true)
    }

    @Test fun hdrDiventaSdr() {
        val p = VideoProject("h", "", listOf(clip("hdr.mp4", 0, 3 * s, Effect(EffectKind.GRAY, 0, s)), clip("land.mp4", 0, s)))
        val plan = net.maxeo.casadoc.video.ExportPlan.of(p, sources::info, false)!!
        assertTrue(plan.losesHdr)
        export("hdr", p)
    }

    @Test fun audio() {
        // parlato finto con rumore, pulito; poi la musica che si abbassa quando si parla
        val p = VideoProject("a", "", listOf(clip("talk.mp4", 0, 10 * s, sound = ClipSound(clean = true))), sounds = listOf(Sound("m", f("music.m4a"), 0, 0, 10 * s, 0f, true)))
        export("audio", p)
        export("audio-sporco", p.copy(clips = listOf(clip("talk.mp4", 0, 10 * s)), sounds = emptyList()))
        // la musica parte a 4 s dal suo secondo 1: deve abbassarsi solo col parlato fra 5 e 7 s
        export("audio-tardi", p.copy(clips = listOf(clip("talk.mp4", 0, 10 * s)), sounds = listOf(Sound("m", f("music.m4a"), 4 * s, s, 7 * s, 0f, true))))
        export("audio-voce", p.copy(clips = listOf(clip("talk.mp4", 0, 10 * s, sound = ClipSound(gain = -6f, voice = true))), sounds = emptyList()))
    }

    @Test fun annullare() {
        val p = VideoProject("x", "", listOf(clip("land.mp4", 0, 8 * s, Effect(EffectKind.GRAY, 0, 8 * s)), clip("portrait.mp4", 0, 8 * s)))
        try {
            export("annullato", p, cancelAt = 30)
            throw AssertionError("non si è fermato")
        } catch (e: CancellationException) {
            // niente resta a metà
            assertEquals(emptyList<String>(), out.listFiles().orEmpty().map { it.name }.filter { it.startsWith("annullato") })
        }
    }

    @Test fun dieciMinuti() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("long") != null)
        export("lungo", VideoProject("l", "", listOf(clip("long10.mp4", 0, 600 * s, Effect(EffectKind.SEPIA, 300 * s, 305 * s)))))
    }
}
