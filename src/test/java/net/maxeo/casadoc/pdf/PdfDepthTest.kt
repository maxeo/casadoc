package net.maxeo.casadoc.pdf

import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class PdfDepthTest {
    @get:Rule val temp = TemporaryFolder()

    /** Elenchi dentro elenchi a migliaia: è un file che non si legge, come gli altri rovinati. */
    @Test(timeout = 60_000) fun nestedListsAreADamagedFile() {
        val objects = listOf("<</Type/Catalog/Pages 2 0 R/X 4 0 R>>", "<</Type/Pages/Kids[3 0 R]/Count 1>>", "<</Type/Page/Parent 2 0 R/MediaBox[0 0 100 100]>>", "[".repeat(100_000) + "]".repeat(100_000))
        val text = StringBuilder("%PDF-1.4\n")
        val at = objects.mapIndexed { i, o -> text.length.also { text.append("${i + 1} 0 obj\n$o\nendobj\n") } }
        val xref = text.length
        text.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n").append(at.joinToString("") { "%010d 00000 n \n".format(it) })
        text.append("trailer\n<</Size ${objects.size + 1}/Root 1 0 R>>\nstartxref\n$xref\n%%EOF\n")
        val file = temp.newFile("a.pdf").apply { writeText(text.toString()) }
        assertThrows(IOException::class.java) { PdfText.read(file, temp.root) }
        assertThrows(IOException::class.java) { PdfForm.read(file, temp.root) }
    }
}
