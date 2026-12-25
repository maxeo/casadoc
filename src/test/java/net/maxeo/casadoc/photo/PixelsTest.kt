package net.maxeo.casadoc.photo

import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.photo.decode.Pixels
import net.maxeo.casadoc.photo.decode.Raster
import net.maxeo.casadoc.photo.decode.argb
import net.maxeo.casadoc.photo.decode.gray
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class PixelsTest {
    /** Ridotta mentre arriva, dall'alto o dal basso, è la media dei punti; all'orlo i gruppi sono più piccoli. */
    @Test fun reduction() {
        for (up in listOf(false, true)) {
            val p = Raster(5, 3, 6).fill {
                for (i in 0 until 3) (if (up) 2 - i else i).let { y ->
                    for (x in 0 until 5) row[x] = gray(x * 10 + y * 30)
                    put(y)
                }
            }
            assertEquals("3 × 2 di 5 × 3", "${p.width} × ${p.height} di ${p.sourceWidth} × ${p.sourceHeight}")
            assertArrayEquals(intArrayOf(gray(20), gray(40), gray(55), gray(65), gray(85), gray(100)), p.argb)
        }
        // il colore di ciò che è trasparente non conta
        val p = Raster(2, 1, 1).fill { row[0] = argb(0, 255, 255, 255); row[1] = argb(255, 10, 20, 30); put(0) }
        assertEquals(argb(128, 10, 20, 30), p.argb.single())
    }

    @Test fun limits() {
        assertThrows(PhotoException::class.java) { Raster(200_000, 200_000, 1000) }
        assertThrows(IOException::class.java) { Raster(0, 10, 1000) }
        // interrotta a metà si tiene, vuota no
        assertTrue(Raster(4, 4, 100).fill { put(0); throw IOException() }.partial)
        assertThrows(IOException::class.java) { Raster(4, 4, 100).fill { throw IOException() } }
    }

    @Test fun orientation() {
        // 1 2
        // 3 4
        // 5 6
        val p = Pixels(2, 3, intArrayOf(1, 2, 3, 4, 5, 6))
        val expected = mapOf(1 to listOf(1, 2, 3, 4, 5, 6), 2 to listOf(2, 1, 4, 3, 6, 5), 3 to listOf(6, 5, 4, 3, 2, 1), 4 to listOf(5, 6, 3, 4, 1, 2),
            5 to listOf(1, 3, 5, 2, 4, 6), 6 to listOf(5, 3, 1, 6, 4, 2), 7 to listOf(6, 4, 2, 5, 3, 1), 8 to listOf(2, 4, 6, 1, 3, 5))
        for ((exif, points) in expected) assertEquals("$exif", points, p.oriented(exif).argb.toList())
    }
}
