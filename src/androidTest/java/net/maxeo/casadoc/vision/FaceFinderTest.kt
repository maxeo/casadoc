package net.maxeo.casadoc.vision

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Il modello vero, con un volto disegnato: nel repository non ci sono fotografie di persone. */
@RunWith(AndroidJUnit4::class)
class FaceFinderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** Un volto alto [size] punti col centro in [x], [y]. */
    private fun Canvas.face(x: Float, y: Float, size: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        fun oval(dx: Float, dy: Float, w: Float, h: Float, color: Int) {
            p.color = color
            drawOval(RectF(x + (dx - w / 2) * size, y + (dy - h / 2) * size, x + (dx + w / 2) * size, y + (dy + h / 2) * size), p)
        }
        oval(0f, -.08f, .92f, 1.12f, 0xff3b2417.toInt())
        oval(0f, 0f, .76f, 1f, 0xffe0ac8a.toInt())
        for (side in listOf(-1, 1)) {
            oval(side * .17f, -.17f, .19f, .035f, 0xff3b2417.toInt())
            oval(side * .17f, -.08f, .16f, .075f, Color.WHITE)
            oval(side * .17f, -.08f, .07f, .075f, 0xff20140e.toInt())
        }
        oval(0f, .08f, .1f, .16f, 0xffc98f6d.toInt())
        oval(0f, .14f, .15f, .05f, 0xffb0765a.toInt())
        oval(0f, .27f, .27f, .08f, 0xffa8434a.toInt())
    }

    private fun picture(w: Int, h: Int, draw: Canvas.() -> Unit = {}) =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(0xff8fa3ad.toInt()); draw() } }

    private fun FaceBox.holds(x: Float, y: Float) = x in left..right && y in top..bottom

    @Test fun trovaIVoltiAlLoroPosto() = FaceFinder(context).use { finder ->
        val found = finder.find(picture(1600, 1200) { face(400f, 500f, 400f); face(1300f, 700f, 90f) })!!
        assertEquals("$found", 2, found.size)
        assertTrue("$found", found.any { it.holds(400f, 500f) } && found.any { it.holds(1300f, 700f) })
    }

    @Test fun inUnImmagineGrandeIRiquadriSonoNeiSuoiPunti() = FaceFinder(context).use { finder ->
        val found = finder.find(picture(6000, 4500) { face(4500f, 1500f, 900f) })!!
        assertEquals("$found", 1, found.size)
        assertTrue("$found", found[0].holds(4500f, 1500f) && found[0].bottom - found[0].top in 500f..1400f)
    }

    @Test fun trovaAncheUnPrimoPianoCheRiempieLaFoto() = FaceFinder(context).use { finder ->
        for (size in listOf(400f, 600f)) {
            val found = finder.find(picture(800, 800) { face(400f, 400f, size) })!!
            assertEquals("$size: $found", 1, found.size)
            assertTrue("$size: $found", found[0].holds(400f, 400f))
        }
    }

    @Test fun senzaVoltiNonNeInventaELImmagineRestaComE() = FaceFinder(context).use { finder ->
        for ((w, h) in listOf(1200 to 900, 1 to 1, 3000 to 5)) {
            val image = picture(w, h)
            assertEquals(emptyList<FaceBox>(), finder.find(image))
            assertFalse(image.isRecycled)
        }
    }

    @Test fun leggeAncheLeImmaginiDellaSchedaGraficaESiRiapre() {
        val image = picture(800, 800) { face(400f, 400f, 400f) }.copy(Bitmap.Config.HARDWARE, false)
        val finder = FaceFinder(context)
        assertEquals(1, finder.find(image)!!.size)
        finder.close()
        assertEquals(1, finder.find(image)!!.size)
        finder.close()
    }
}
