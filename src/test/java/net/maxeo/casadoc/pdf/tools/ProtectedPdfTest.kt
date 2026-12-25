package net.maxeo.casadoc.pdf.tools

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.format.CasadocException
import net.maxeo.casadoc.pdf.Content
import net.maxeo.casadoc.pdf.Leaf
import net.maxeo.casadoc.pdf.Mark
import net.maxeo.casadoc.pdf.PdfEditing
import net.maxeo.casadoc.pdf.PdfForm
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.dict
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.name
import net.maxeo.casadoc.pdf.tools.SamplePdf.Companion.texts
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CancellationException

/** I PDF protetti nel visore: la copia da guardare, e quelle modificate, che restano protette com'erano. */
class ProtectedPdfTest {
    @get:Rule val temp = TemporaryFolder()
    private lateinit var work: File
    private val target get() = File(temp.root, "out.pdf")

    @Before fun folder() {
        work = temp.newFolder("work")
    }

    /** Si apre con «lettura»; «padrone» è la password dei permessi. */
    private fun sample(bits: Int = 256, aes: Boolean = true, user: String = "lettura", can: AccessPermission.() -> Unit = {}): File = SamplePdf("A", 3).run {
        field("nome", "Prova", 0)
        pdf.documentInformation.title = "Titolo"
        pdf.documentCatalog.cosObject.setItem("Metadata", stream("<x>chiaro</x>".toByteArray(), null, "Type" to name("Metadata"), "Subtype" to name("XML")) as com.tom_roush.pdfbox.cos.COSBase)
        pdf.protect(StandardProtectionPolicy("padrone", user, AccessPermission().apply(can)).apply {
            encryptionKeyLength = bits
            isPreferAES = aes
        })
        save(temp.root, "locked-$bits-$aes.pdf")
    }

    private fun read(file: File, password: String) = PdfTools.read(PdfSource(file, password), target, work, Progress())

    @Test fun copyToLookAtIsPlain() {
        val file = sample { setCanModify(false); setCanFillInForm(false); setCanModifyAnnotations(false) }
        val original = file.readBytes()
        val access = read(file, "lettura")
        assertFalse(access.edit || access.fill)
        assertTrue(read(file, "padrone").run { edit && fill })
        PDDocument.load(target).use { pdf ->
            assertFalse(pdf.isEncrypted)
            assertEquals(listOf("A1", "A2", "A3"), texts(pdf))
        }
        assertArrayEquals(original, file.readBytes())
        assertEquals(emptyList<String>(), work.list()!!.toList())
        val form = sample(128) { setCanModify(false); setCanFillInForm(true); setCanModifyAnnotations(false) }
        assertTrue(read(form, "lettura").run { !edit && fill })
    }

    @Test fun wrongPasswordAndCancelLeaveNothing() {
        val file = sample()
        assertTrue(assertThrows(PdfPasswordException::class.java) { read(file, "sbagliata") }.wrong)
        assertFalse(assertThrows(PdfPasswordException::class.java) { read(file, "") }.wrong)
        assertThrows(CancellationException::class.java) { PdfTools.read(PdfSource(file, "lettura"), target, work, Progress().also { it.cancel() }) }
        assertEquals(emptyList<String>(), work.list()!!.toList())
    }

    @Test fun editedCopyKeepsBothPasswordsAndPermissions() {
        val mark = Mark(0, 0, 0.2f, 0.2f, 0.1f, 0.1f, Content.Check(false))
        for ((bits, aes) in listOf(40 to false, 128 to false, 128 to true, 256 to true)) for (used in listOf("lettura", "padrone")) {
            val file = sample(bits, aes) { setCanPrint(false) }
            PdfEditing.edit(file, target, listOf(Leaf(2, 0), Leaf(0, 90)), listOf(mark), work, used)
            PdfTools.check(target, used, work)
            assertNotNull(runCatching { PDDocument.load(target) }.exceptionOrNull())
            assertFalse("Prova" in target.readBytes().decodeToString() || "Titolo" in target.readBytes().decodeToString())
            PDDocument.load(target, "lettura").use { pdf ->
                assertEquals("$bits $aes", listOf("A3", "A1"), texts(pdf))
                assertEquals("Titolo", pdf.documentInformation.title)
                assertEquals("Prova", pdf.documentCatalog.getAcroForm(null).fields.single().valueAsString)
                assertTrue(pdf.currentAccessPermission.run { !canPrint() && canModify() && !isOwnerPermission })
                assertEquals(PDDocument.load(file, "lettura").use { it.encryption.revision to it.encryption.length }, pdf.encryption.revision to pdf.encryption.length)
                assertTrue("chiaro" in pdf.documentCatalog.metadata.createInputStream().use { it.readBytes() }.decodeToString())
            }
            PDDocument.load(target, "padrone").use { assertTrue(it.currentAccessPermission.isOwnerPermission) }
        }
    }

    @Test fun whoCanOnlyReadCannotChange() {
        val file = sample { setCanModify(false); setCanFillInForm(false); setCanModifyAnnotations(false) }
        assertThrows(CasadocException::class.java) { PdfEditing.edit(file, target, listOf(Leaf(0, 0)), emptyList(), work, "lettura") }
        assertThrows(CasadocException::class.java) { PdfForm.fill(file, target, emptyMap(), emptyMap(), work, "lettura") }
        assertFalse(target.exists())
        // si apre senza password, ma con dei limiti
        val limited = sample(128, user = "") { setCanModify(false) }
        assertThrows(CasadocException::class.java) { PdfEditing.edit(limited, target, listOf(Leaf(0, 0)), emptyList(), work) }
    }

    @Test fun checkRefusesAPlainCopy() {
        assertThrows(CasadocException::class.java) { PdfTools.check(SamplePdf("A", 1).save(temp.root), "lettura", work) }
    }
}
