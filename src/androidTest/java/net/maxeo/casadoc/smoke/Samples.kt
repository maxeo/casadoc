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
