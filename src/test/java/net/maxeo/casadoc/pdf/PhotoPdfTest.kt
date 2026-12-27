package net.maxeo.casadoc.pdf

import com.tom_roush.pdfbox.pdmodel.PDDocument
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.pdf.tools.SamplePdf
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
        PhotoPdf.write(listOf("b", "a", "c").map { PhotoPage(File(it)) }, target, temp.root, { p -> sizes.getValue(p.file.name).let { (w, h) -> PhotoPdf.Sheet(PhotoPdf.Jpeg("jpeg ${p.file.name}".toByteArray(), w, h)) } }) { steps += it }
        assertEquals(listOf(0, 1, 2, 3), steps)
        PDDocument.load(target).use { pdf ->
            assertEquals(3, pdf.numberOfPages)
            assertEquals(listOf(false, true, false), pdf.pages.map { it.mediaBox.width > it.mediaBox.height })
            // il JPEG entra com'è, senza ricodificarlo
            assertEquals(listOf("jpeg b", "jpeg a", "jpeg c"), pdf.pages.map { p -> p.resources.xObjectNames.single().let { n -> String(p.resources.getXObject(n).stream.cosObject.createRawInputStream().use { it.readBytes() }) } })
        }
    }

    /** Una scansione riempie il foglio; uno scontrino ha la pagina della sua forma. */
    @Test fun scanFillsThePage() {
        fun size(w: Int, h: Int) = PhotoPlace.scan(w, h).let {
            assertEquals(listOf(0f, 0f, it.pageWidth, it.pageHeight), listOf(it.x, it.y, it.width, it.height))
            it.pageWidth.toInt() to it.pageHeight.toInt()
        }
        assertEquals(595 to 841, size(1660, 2339))
        assertEquals(841 to 595, size(2339, 1640))
        assertEquals(612 to 792, size(1700, 2200))
        assertEquals(210 to 841, size(500, 2000))
        assertEquals(595 to 595, size(900, 900))
    }

    /** Le pagine nuove vanno in fondo a quelle che c'erano. */
    @Test fun pagesAreAppended() {
        val base = File(temp.root, "base.pdf")
        val target = File(temp.root, "copia.pdf")
        fun read(p: PhotoPage) = PhotoPdf.Sheet(PhotoPdf.Jpeg(p.file.name.toByteArray(), 1000, 1414))
        PhotoPdf.write(listOf(PhotoPage(File("a")), PhotoPage(File("b"))), base, temp.root, ::read)
        val before = base.readBytes()
        PhotoPdf.write(listOf(PhotoPage(File("c"))), target, temp.root, ::read, PhotoPlace::scan, base)
        PDDocument.load(target).use { pdf ->
            assertEquals(listOf("a", "b", "c"), pdf.pages.map { p -> p.resources.xObjectNames.single().let { n -> String(p.resources.getXObject(n).stream.cosObject.createRawInputStream().use { it.readBytes() }) } })
        }
        assertTrue(before.contentEquals(base.readBytes()))
    }

    private fun marks(pdf: PDDocument) = pdf.pages.mapIndexed { i, p ->
        SamplePdf.texts(pdf)[i].ifEmpty { p.resources.xObjectNames.single().let { n -> String(p.resources.getXObject(n).stream.cosObject.createRawInputStream().use { it.readBytes() }) } }
    }

    private fun fake(p: PhotoPage) = PhotoPdf.Sheet(PhotoPdf.Jpeg(p.file.name.toByteArray(), 1000, 1414), at = if (p.scan) PhotoPlace.scan(1000, 1414) else null)

    /** Foto e pagine di altri PDF mescolate, girate e ripetute: l'ordine è quello scelto, e il testo resta testo. */
    @Test fun photosAndPdfPagesTogether() {
        val x = SamplePdf("x", 4).save(temp.root)
        val y = SamplePdf("y", 2).apply { pdf.getPage(1).rotation = 270 }.save(temp.root)
        val target = File(temp.root, "miste.pdf")
        val steps = ArrayList<Int>()
        val pages = listOf(PhotoPage(x, 90, index = 3), PhotoPage(File("foto"), 90), PhotoPage(y, 180, index = 1), PhotoPage(x, index = 0), PhotoPage(File("scan"), scan = true), PhotoPage(x, 180, index = 3, id = "copia"))
        PhotoPdf.write(pages, target, temp.root, ::fake) { steps += it }
        assertTrue(steps == steps.sorted() && steps.last() == pages.size)
        PDDocument.load(target).use { pdf ->
            assertEquals(listOf("x4", "foto", "y2", "x1", "scan", "x4"), marks(pdf))
            // la foto è già girata da chi la prepara
            assertEquals(listOf(90, 0, 90, 0, 0, 180), pdf.pages.map { it.rotation })
        }
    }

    /** In fondo a un PDF col suo modulo: quello di prima resta e quello che arriva si aggiunge. */
    @Test fun mixedPagesAreAppendedWithTheirForms() {
        val base = SamplePdf("b", 2).apply { field("nome", "prima", 0) }.save(temp.root)
        val more = SamplePdf("m", 3).apply { field("nome", "dopo", 1) }.save(temp.root)
        val before = base.readBytes()
        val target = File(temp.root, "copia.pdf")
        PhotoPdf.write(listOf(PhotoPage(File("foto")), PhotoPage(more, index = 1), PhotoPage(more, index = 0)), target, temp.root, ::fake, PhotoPlace::of, base)
        PDDocument.load(target).use { pdf ->
            assertEquals(listOf("b1", "b2", "foto", "m2", "m1"), marks(pdf))
            val fields = pdf.documentCatalog.getAcroForm(null).fields
            assertEquals(setOf("prima", "dopo"), fields.map { it.valueAsString }.toSet())
            assertEquals(2, fields.map { it.fullyQualifiedName }.toSet().size)
            assertEquals(listOf(1, 0, 0, 1, 0), pdf.pages.map { it.annotations.size })
        }
        assertTrue(before.contentEquals(base.readBytes()))
    }

    @Test fun badPhotoIsNamed() {
        val e = assertThrows(CasadocException::class.java) { PhotoPdf.write(listOf(PhotoPage(File("x"))), File(temp.root, "a.pdf"), temp.root, { throw PhotoException(UiText.plain("no")) }) }
        assertTrue(e.message!!.contains("foto 1"))
    }
}
