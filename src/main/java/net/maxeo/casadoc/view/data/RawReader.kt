package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.format.FileTypes
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.PageSource
import net.maxeo.casadoc.view.text.CertificateReader
import net.maxeo.casadoc.view.text.HtmlSource
import net.maxeo.casadoc.view.text.TextReader
import java.io.File

/** Un file di tipo sconosciuto: se è testo si legge, altrimenti che cosa sembra, la misura, il testo che c'è dentro e i primi byte. */
object RawReader {
    private const val STEP = 4096
    private const val SHOWN = 16 * STEP
    private const val SEARCHED = 1 shl 20
    private const val MAX_WORDS = 300
    private val CERTIFICATES = setOf("cer", "crt", "der")

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource {
        val head = file.stream().use { s ->
            val b = ByteArray(minOf(file.size, SEARCHED.toLong()).toInt())
            var n = 0
            while (n < b.size) n += s.read(b, n, b.size - n).also { if (it < 0) return@use b.copyOf(n) }
            b
        }
        if (FileTypes.extensionOf(name) in CERTIFICATES) CertificateReader.binary(file)?.let { return it }
        if (head.isNotEmpty() && isText(head)) return TextReader.open(file, name)
        val html = page(head, file.size)
        return HtmlSource(1) { html }
    }

    // niente byte a zero e quasi nessun segno di controllo
    private fun isText(b: ByteArray) = FileTypes.looksLikeText(b) && (b[0] == 0xff.toByte() || b[0] == 0xfe.toByte() || b.count { it in 0..8 || it in 14..31 && it != 27.toByte() } <= b.size / 200)

    private fun page(b: ByteArray, size: Long): String {
        val kind = if (b.isEmpty()) tr(R.string.data_raw_empty) else if (b.all { it == 0.toByte() }) tr(R.string.data_raw_zeros) else Signatures.nameOf(b)
        val out = StringBuilder("<h2>").append(if (kind == null) tr(R.string.data_raw_unknown) else tr(R.string.data_raw_looks_like, kind)).append("</h2>").append(HtmlSource.facts(tr(R.string.common_size) to HtmlSource.size(size)))
        if (b.isEmpty()) return out.toString()
        val words = words(b)
        if (words.isNotEmpty()) out.append("<h3>${tr(R.string.data_raw_text_inside)}</h3><pre class=\"words\">").append(Html.text(words.joinToString("\n"))).append("</pre>")
        out.append("<h3>${tr(R.string.data_raw_first_bytes)}</h3>")
        val end = minOf(b.size, SHOWN)
        var closing = 0
        for (from in 0 until end step STEP) {
            if (from > 0) {
                out.append("<details class=\"more\"><summary>${tr(R.string.data_raw_show_more)}</summary>")
                closing++
            }
            out.append("<pre class=\"hex\">").append(Html.text(hex(b, from, minOf(end, from + STEP)))).append("</pre>")
        }
        repeat(closing) { out.append("</details>") }
        return out.toString()
    }

    private fun hex(b: ByteArray, from: Int, to: Int) = buildString {
        for (row in from until to step 8) {
            append("%04x  ".format(row))
            for (i in row until row + 8) append(if (i < to) "%02x ".format(b[i]) else "   ")
            append(' ')
            for (i in row until minOf(to, row + 8)) append(b[i].toInt().toChar().takeIf { it in ' '..'~' } ?: '·')
            append('\n')
        }
    }

    /** I pezzi di testo di almeno sei lettere, scritti un byte per lettera o due (come fa Windows), senza doppioni. */
    private fun words(b: ByteArray): Collection<String> {
        val out = LinkedHashSet<String>()
        val word = StringBuilder()
        var wide = false
        fun close() {
            val s = word.trim().toString()
            // tanti segni e poche lettere: byte che per caso si possono scrivere
            if (s.length >= 6 && s.count { it.isLetterOrDigit() || it == ' ' } * 4 >= s.length * 3 && s.any { it.isLetter() }) out += s
            word.setLength(0)
            wide = false
        }
        var i = 0
        while (i < b.size && out.size < MAX_WORDS) {
            val good = b[i] in 32..126
            // la prima lettera può essere un byte capitato lì: decide la seconda
            if (good && word.length <= 1) wide = b.getOrNull(i + 1) == 0.toByte()
            val fits = good && word.length < 500 && (!wide || b.getOrNull(i + 1) == 0.toByte())
            if (fits) word.append(b[i].toInt().toChar())
            else close()
            i += if (fits && wide) 2 else 1
        }
        close()
        return out
    }
}
