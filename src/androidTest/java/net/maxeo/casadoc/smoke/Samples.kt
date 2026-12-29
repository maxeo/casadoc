package net.maxeo.casadoc.smoke

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.media.MediaCodec
import android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** I file delle prove di fumo, inventati qui: ognuno ha un colore o una frase da ritrovare sullo schermo. */
internal object Samples {
    val PINK = Color.rgb(214, 20, 110)
    val GREEN = Color.rgb(0, 160, 70)
    val BLUE = Color.rgb(30, 40, 220)
    const val SENTENCE = "Settantadue castagne sul tavolo"
    const val BOOK = "Quaranta mirtilli nel cestino"

    /** Una pagina per ognuna di queste [phrases]. */
    fun words(file: File, phrases: List<String>) = file.also {
        val pdf = PdfDocument()
        phrases.forEachIndexed { i, phrase -> pdf.finishPage(pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, i + 1).create()).also { it.canvas.drawText(phrase, 40f, 200f, Paint().apply { textSize = 20f }) }) }
        file.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    /** Due pagine quasi tutte rosa. */
    fun pdf(file: File) = file.also {
        val pdf = PdfDocument()
        for (n in 1..2) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(595, 842, n).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawRect(30f, 30f, 565f, 700f, Paint().apply { color = PINK })
            page.canvas.drawText("$SENTENCE, pagina $n", 40f, 760f, Paint().apply { textSize = 20f })
            pdf.finishPage(page)
        }
        file.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    /**
     * Un modulo: nome, data, più righe, una casella e un campo di sola lettura; nella seconda pagina, girata di 90 gradi, uno senza niente scritto
     * accanto e la firma.
     */
    fun form(file: File) = file.also {
        PDFBoxResourceLoader.init(InstrumentationRegistry.getInstrumentation().targetContext)
        PDDocument().use { pdf ->
            val pages = List(2) { PDPage(PDRectangle.A4).also(pdf::addPage) }
            pages[1].rotation = 90
            val form = PDAcroForm(pdf)
            pdf.documentCatalog.acroForm = form
            form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
            fun PDTerminalField.at(page: PDPage, name: String, x: Float, y: Float, width: Float, height: Float) {
                partialName = name
                widgets[0].let {
                    it.rectangle = PDRectangle(x, y, width, height)
                    it.page = page
                    page.annotations = page.annotations + it
                }
                form.fields = form.fields + this
            }
            fun text(name: String, page: PDPage, y: Float, height: Float = 24f, change: PDTextField.() -> Unit = {}) = PDTextField(form).run {
                defaultAppearance = "/Helv 12 Tf 0 g"
                at(page, name, 60f, y, 300f, height)
                change()
            }
            text("fld_name", pages[0], 700f)
            text("fld_start", pages[0], 640f)
            text("fld_notes", pages[0], 540f, 60f) { isMultiline = true }
            text("fld_code", pages[0], 440f) { isReadOnly = true }
            PDCheckBox(form).run {
                at(pages[0], "fld_ok", 60f, 500f, 14f, 14f)
                val on = PDAppearanceStream(pdf).apply { bBox = PDRectangle(14f, 14f) }
                val off = PDAppearanceStream(pdf).apply { bBox = PDRectangle(14f, 14f) }
                widgets[0].cosObject.setItem(COSName.AP, COSDictionary().apply { setItem(COSName.N, COSDictionary().apply { setItem(COSName.getPDFName("Yes"), on); setItem(COSName.getPDFName("Off"), off) }) })
                widgets[0].setAppearanceState("Off")
            }
            text("fld_x", pages[1], 700f)
            PDSignatureField(form).at(pages[1], "fld_sign", 420f, 300f, 60f, 200f)
            PDPageContentStream(pdf, pages[0]).use { c ->
                for ((x, y, words) in listOf(Triple(60f, 728f, NAME), Triple(60f, 668f, START), Triple(60f, 604f, NOTES), Triple(82f, 503f, AGREE))) {
                    c.beginText()
                    c.setFont(PDType1Font.HELVETICA, 11f)
                    c.newLineAtOffset(x, y)
                    c.showText(words)
                    c.endText()
                }
            }
            // di traverso sul foglio: girata la pagina si legge diritto
            PDPageContentStream(pdf, pages[1]).use { c ->
                c.beginText()
                c.setFont(PDType1Font.HELVETICA, 11f)
                c.setTextMatrix(Matrix(0f, 1f, -1f, 0f, 415f, 300f))
                c.showText(SIGNER)
                c.endText()
            }
            pdf.save(file)
        }
    }

    const val NAME = "Nome e cognome"
    const val START = "Data di inizio"
    const val NOTES = "Note"
    const val AGREE = "Accetto le regole"
    const val SIGNER = "Firma di chi partecipa"

    /** Otto pagine più larghe che alte: su un telefono in piedi se ne vedono più di una insieme. */
    fun widePdf(file: File) = file.also {
        val pdf = PdfDocument()
        for (n in 1..WIDE) {
            val page = pdf.startPage(PdfDocument.PageInfo.Builder(842, 595, n).create())
            page.canvas.drawColor(Color.WHITE)
            page.canvas.drawRect(30f, 30f, 812f, 480f, Paint().apply { color = PINK })
            page.canvas.drawText("$SENTENCE, pagina $n", 40f, 540f, Paint().apply { textSize = 30f })
            pdf.finishPage(page)
        }
        file.outputStream().use(pdf::writeTo)
        pdf.close()
    }

    const val WIDE = 8

    fun photo(file: File) = file.also {
        val sheet = Bitmap.createBitmap(1200, 1200, Bitmap.Config.ARGB_8888)
        Canvas(sheet).drawColor(GREEN)
        file.outputStream().use { sheet.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        sheet.recycle()
    }

    /** Il più piccolo docx che Word accetta. */
    fun docx(file: File) = file.also {
        ZipOutputStream(file.outputStream()).use { zip ->
            fun entry(name: String, text: String) { zip.putNextEntry(ZipEntry(name)); zip.write("""<?xml version="1.0" encoding="UTF-8" standalone="yes"?>$text""".toByteArray()); zip.closeEntry() }
            entry("[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            entry("_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="r1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            entry("word/document.xml", """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>$SENTENCE</w:t></w:r></w:p></w:body></w:document>""")
        }
    }

    /** Un libro di una pagina, con dentro [BOOK]. */
    fun book(file: File) = file.also {
        file.writeText("""<?xml version="1.0"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"><description><title-info><book-title>Prova</book-title></title-info></description><body><section><p>$BOOK</p></section></body></FictionBook>""")
    }

    /** Tre secondi di blu, 320×240: basta il codificatore H.264 che ogni telefono ha. */
    fun video(file: File) = file.also {
        val (width, height) = 320 to 240
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        codec.configure(MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, COLOR_FormatYUV420Flexible)
            setInteger(MediaFormat.KEY_BIT_RATE, 300_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FRAMES / 3)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        try {
            val (r, g, b) = listOf(Color.red(BLUE), Color.green(BLUE), Color.blue(BLUE)).map { it / 255.0 }
            val planes = listOf(16 + 65.5 * r + 128.6 * g + 25 * b, 128 - 37.8 * r - 74.2 * g + 112 * b, 128 + 112 * r - 93.8 * g - 18.2 * b).map { it.toInt().toByte() }
            val info = MediaCodec.BufferInfo()
            var sent = 0
            var track = -1
            while (true) {
                if (sent <= FRAMES) codec.dequeueInputBuffer(10_000).takeIf { it >= 0 }?.let { i ->
                    if (sent < FRAMES) codec.getInputImage(i)!!.planes.forEachIndexed { p, plane ->
                        val (w, h) = if (p == 0) width to height else width / 2 to height / 2
                        for (y in 0 until h) for (x in 0 until w) plane.buffer.put(y * plane.rowStride + x * plane.pixelStride, planes[p])
                    }
                    codec.queueInputBuffer(i, 0, if (sent < FRAMES) width * height * 3 / 2 else 0, sent * 3_000_000L / FRAMES, if (sent < FRAMES) 0 else MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    sent++
                }
                val o = codec.dequeueOutputBuffer(info, 10_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (o >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) muxer.writeSampleData(track, codec.getOutputBuffer(o)!!, info)
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
            muxer.stop()
        } finally {
            codec.release()
            muxer.release()
        }
    }

    private const val FRAMES = 30
}
