package net.maxeo.casadoc.video.ready

import net.maxeo.casadoc.photo.similar.PhotoPrint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.random.Random

class AlikeTest {
    private fun print(seed: Int, graphic: Boolean): PhotoPrint {
        val r = Random(seed)
        return PhotoPrint(1600, 1200, 0, .5f, graphic, false, ByteArray(PhotoPrint.SIDE * PhotoPrint.SIDE).also(r::nextBytes), ByteArray(2 * PhotoPrint.COLORS * PhotoPrint.COLORS))
    }

    @Test fun theSameFileTwiceCountsOnceEvenForADrawing() {
        for (graphic in listOf(false, true)) {
            val extra = Alike.extra(mapOf(File("a.jpg") to print(1, graphic), File("b.jpg") to print(1, graphic), File("c.jpg") to print(2, graphic)))
            assertEquals(setOf(File("b.jpg")), extra)
        }
    }

    @Test fun differentPhotosAllStay() = assertTrue(Alike.extra((0 until 20).associate { File("$it.jpg") to print(it, false) }).isEmpty())
}
