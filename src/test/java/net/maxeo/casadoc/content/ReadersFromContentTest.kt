package net.maxeo.casadoc.content

import net.maxeo.casadoc.archive.ArchivesTest
import net.maxeo.casadoc.archive.ManyEntriesTest
import net.maxeo.casadoc.media.MediaFilesTest
import net.maxeo.casadoc.photo.ContainerTest
import net.maxeo.casadoc.photo.PsdTest
import net.maxeo.casadoc.photo.SampleTest
import net.maxeo.casadoc.view.PageServerTest
import net.maxeo.casadoc.view.book.ComicReaderTest
import net.maxeo.casadoc.view.book.EpubReaderTest
import net.maxeo.casadoc.view.book.Fb2ReaderTest
import net.maxeo.casadoc.view.book.MobiReaderTest
import net.maxeo.casadoc.view.card.CalendarReaderTest
import net.maxeo.casadoc.view.card.ContactReaderTest
import net.maxeo.casadoc.view.card.InvoiceTest
import net.maxeo.casadoc.view.card.PassReaderTest
import net.maxeo.casadoc.view.card.ShortcutReaderTest
import net.maxeo.casadoc.view.card.SignedReaderTest
import net.maxeo.casadoc.view.card.TrackReaderTest
import net.maxeo.casadoc.view.cfb.CompoundFileTest
import net.maxeo.casadoc.view.data.DatabaseReaderTest
import net.maxeo.casadoc.view.data.FontReaderTest
import net.maxeo.casadoc.view.data.NotebookReaderTest
import net.maxeo.casadoc.view.data.RawReaderTest
import net.maxeo.casadoc.view.data.SvgReaderTest
import net.maxeo.casadoc.view.excel.ExcelPiecesTest
import net.maxeo.casadoc.view.excel.ExcelReaderTest
import net.maxeo.casadoc.view.excel.SheetSearchTest
import net.maxeo.casadoc.view.legacy.DocReaderTest
import net.maxeo.casadoc.view.legacy.PptReaderTest
import net.maxeo.casadoc.view.legacy.XlsReaderTest
import net.maxeo.casadoc.view.mail.MailReaderTest
import net.maxeo.casadoc.view.mail.MimeTest
import net.maxeo.casadoc.view.model.DrawingFilesTest
import net.maxeo.casadoc.view.model.GltfReaderTest
import net.maxeo.casadoc.view.model.MeshReadersTest
import net.maxeo.casadoc.view.model.PrintFilesTest
import net.maxeo.casadoc.view.odf.OdpReaderTest
import net.maxeo.casadoc.view.odf.OdsReaderTest
import net.maxeo.casadoc.view.odf.OdtReaderTest
import net.maxeo.casadoc.view.powerpoint.PptxSlideTest
import net.maxeo.casadoc.view.powerpoint.SlidePageTest
import net.maxeo.casadoc.view.powerpoint.chart.ChartsTest
import net.maxeo.casadoc.view.rtf.RtfReaderTest
import net.maxeo.casadoc.view.sheet.CsvSheetTest
import net.maxeo.casadoc.view.text.CertificateReaderTest
import net.maxeo.casadoc.view.text.TablesTest
import net.maxeo.casadoc.view.text.TextSearchTest
import net.maxeo.casadoc.view.text.TreeTest
import net.maxeo.casadoc.view.text.WebReaderTest
import net.maxeo.casadoc.view.word.WordDrawingTest
import net.maxeo.casadoc.view.word.WordLayoutTest
import net.maxeo.casadoc.view.word.WordReaderTest
import net.maxeo.casadoc.view.xps.XpsReaderTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.manipulation.Filter

/**
 * Le prove dei lettori rifatte da un contenuto che un file non è: il risultato dev'essere lo stesso. Chi aggiunge un lettore aggiunge qui la
 * sua classe di prove.
 */
class ReadersFromContentTest {
    private fun again(vararg classes: Class<*>) {
        var opened = 0
        val before = FileContents.make
        FileContents.make = {
            opened++
            HiddenContent(it)
        }
        val result = try {
            JUnitCore().run(Request.classes(*classes).filterWith(object : Filter() {
                override fun shouldRun(d: Description) = d.isSuite || "${d.testClass.simpleName}.${d.methodName}" !in WITH_FILE
                override fun describe() = "senza file"
            }))
        } finally {
            FileContents.make = before
        }
        assertEquals("", result.failures.joinToString("\n\n") { "${it.testHeader}: ${it.trace.lines().take(12).joinToString("\n")}" })
        assertTrue("nessuna prova", result.runCount >= classes.size)
        assertTrue("nessuna passa da un contenuto", opened >= classes.size)
    }

    @Test fun office() = again(WordReaderTest::class.java, WordLayoutTest::class.java, WordDrawingTest::class.java, ExcelReaderTest::class.java, ExcelPiecesTest::class.java, SheetSearchTest::class.java,
        PptxSlideTest::class.java,
        SlidePageTest::class.java, ChartsTest::class.java, OdtReaderTest::class.java, OdsReaderTest::class.java, OdpReaderTest::class.java, RtfReaderTest::class.java, XpsReaderTest::class.java)

    @Test fun oldOffice() = again(CompoundFileTest::class.java, DocReaderTest::class.java, XlsReaderTest::class.java, PptReaderTest::class.java)

    @Test fun booksAndTexts() = again(EpubReaderTest::class.java, Fb2ReaderTest::class.java, MobiReaderTest::class.java, ComicReaderTest::class.java, WebReaderTest::class.java,
        TreeTest::class.java, TablesTest::class.java, TextSearchTest::class.java, CertificateReaderTest::class.java, CsvSheetTest::class.java, PageServerTest::class.java)

    @Test fun cardsAndMail() = again(CalendarReaderTest::class.java, ContactReaderTest::class.java, InvoiceTest::class.java, PassReaderTest::class.java, ShortcutReaderTest::class.java,
        SignedReaderTest::class.java, TrackReaderTest::class.java, MailReaderTest::class.java, MimeTest::class.java)

    @Test fun dataAndModels() = again(DatabaseReaderTest::class.java, FontReaderTest::class.java, NotebookReaderTest::class.java, RawReaderTest::class.java, SvgReaderTest::class.java,
        DrawingFilesTest::class.java, GltfReaderTest::class.java, MeshReadersTest::class.java, PrintFilesTest::class.java)

    @Test fun photosMediaAndArchives() = again(ContainerTest::class.java, PsdTest::class.java, SampleTest::class.java, MediaFilesTest::class.java, ArchivesTest::class.java, ManyEntriesTest::class.java)

    private companion object {
        /** Quelle che un file lo vogliono davvero: il registro del database è un secondo file accanto. */
        val WITH_FILE = setOf("DatabaseReaderTest.readsEveryEncodingAndTheLog")
    }
}
