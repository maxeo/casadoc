package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.photo.decode.PhotoException
import net.maxeo.casadoc.l10n.UiText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PhotoPdfTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun pageTurnsLikeThePhoto() {
        val wide = PhotoPlace.of(2000, 1000)
        assertTrue(wide.pageWidth > wide.pageHeight)
        assertEquals(wide.pageWidth, wide.width, 0.01f)
        assertEquals(2f, wide.width / wide.height, 0.001f)
        assertEquals((wide.pageHeight - wide.height) / 2, wide.y, 0.01f)
        val tall = PhotoPlace.of(1500, 2000)
        assertTrue(tall.pageWidth < tall.pageHeight)
        assertTrue(tall.width <= tall.pageWidth && tall.height <= tall.pageHeight)
        // piccola: al centro, non sgranata
        PhotoPlace.of(100, 200).let {
            assertEquals(100f, it.width, 0.01f)
            assertEquals((it.pageWidth - 100) / 2, it.x, 0.01f)
        }
    }

    @Test fun onePagePerPhotoInOrder() {
        val sizes = mapOf("a" to (2000 to 1000), "b" to (900 to 1600), "c" to (50 to 50))
        val target = File(temp.root, "foto.pdf")
        val steps = ArrayList<Int>()
        PhotoPdf.write(listOf("b", "a", "c").map(::File), target, temp.root, { f -> sizes.getValue(f.name).let { (w, h) -> PhotoPdf.Jpeg("jpeg ${f.name}".toByteArray(), w, h) } }) { steps += it }
        assertEquals(listOf(0, 1, 2), steps)
        PDDocument.load(target).use { pdf ->
            assertEquals(3, pdf.numberOfPages)
            assertEquals(listOf(false, true, false), pdf.pages.map { it.mediaBox.width > it.mediaBox.height })
            // il JPEG entra com'è, senza ricodificarlo
            assertEquals(listOf("jpeg b", "jpeg a", "jpeg c"), pdf.pages.map { p -> p.resources.xObjectNames.single().let { n -> String(p.resources.getXObject(n).stream.cosObject.createRawInputStream().use { it.readBytes() }) } })
        }
    }

    @Test fun badPhotoIsNamed() {
        val e = assertThrows(CasadocException::class.java) { PhotoPdf.write(listOf(File("x")), File(temp.root, "a.pdf"), temp.root, { throw PhotoException(UiText.plain("no")) }) }
        assertTrue(e.message!!.contains("foto 1"))
    }
}
