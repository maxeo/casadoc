package net.maxeo.casadoc.pdf

import android.os.Debug
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.cases.HardPdf
import net.maxeo.casadoc.content.HiddenContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Di un PDF lunghissimo si misurano solo le pagine che servono: la memoria nativa non deve crescere con la sua lunghezza. */
@RunWith(AndroidJUnit4::class)
class PdfPagesDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun long(check: (File) -> Unit) {
        val file = File(context.cacheDir, "pdf-pages-long-test.pdf")
        try {
            HardPdf.pages(file, 20_000, long = true)
            check(file)
        } finally {
            file.delete()
        }
    }

    private fun firstPages(pages: PdfPages, what: String) {
        assertEquals(20_000, pages.count)
        Runtime.getRuntime().gc()
        val before = Debug.getNativeHeapAllocatedSize()
        for (i in 0 until 50) assertNotNull("pagina $i", pages.size(i))
        val grown = Debug.getNativeHeapAllocatedSize() - before
        Log.i("PdfPages", "$what: 50 pagine misurate, nativa +${grown / 1024} kB")
        assertTrue("$what: nativa +${grown / 1024} kB", grown < 5L shl 20)
        // e un riquadro in fondo si disegna
        assertNotNull(pages.cut(19_999, 0f, 0f, 0.5f, 0.5f, 3072, screen = true))
    }

    @Test fun leMisureDellePrimePagine() = long { file -> PdfPages(file).use { firstPages(it, "file") } }

    @Test fun ancheSenzaUnFile() = long { file -> PdfPages(HiddenContent(file), context).use { firstPages(it, "senza file") } }
}
