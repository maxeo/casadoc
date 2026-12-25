package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.dict
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.name
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.texts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

class MergeSplitTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var work: File
    private val target get() = File(temp.root, "out.pdf")

    @Before fun folder() {
        work = temp.newFolder("work")
    }

    private fun merge(vararg files: File) = PdfTools.merge(files.map { PdfSource(it) }, target, work, Progress())
    private fun split(file: File, vararg groups: List<Int>, password: String = "") = PdfTools.split(PdfSource(file, password), groups.toList(), temp.newFolder(), work, Progress())
    private fun links(pdf: PDDocument) = pdf.pages.map { p -> p.cosObject.array(COSName.ANNOTS)?.dictionaries().orEmpty().mapNotNull { it.dictionary(COSName.A)?.array(COSName.D) } }
    private fun pageOf(pdf: PDDocument, page: COSBase?) = pdf.pages.indexOfFirst { it.cosObject === page }

    @Test fun mergesInOrder() {
        merge(SamplePdf("B", 2).save(temp.root), SamplePdf("A", 3).save(temp.root))
        PDDocument.load(target).use { assertEquals(listOf("B1", "B2", "A1", "A2", "A3"), texts(it)) }
        // gli appoggi di pdfbox non restano
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }

    @Test fun bookmarksAndLinksReachTheirOwnPages() {
        // la stessa destinazione, nei due PDF, è una pagina diversa
        val a = SamplePdf("A", 3).apply {
            destination("chapter", 2)
            link(0, "chapter")
            bookmark("Primo", 1)
        }.save(temp.root)
        val b = SamplePdf("B", 2).apply {
            destination("chapter", 1)
            link(0, "chapter")
            bookmark("Secondo", 0)
        }.save(temp.root)
        merge(a, b)
        PDDocument.load(target).use { pdf ->
            val found = links(pdf)
            assertEquals(2, pageOf(pdf, found[0].single().getObject(0)))
            assertEquals(4, pageOf(pdf, found[3].single().getObject(0)))
            val marks = pdf.documentCatalog.documentOutline.children().toList()
            assertEquals(listOf("Primo" to 1, "Secondo" to 3), marks.map { it.title to pageOf(pdf, it.cosObject.array(COSName.DEST)!!.getObject(0)) })
        }
    }

    @Test fun fieldsWithTheSameNameStayApart() {
        val a = SamplePdf("A", 1).apply { field("nome", "Uno", 0) }.save(temp.root)
        val b = SamplePdf("B", 1).apply { field("nome", "Due", 0) }.save(temp.root)
        merge(a, b)
        PDDocument.load(target).use { pdf ->
            val fields = pdf.documentCatalog.getAcroForm(null).fields
            assertEquals(listOf("nome" to "Uno", "nome_2" to "Due"), fields.map { it.fullyQualifiedName to it.valueAsString })
            // i riquadri sulle pagine sono quelli dei campi
            for ((i, f) in fields.withIndex()) assertTrue(f.widgets.single().cosObject === pdf.getPage(i).cosObject.array(COSName.ANNOTS)!!.getObject(0))
            assertEquals("/Helv 9 Tf 0 g", fields[1].cosObject.getString(COSName.DA))
        }
    }

    @Test fun hiddenLayersStayHidden() {
        val a = SamplePdf("A", 1).apply {
            val on = dict("Type" to name("OCG"), "Name" to COSString("vista"))
            val off = dict("Type" to name("OCG"), "Name" to COSString("nascosta"))
            pdf.documentCatalog.cosObject.setItem("OCProperties", dict("OCGs" to array(on, off), "D" to dict("BaseState" to name("OFF"), "ON" to array(on))) as COSBase)
        }.save(temp.root)
        merge(a, a)
        PDDocument.load(target).use { pdf ->
            val layers = pdf.documentCatalog.cosObject.dictionary(COSName.OCPROPERTIES)!!
            assertEquals(4, layers.array(COSName.OCGS)!!.size())
            assertEquals(listOf("nascosta", "nascosta"), layers.dictionary(COSName.D)!!.array(COSName.OFF)!!.dictionaries().map { it.getString(COSName.NAME) })
        }
    }

    private fun array(vararg x: COSDictionary) = com.tom_roush.pdfbox.cos.COSArray().apply { x.forEach { add(it as COSBase) } }

    @Test fun lockedPdfWantsItsPassword() {
        val plain = SamplePdf("A", 2).save(temp.root)
        val locked = File(temp.root, "locked.pdf")
        PdfTools.lock(PdfSource(plain), locked, "segreta", work, Progress())
        assertThrows(PdfPasswordException::class.java) { merge(plain, locked) }.let { assertFalse(it.wrong) }
        assertThrows(PdfPasswordException::class.java) { PdfTools.pages(PdfSource(locked, "altra"), work) }.let { assertTrue(it.wrong) }
        PdfTools.merge(listOf(PdfSource(plain), PdfSource(locked, "segreta")), target, work, Progress())
        PDDocument.load(target).use {
            assertFalse(it.isEncrypted)
            assertEquals(listOf("A1", "A2", "A1", "A2"), texts(it))
        }
    }

    @Test fun badFilesAreExplained() {
        val broken = File(temp.root, "broken.pdf").apply { writeBytes("%PDF-1.4\nniente di buono".toByteArray()) }
        assertThrows(CasadocException::class.java) { merge(broken, broken) }
        val cut = File(temp.root, "cut.pdf").apply { writeBytes(SamplePdf("A", 2).save(temp.root).readBytes().copyOf(200)) }
        assertThrows(CasadocException::class.java) { split(cut, listOf(0)) }
        assertThrows(CasadocException::class.java) { PdfTools.pages(PdfSource(SamplePdf("Z", 0).save(temp.root)), work) }
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }

    @Test fun splitsIntoGroups() {
        val a = SamplePdf("A", 7).apply { bookmark("Fine", 6) }.save(temp.root)
        val made = split(a, *PageRanges.every(3, 7).toTypedArray())
        assertEquals(listOf(listOf("A1", "A2", "A3"), listOf("A4", "A5", "A6"), listOf("A7")), made.map { f -> PDDocument.load(f).use(::texts) })
        // il segnalibro sta solo dove c'è la sua pagina
        assertEquals(listOf(0, 0, 1), made.map { f -> PDDocument.load(f).use { it.documentCatalog.documentOutline?.children()?.count() ?: 0 } })
    }

    @Test fun nothingOfTheOtherPagesIsLeft() {
        val a = SamplePdf("A", 4).apply {
            destination("far", 3)
            link(0, "far")
            destination("near", 1)
            link(0, "near")
            field("ovunque", "x", 0, 3)
            field("altrove", "y", 3)
            // un elenco di immagini in comune a tutte le pagine
            val shared = COSDictionary()
            for (i in 0..3) {
                val data = ByteArray(50_000).also { java.util.Random(i.toLong()).nextBytes(it) }
                shared.setItem("Im$i", stream(data, null, "Type" to name("XObject"), "Subtype" to name("Image")) as COSBase)
                pdf.getPage(i).cosObject.dictionary(COSName.RESOURCES)!!.setItem(COSName.XOBJECT, shared as COSBase)
                write(i, "q /Im$i Do Q")
            }
        }.save(temp.root)
        val made = split(a, listOf(0, 1)).single()
        assertTrue("${made.length()}", made.length() in 100_000..110_000)
        PDDocument.load(made).use { pdf ->
            assertEquals(listOf("A1", "A2"), texts(pdf))
            assertEquals(1, pageOf(pdf, links(pdf)[0].single().getObject(0)))
            val field = pdf.documentCatalog.getAcroForm(null).fields.single()
            assertEquals("ovunque", field.fullyQualifiedName)
            assertEquals(1, field.widgets.size)
            assertEquals(2, pdf.document.getObjectsByType(COSName.PAGE).size)
        }
    }

    @Test fun pagesKeepWhatTheyInherit() {
        val a = SamplePdf("A", 2).apply {
            val group = pdf.pages.cosObject
            for (p in pdf.pages) for (k in listOf(COSName.MEDIA_BOX, COSName.RESOURCES)) {
                group.setItem(k, p.cosObject.getItem(k))
                p.cosObject.removeItem(k)
            }
            group.setInt(COSName.ROTATE, 90)
        }.save(temp.root)
        PDDocument.load(split(a, listOf(1)).single()).use { pdf ->
            val p = pdf.getPage(0)
            assertEquals(90, p.rotation)
            assertEquals(595f, p.mediaBox.width, 1f)
            assertEquals(1, p.resources.fontNames.count())
        }
    }

    @Test fun piecesOfALockedPdfStayLocked() {
        val locked = File(temp.root, "locked.pdf")
        PdfTools.lock(PdfSource(SamplePdf("A", 2).save(temp.root)), locked, "segreta", work, Progress())
        for (f in split(locked, listOf(0), listOf(1), password = "segreta")) {
            assertTrue(PdfTools.traits(f).locked)
            assertEquals(1, PdfTools.pages(PdfSource(f, "segreta"), work))
        }
    }

    @Test fun limitsOfTheAuthorAreRespected() {
        val limited = File(temp.root, "limited.pdf")
        SamplePdf("A", 1).pdf.use { pdf ->
            pdf.protect(StandardProtectionPolicy("padrone", "", AccessPermission().apply { setCanModify(false) }).apply { encryptionKeyLength = 256 })
            pdf.save(limited)
        }
        assertTrue(assertThrows(PdfPasswordException::class.java) { PdfTools.unlock(PdfSource(limited), target, work, Progress()) }.owner)
        PdfTools.unlock(PdfSource(limited, "padrone"), target, work, Progress())
        PDDocument.load(target).use { assertFalse(it.isEncrypted) }
    }

    @Test fun canBeCancelled() {
        val a = SamplePdf("A", 50).save(temp.root)
        lateinit var progress: Progress
        var steps = 0
        progress = Progress { _, _, _ -> if (++steps == 20) progress.cancel() }
        assertThrows(CancellationException::class.java) { PdfTools.split(PdfSource(a), PageRanges.every(1, 50), temp.newFolder(), work, progress) }
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }
}
