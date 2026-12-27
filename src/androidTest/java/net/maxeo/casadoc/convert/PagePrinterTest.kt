package net.maxeo.casadoc.convert

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import net.maxeo.casadoc.files.Progress
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Xml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Il PDF disegnato da una WebView che non si vede, chiusa come tutte le altre, e il lettore XML di Android, che non è quello del PC. */
@RunWith(AndroidJUnit4::class)
class PagePrinterTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test(timeout = 60_000) fun documentToPdf() {
        val folder = File(context.cacheDir, "printer-test").also { it.deleteRecursively(); it.mkdirs() }
        try {
            // due di fila: la prima chiude la rete, la seconda la trova già chiusa
            for (n in 1..2) {
                val source = File(folder, "prova$n.docx")
                ZipOutputStream(source.outputStream()).use { z ->
                    fun entry(name: String, text: String) { z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray()); z.closeEntry() }
                    entry("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
                    entry("_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
                    entry("word/document.xml", """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Prova di stampa</w:t></w:r></w:p></w:body></w:document>""")
                }
                PagePrinter.pdf(context, source, folder, Progress())
                assertTrue(File(folder, "prova$n.pdf").let { it.length() > 500 && it.readBytes().copyOf(4).decodeToString() == "%PDF" })
            }
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test(timeout = 20_000) fun doctypes() {
        assertEquals("due\u00a0parole", Xml.parse("<?xml version=\"1.0\"?><!DOCTYPE html PUBLIC \"-//W3C//DTD XHTML 1.1//EN\" \"http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd\" [<!ENTITY nbsp \"&#160;\">]><html>due&nbsp;parole</html>".byteInputStream()).text)
        assertEquals("ciao", Xml.parse("\ufeff<!DOCTYPE a [<!ENTITY e \"ciao\">]><a>&e;</a>".toByteArray(Charsets.UTF_16LE).inputStream()).text)
        assertThrows(UnreadableException::class.java) { Xml.parse("<!DOCTYPE a [<!ENTITY a \"aaaaaaaaaa\"><!ENTITY b \"&a;&a;&a;&a;&a;&a;\">]><a>&b;</a>".byteInputStream()) }
    }
}
