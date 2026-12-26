package net.maxeo.casadoc.studio

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.ClipSound
import net.maxeo.casadoc.video.Effect
import net.maxeo.casadoc.video.EffectKind
import net.maxeo.casadoc.video.Overlay
import net.maxeo.casadoc.video.PairBorder
import net.maxeo.casadoc.video.PairLayout
import net.maxeo.casadoc.video.PairLook
import net.maxeo.casadoc.video.PairMove
import net.maxeo.casadoc.video.PairShape
import net.maxeo.casadoc.video.SecondView
import net.maxeo.casadoc.video.Title
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/** La striscia B esportata davvero. I campioni e i video fatti stanno dove dice [MontageDeviceTest]: si confrontano sul PC, fotogramma per fotogramma. */
@RunWith(AndroidJUnit4::class)
class OverlayDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val samples = File(context.filesDir, "studio-samples")
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val sources = Sources(context)
    private val s = 1_000_000L
    private val circle = PairLook(shape = PairShape.CIRCLE, border = PairBorder.NONE, x = .5f, y = .5f, size = .5f)

    private fun f(name: String) = File(samples, name).also { assumeTrue("manca $name", it.canRead()) }

    private fun export(name: String, p: VideoProject) {
        File(out, "$name.mp4").delete()
        val made = MontageExport(context, sources, p.copy(name = name), false, out).run(Progress { _, _, _ -> })
        val length = sources.length(made)
        Log.i("StudioTest", "$name: ${made.length()} byte, $length us")
        assertTrue("$name dura $length invece di ${p.length}", abs(length - p.length) < 300_000)
    }

    /** Un pezzo con un effetto, un altro dopo una dissolvenza, e una scritta: senza la striscia B. */
    private val base get() = VideoProject("b", "", listOf(
        Clip("a", f("A.mp4"), 0, 4 * s, effects = listOf(Effect(EffectKind.SEPIA, s, 3 * s))),
        Clip("c", f("C.mp4"), 0, 3 * s, transition = Transition(TransitionKind.DISSOLVE, s)),
    ), listOf(Title("t", "Sala", 0, 7 * s, .5f, .85f)))

    private fun over(look: PairLook = circle) = Overlay("o", f("B.mp4"), 2 * s, 0, 4 * s, look = look)

    @Test fun withAndWithout() {
        export("base", base)
        export("over", base.copy(overlays = listOf(over())))
        export("hidden", base.copy(overlays = listOf(over()), hiddenSecond = true))
    }

    /** Una ripresa a due camere e lo stesso video nella striscia B danno la stessa immagine. */
    @Test fun sameAsTwoCameras() {
        val clip = Clip("a", f("A.mp4"), 0, 6 * s)
        export("pair", VideoProject("p", "", listOf(clip.copy(second = SecondView(f("B.mp4"), 0, circle)))))
        export("pair-flat", VideoProject("p", "", listOf(clip), overlays = listOf(Overlay("o", f("B.mp4"), 0, 0, 6 * s, look = circle))))
    }

    @Test fun softAndStill() {
        val moves = listOf(PairMove(0, circle.copy(feather = 1f)), PairMove(s, circle.copy(opacity = .5f)), PairMove(2 * s, circle.copy(layout = PairLayout.HALVES, feather = 1f)),
            PairMove(3 * s, circle.copy(layout = PairLayout.SECOND)))
        export("soft", base.copy(overlays = listOf(over().copy(at = 0, moves = moves), Overlay("p", f("photo.jpg"), 5 * s, 0, 2 * s, still = true, look = circle.copy(shape = PairShape.SQUARE)))))
    }

    @Test fun offAndSounds() {
        export("only-second", base.copy(overlays = listOf(over()), hiddenFirst = true, mutedFirst = true))
        export("quiet-second", base.copy(overlays = listOf(over().copy(sound = ClipSound(muted = true))), mutedFirst = true))
    }
}
