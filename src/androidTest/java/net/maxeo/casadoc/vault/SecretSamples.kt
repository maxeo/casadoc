package net.maxeo.casadoc.vault

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import androidx.exifinterface.media.ExifInterface
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import net.maxeo.casadoc.audio.SpeechFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.Inflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.PI
import kotlin.math.sin

/** File inventati di ogni tipo, tutti con [word] nel nome e dentro: nel testo, nel titolo, nei dati della foto. */
class SecretSamples(private val folder: File, private val word: String) {
    private fun text(name: String, content: String) = File(folder, name).apply { writeText(content) }

    private fun zip(name: String, vararg parts: Pair<String, String>) = File(folder, name).also { f ->
        ZipOutputStream(f.outputStream()).use { z ->
            for ((path, content) in parts) {
                z.putNextEntry(ZipEntry(path))
                z.write(content.toByteArray())
            }
        }
    }

    private fun docx(name: String) = zip(name,
        "[Content_Types].xml" to """<?xml version="1.0"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""",
        "_rels/.rels" to """<?xml version="1.0"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""",
        "word/document.xml" to """<?xml version="1.0"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body><w:p><w:r><w:t>Lettera $word</w:t></w:r></w:p></w:body></w:document>""")

    private fun epub(name: String) = zip(name,
        "mimetype" to "application/epub+zip",
        "META-INF/container.xml" to """<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="b.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""",
        "b.opf" to """<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>$word</dc:title><dc:language>it</dc:language></metadata><manifest><item id="c" href="c.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="c"/></spine></package>""",
        "c.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>$word</title></head><body><p>Capitolo di $word</p></body></html>""")

