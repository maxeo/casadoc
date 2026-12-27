package net.maxeo.casadoc.view

import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.content.head
import net.maxeo.casadoc.format.FileKind
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.format.Reader
import net.maxeo.casadoc.view.book.ComicReader
import net.maxeo.casadoc.view.book.EpubReader
import net.maxeo.casadoc.view.book.Fb2Reader
import net.maxeo.casadoc.view.book.MobiReader
import net.maxeo.casadoc.view.card.CalendarReader
import net.maxeo.casadoc.view.card.ContactReader
import net.maxeo.casadoc.view.card.InvoiceReader
import net.maxeo.casadoc.view.card.PassReader
import net.maxeo.casadoc.view.card.ShortcutReader
import net.maxeo.casadoc.view.card.SignedReader
import net.maxeo.casadoc.view.card.TrackReader
import net.maxeo.casadoc.view.data.DatabaseReader
import net.maxeo.casadoc.view.data.FontReader
import net.maxeo.casadoc.view.data.NotebookReader
import net.maxeo.casadoc.view.data.RawReader
import net.maxeo.casadoc.view.data.SvgReader
import net.maxeo.casadoc.view.excel.ExcelReader
import net.maxeo.casadoc.view.legacy.DocReader
import net.maxeo.casadoc.view.legacy.PptReader
import net.maxeo.casadoc.view.legacy.XlsReader
import net.maxeo.casadoc.view.mail.MailReader
import net.maxeo.casadoc.view.model.ModelReader
import net.maxeo.casadoc.view.odf.OdpReader
import net.maxeo.casadoc.view.odf.OdsReader
import net.maxeo.casadoc.view.odf.OdtReader
import net.maxeo.casadoc.view.powerpoint.PowerPointReader
import net.maxeo.casadoc.view.rtf.RtfReader
import net.maxeo.casadoc.view.sheet.CsvSheet
import net.maxeo.casadoc.view.text.TextReader
import net.maxeo.casadoc.view.text.WebReader
import net.maxeo.casadoc.view.word.WordReader
import net.maxeo.casadoc.view.xps.XpsReader
import java.io.File

/** Quale lettore apre un file. Aggiungere un formato: una riga in [FileTypes], una voce di [Reader] e una riga qui. */
object Readers {
    /** Legge [file], che si chiama [name]; può metterci qualche secondo. */
    fun open(file: File, name: String, mime: String = ""): PageSource = open(file.content(), name, mime)

    fun open(file: Content, name: String, mime: String = ""): PageSource {
        val head = file.head(FileTypes.HEAD)
        if (FileTypes.kindOf(head, name, mime) != FileKind.PAGE) return RawReader.open(file, name)
        // le fatture elettroniche sono .xml come tanti altri: si riconoscono da dentro
        if (FileTypes.of(name, mime)?.extension == "xml" && InvoiceReader.matches(file)) return InvoiceReader.open(file, name)
        return when (FileTypes.readerOf(name, mime)) {
            Reader.WORD -> WordReader.open(file, name)
            Reader.EXCEL -> ExcelReader.open(file, name)
            Reader.POWERPOINT -> PowerPointReader.open(file, name)
            Reader.ODT -> OdtReader.open(file, name)
            Reader.ODS -> OdsReader.open(file, name)
            Reader.ODP -> OdpReader.open(file, name)
            Reader.RTF -> RtfReader.open(file, name)
            Reader.DOC -> DocReader.open(file, name)
            Reader.XLS -> XlsReader.open(file, name)
            Reader.PPT -> PptReader.open(file, name)
            Reader.XPS -> XpsReader.open(file, name)
            Reader.EPUB -> EpubReader.open(file, name)
            Reader.FB2 -> Fb2Reader.open(file, name)
            Reader.MOBI -> MobiReader.open(file, name)
            Reader.COMIC -> ComicReader.open(file, name)
            Reader.TEXT -> TextReader.open(file, name)
            Reader.WEB -> WebReader.open(file, name)
            Reader.MAIL -> MailReader.open(file, name)
            Reader.CONTACT -> ContactReader.open(file, name)
            Reader.CALENDAR -> CalendarReader.open(file, name)
            Reader.TRACK -> TrackReader.open(file, name)
            Reader.PASS -> PassReader.open(file, name)
            Reader.SIGNED -> SignedReader.open(file, name)
            Reader.SHORTCUT -> ShortcutReader.open(file, name)
            Reader.DATABASE -> DatabaseReader.open(file, name)
            Reader.NOTEBOOK -> NotebookReader.open(file, name)
            Reader.FONT -> FontReader.open(file, name)
            Reader.MODEL -> ModelReader.open(file, name)
            Reader.CSV -> CsvSheet.open(file, name)
            Reader.SVG -> SvgReader.open(file, name)
        }
    }
}
