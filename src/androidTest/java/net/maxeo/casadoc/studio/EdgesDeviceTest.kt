package net.maxeo.casadoc.studio

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.video.Clip
import net.maxeo.casadoc.video.Transition
import net.maxeo.casadoc.video.TransitionKind
import net.maxeo.casadoc.video.VideoProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** I fermi di dissolvenze e tendine nell'anteprima, letti a mano a mano invece che tutti prima. Le immagini sono inventate. */
@RunWith(AndroidJUnit4::class)
class EdgesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sources = Sources(context)
    private val folder = File(context.cacheDir, "edges-test").also { it.mkdirs() }
    private val out = File(context.filesDir, "studio-out").also { it.mkdirs() }
    private val s = 1_000_000L

    private fun photo(i: Int) = File(folder, "$i.png").also { f ->
        if (f.isFile) return@also
        val b = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.HSVToColor(floatArrayOf(i * 47f % 360, .8f, .9f)))
        c.drawCircle(60f + i * 25, 180f, 50f, Paint().apply { color = Color.WHITE })
        f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun project(n: Int) = VideoProject("bordi", "bordi", List(n) { i ->
        Clip("c$i", photo(i), 0, 2 * s, still = true, transition = if (i == 0) null else Transition(if (i % 2 == 0) TransitionKind.WIPE else TransitionKind.DISSOLVE, s))
    })

    /** Aprendo non si legge niente; poi i tagli vicini, dal più vicino, e spostandosi solo quelli nuovi. */
    @Test fun siLeggonoSoloQuelliVicini() {
        val read = ArrayList<File>()
        val montage = Montage(project(20), 640, 360, { f, t, pose -> read += f; Sources.frame(f, t, 640, 360, pose) }, { emptyList() }, { emptyList() }, true, sources::length, sources::aspect, sources::audio, sources::frameAt, live = true, edgesLater = true)
        montage.build()
        assertEquals(emptyList<File>(), read)
        fun all(at: Long) = generateSequence { montage.tend(at).takeIf { it != Montage.Tended.NOTHING } }.toList()
        assertEquals("taglio fra il pezzo 9 e il 10", listOf(Montage.Tended.SHOWN, Montage.Tended.SHOWN), all(20 * s).take(2))
        assertEquals(setOf(photo(9), photo(10)), read.take(2).toSet())
        assertEquals(2 * Montage.NEAR, read.size)
        assertTrue(all(20 * s).isEmpty())
        read.clear()
        all(22 * s)
        assertEquals("un taglio più in là", 2, read.size)
        montage.leave()
        assertTrue("chiuso non legge più", all(4 * s).isEmpty())
    }

    /** Coi fermi letti dopo si vede la stessa immagine, punto per punto, che leggendoli tutti prima. */
    @Test fun siVedeLaStessaImmagine() {
        val times = listOf(1800L, 2200, 3900, 16_100)
        previewFrames(project(10), "bordi-prima", times)
        previewFrames(project(10), "bordi-dopo", times, later = true)
        for (i in times.indices) {
            val (a, b) = listOf("prima", "dopo").map { BitmapFactory.decodeFile(File(out, "bordi-$it-$i.png").path) }
            assertTrue("istante ${times[i]}", a.sameAs(b))
        }
    }
}