    fun pdf(name: String, password: String? = null) = File(folder, name).also { f ->
        PDDocument().use { pdf ->
            pdf.documentInformation.title = word
            val page = PDPage().also(pdf::addPage)
            PDPageContentStream(pdf, page).use {
                it.beginText()
                it.setFont(PDType1Font.HELVETICA, 24f)
                it.newLineAtOffset(60f, 600f)
                it.showText("Pagina di $word")
                it.endText()
            }
            if (password != null) pdf.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 128 })
            pdf.save(f)
        }
    }

    private fun drawing(width: Int, height: Int, hue: Int) = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also {
        Canvas(it).run {
            drawColor(Color.HSVToColor(floatArrayOf(hue.toFloat(), 0.5f, 0.9f)))
            drawText(word, 40f, height / 2f, Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = width / 9f })
        }
    }

    private fun photo(name: String) = File(folder, name).also { f ->
        f.outputStream().use { drawing(1600, 1200, 200).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(f).run {
            setAttribute(ExifInterface.TAG_IMAGE_DESCRIPTION, word)
            setAttribute(ExifInterface.TAG_ARTIST, word)
            saveAttributes()
        }
    }

    // in fondo c'è un pezzo che i lettori saltano, con la parola
    private fun marked(f: File) = f.apply { appendBytes(byteArrayOf(0, 0, 0, (8 + word.length).toByte()) + "free$word".toByteArray()) }

    /** Dodici minuti: solo dei file lunghi si ricorda il punto. */
    private fun sound(name: String) = File(folder, name).also { f ->
        val rate = 16_000
        val pcm = ByteArray(rate * 2)
        for (i in 0 until rate) (sin(2 * PI * 330 * i / rate) * 8_000).toInt().let { pcm[i * 2] = it.toByte(); pcm[i * 2 + 1] = (it shr 8).toByte() }
        SpeechFile(f, 32_000).use { s ->
            repeat(720) { s.add(pcm, pcm.size, rate) }
            s.finish()
        }
        marked(f)
    }

    private fun video(name: String) = File(folder, name).also { f ->
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, 320, 240).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 400_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, 10)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }
        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val surface = codec.createInputSurface()
        codec.start()
        val muxer = MediaMuxer(f.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val info = MediaCodec.BufferInfo()
        var track = -1
        var written = 0
        fun drain(last: Boolean) {
            while (true) {
                val i = codec.dequeueOutputBuffer(info, if (last) 100_000 else 0)
                if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    track = muxer.addTrack(codec.outputFormat)
                    muxer.start()
                } else if (i >= 0) {
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        info.presentationTimeUs = written++ * 100_000L
                        muxer.writeSampleData(track, codec.getOutputBuffer(i)!!, info)
                    }
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                } else if (!last) return
            }
        }
        for (n in 0 until 60) {
            val c = surface.lockCanvas(null)
            c.drawColor(Color.HSVToColor(floatArrayOf(n * 6f, 0.6f, 0.8f)))
            surface.unlockCanvasAndPost(c)
            Thread.sleep(20)
            drain(false)
        }
        codec.signalEndOfInputStream()
        drain(true)
        codec.release()
        muxer.stop()
        muxer.release()
        surface.release()
        marked(f)
    }

    fun all(): List<File> = listOf(
        text("$word.txt", "Riga di $word\nin fondo\n"), text("$word.md", "# $word\n\n- [ ] prova di $word\n"), text("$word.csv", "nome;valore\n$word;12\n"),
        text("$word.html", "<html><head><title>$word</title></head><body><p>Pagina di $word</p></body></html>"),
        text("$word.eml", "From: a@example.org\r\nTo: b@example.org\r\nSubject: $word\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=x\r\n\r\n--x\r\nContent-Type: text/plain\r\n\r\nCiao $word\r\n--x\r\nContent-Type: text/plain; name=\"$word.txt\"\r\nContent-Disposition: attachment; filename=\"$word.txt\"\r\n\r\nallegato $word\r\n--x--\r\n"),
        docx("$word.docx"), epub("$word.epub"), pdf("$word.pdf"), pdf("$word-chiuso.pdf", PASSWORD), photo("$word.jpg"), photo("$word-2.jpg"), sound("$word.m4a"), video("$word.mp4"),
        zip("$word.zip", "$word.txt" to "dentro $word", "altro/$word.md" to "# $word"),
    )

    companion object {
        const val PASSWORD = "segno9"

        /** I file sotto [root] con [word], nel nome o nel contenuto: in UTF-8, UTF-16 e base64, anche dentro gli zip e i pezzi compressi. */
        fun find(root: File, word: String): List<String> {
            val wanted = listOf(word.toByteArray(), word.toByteArray(Charsets.UTF_16LE), word.toByteArray(Charsets.UTF_16BE)) +
                (0..2).map { shift -> java.util.Base64.getEncoder().encodeToString(ByteArray(shift) { 32 } + word.toByteArray()).drop(if (shift == 0) 0 else 4).dropLast(4).toByteArray() }
            return root.walkTopDown().filter { f -> word in f.name || f.isFile && runCatching { inside(f.readBytes(), wanted, 0) }.getOrDefault(false) }.map { it.relativeTo(root).path }.toList()
        }

        private fun has(b: ByteArray, w: ByteArray): Boolean {
            var i = 0
            outer@ while (i <= b.size - w.size) {
                if (b[i] != w[0]) {
                    i++
                    continue
                }
                for (k in 1 until w.size) if (b[i + k] != w[k]) {
                    i++
                    continue@outer
                }
                return true
            }
            return false
        }

        private fun inside(b: ByteArray, wanted: List<ByteArray>, depth: Int): Boolean {
            if (wanted.any { has(b, it) }) return true
            if (depth > 3 || b.size < 8) return false
            if (b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte()) runCatching {
                ZipInputStream(ByteArrayInputStream(b)).use { z ->
                    while (true) {
                        z.nextEntry ?: break
                        if (inside(z.readBytes(), wanted, depth + 1)) return true
                    }
                }
            }
            if (b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) runCatching { if (inside(GZIPInputStream(ByteArrayInputStream(b)).readBytes(), wanted, depth + 1)) return true }
            // i pezzi zlib, come quelli dei PDF e dei PNG
            for (i in 0 until b.size - 2) if (b[i] == 0x78.toByte() && ((0x78 shl 8) or (b[i + 1].toInt() and 0xff)) % 31 == 0) {
                val out = ByteArrayOutputStream()
                val inflater = Inflater()
                try {
                    inflater.setInput(b, i, b.size - i)
                    val piece = ByteArray(16 * 1024)
                    while (!inflater.finished() && out.size() < 2_000_000) {
                        val n = inflater.inflate(piece)
                        if (n == 0) break
                        out.write(piece, 0, n)
                    }
                } catch (e: java.util.zip.DataFormatException) {
                } finally {
                    inflater.end()
                }
                if (out.size() > word(wanted) && inside(out.toByteArray(), wanted, depth + 1)) return true
            }
            return false
        }

        private fun word(wanted: List<ByteArray>) = wanted[0].size
    }
}
