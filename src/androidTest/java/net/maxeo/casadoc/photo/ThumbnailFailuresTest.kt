package net.maxeo.casadoc.photo

import android.graphics.Bitmap
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import net.maxeo.casadoc.files.Unfinished
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/** Una foto rovinata non ferma le altre miniature, si ricorda, e se il file cambia si riprova. */
class ThumbnailFailuresTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.cacheDir, "thumbnails")

    private fun marks() = folder.list().orEmpty().filterTo(HashSet()) { it.endsWith(Unfinished.MARK) }

    @Test fun damagedThenRepaired() = runBlocking {
        val photo = File(context.cacheDir, "${UUID.randomUUID()}.nef")
        try {
            val before = marks()
            photo.writeBytes(ByteArray(2_400_000) { intArrayOf(0xff, 0xd8, 0xff, 0xe0, 0, 4)[it % 6].toByte() })
            val from = SystemClock.elapsedRealtime()
            assertNull(Thumbnails.of(context, photo, 160))
            assertTrue("troppo tempo", SystemClock.elapsedRealtime() - from < 10_000)
            assertEquals("il fallimento resta scritto", 1, (marks() - before).size)
            photo.outputStream().use { Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 80, it) }
            assertNotNull("il file è cambiato", Thumbnails.of(context, photo, 160))
            assertEquals("riuscita: niente da ricordare", 1, (marks() - before).size)
        } finally {
            photo.delete()
        }
    }
}
