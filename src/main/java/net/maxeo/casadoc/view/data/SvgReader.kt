package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.UnreadableException
import net.maxeo.casadoc.view.ooxml.Metafile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/** Disegni svg, emf e wmf, anche compressi. Si mostrano come immagine: dentro un `<img>` il browser non esegue script e non chiama la rete. */
object SvgReader {
    private const val LIMIT = 50 shl 20

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = SvgSource(read(file), name)

    private fun read(file: Content): ByteArray {
        val bytes = try {
            file.stream().buffered().use { s ->
                s.mark(2)
                val packed = s.read() == 0x1f && s.read() == 0x8b
                s.reset()
                limited(if (packed) GZIPInputStream(s) else s)
            }
        } catch (e: IOException) {
            throw UnreadableException(tr(R.string.data_drawing_damaged), e)
        }
        Metafile.toSvg(bytes)?.let { return it.toByteArray() }
        if (!Regex("<([\\w-]+:)?svg[\\s>]").containsMatchIn(String(bytes, 0, minOf(bytes.size, 200_000), if (bytes.size > 1 && bytes[1] == 0.toByte()) Charsets.UTF_16LE else Charsets.UTF_8)))
            throw UnreadableException(tr(R.string.data_drawing_unreadable))
        return bytes
    }

    /** Tutto il flusso; un disegno compresso può gonfiarsi senza fine. */
    private fun limited(input: InputStream): ByteArray {
        val out = ByteArrayOutputStream()
        val piece = ByteArray(1 shl 16)
        while (true) {
            val n = input.read(piece)
            if (n < 0) return out.toByteArray()
            out.write(piece, 0, n)
            if (out.size() > LIMIT) throw UnreadableException(tr(R.string.data_drawing_too_large))
        }
    }
}

private class SvgSource(private val bytes: ByteArray, private val name: String) : PageSource() {
    override val info = PageInfo(Layout.CANVAS, "svg")

    override fun html(part: Int) = "<img class=\"drawing\" src=\"res/drawing\" alt=\"${Html.attribute(name)}\">"

    override fun resource(name: String) = if (name == "drawing") PageResource("image/svg+xml", bytes) else null
}
