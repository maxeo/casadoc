package net.maxeo.casadoc.view.data

import net.maxeo.casadoc.R
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.content
import net.maxeo.casadoc.l10n.Formats
import net.maxeo.casadoc.l10n.tr
import net.maxeo.casadoc.view.Html
import net.maxeo.casadoc.view.Layout
import net.maxeo.casadoc.view.PageInfo
import net.maxeo.casadoc.view.PageResource
import net.maxeo.casadoc.view.PageSource
import java.io.File

/** Un file di caratteri: come si chiama, una prova di scrittura e i caratteri che contiene. Una raccolta ne mostra uno per parte. */
object FontReader {
    private const val MAX_FACES = 10
    private const val MAX_CHARACTERS = 2000
    private val SIZES = listOf(13, 18, 26, 38, 54)

    /** Le lettere accentate della lingua dell'app. */
    private val accents get() = tr(R.string.data_font_accents)
    private val samples get() = listOf("ABCDEFGHIJKLMNOPQRSTUVWXYZ", "abcdefghijklmnopqrstuvwxyz", "0123456789", accents, ".,;:!? «» “” ’ ( ) [ ] & @ € % + − × = / *")

    fun open(file: File, name: String): PageSource = open(file.content(), name)

    fun open(file: Content, name: String): PageSource = Source(FontFile.faces(file), name.substringBeforeLast('.'))

    private class Source(faces: List<FontFace>, private val fallback: String) : PageSource() {
        private val faces = faces.take(MAX_FACES)
        private val names = this.faces.map { f -> f.table("name")?.let(FontNames::read).orEmpty() }
        private val characters = this.faces.map { f -> f.table("cmap")?.let(FontCharacters::read)?.filter(::visible) }
        private val shown = MAX_CHARACTERS / this.faces.size

        override val info = PageInfo(Layout.FLOW, "font", this.faces.indices.map(::title), script = true, warnings = listOfNotNull(
            tr(R.string.data_font_too_many, faces.size, MAX_FACES).takeIf { faces.size > MAX_FACES },
            characters.maxOfOrNull { it?.size ?: 0 }?.takeIf { it > shown }?.let { most ->
                tr(if (this.faces.size == 1) R.string.data_font_many_signs else R.string.data_fonts_many_signs, thousands(most), thousands(shown))
            },
        ))

        private fun title(i: Int): String = names[i].let { n ->
            n[FontNames.FULL] ?: listOfNotNull(n[FontNames.WIDE_FAMILY] ?: n[FontNames.FAMILY], n[FontNames.WIDE_STYLE] ?: n[FontNames.STYLE]).joinToString(" ").ifEmpty { fallback }
        }

        override fun html(part: Int): String = buildString {
            val codes = characters[part]
            val style = "style=\"font-family:'sample-$part',sans-serif\""
            append("<style>@font-face{font-family:'sample-$part';src:url('res/font-$part')}</style>")
            append("<h1>").append(Html.text(title(part))).append("</h1><p class=\"failed\" hidden>${tr(R.string.data_font_unusable)}</p>")
            details(names[part], codes)
            // un carattere di soli segni scriverebbe la frase con le lettere di un altro
            val has = codes?.toHashSet()
            if (has == null || 'a'.code in has || 'A'.code in has) {
                append("<h2>${tr(R.string.data_font_sample)}</h2><div class=\"sentences\" ").append(style).append('>')
                for (s in SIZES) append("<p style=\"font-size:${s}px\">").append(tr(R.string.data_font_sentence)).append("</p>")
                append("</div><div class=\"samples\" ").append(style).append('>')
                for (s in samples) append("<p>").append(Html.text(s)).append("</p>")
                append("</div>")
                val missing = if (has == null) "" else accents.filter { it.code !in has }
                if (missing.isNotEmpty()) append("<p class=\"missing\">").append(tr(R.string.data_font_missing, missing.toList().joinToString(" "))).append("</p>")
            } else append("<p class=\"missing\">${tr(R.string.data_font_symbols)}</p>")
            if (codes.isNullOrEmpty()) return@buildString
            append("<h2>").append(tr(R.string.data_font_characters, thousands(codes.size))).append("</h2><ul class=\"characters\">")
            for (c in codes.take(shown)) append("<li><span ").append(style).append('>').append(Html.text(String(Character.toChars(c)))).append("</span>").append("%04X".format(c)).append("</li>")
            append("</ul>")
        }

        private fun StringBuilder.details(n: Map<Int, String>, codes: List<Int>?) {
            val rows = listOf(
                R.string.data_font_family to (n[FontNames.WIDE_FAMILY] ?: n[FontNames.FAMILY]), R.string.data_font_style to (n[FontNames.WIDE_STYLE] ?: n[FontNames.STYLE]),
                R.string.data_font_version to n[FontNames.VERSION]?.removePrefix("Version ")?.substringBefore(';'), R.string.data_font_author to listOfNotNull(n[FontNames.DESIGNER], n[FontNames.MAKER]).distinct().joinToString(", ").ifEmpty { null },
                R.string.data_font_copyright to n[FontNames.COPYRIGHT], R.string.data_font_license to n[FontNames.LICENSE], R.string.data_font_terms to n[FontNames.LICENSE_LINK],
            ).filter { it.second != null }
            if (rows.isEmpty()) {
                append("<p class=\"missing\">${tr(R.string.data_font_anonymous)}</p>")
                return
            }
            append("<dl>")
            for ((label, value) in rows) {
                val text = Html.text(value!!)
                val link = if (label == R.string.data_font_terms) Html.link(value) else null
                append("<dt>").append(tr(label)).append("</dt><dd>")
                when {
                    link != null -> append("<a href=\"").append(link).append("\">").append(text).append("</a>")
                    // le licenze possono essere lunghe pagine
                    value.length > 300 -> append("<details><summary>").append(Html.text(value.take(120).substringBeforeLast(' '))).append("…</summary>").append(text).append("</details>")
                    else -> append(text)
                }
                append("</dd>")
            }
            append("</dl>")
        }

        override fun resource(name: String): PageResource? {
            val face = faces.getOrNull(name.removePrefix("font-").toIntOrNull() ?: return null) ?: return null
            return face.bytes()?.let { PageResource(face.type, it) }
        }

        // spazi, comandi e metà di coppie non si vedono
        private fun visible(c: Int) = when (Character.getType(c).toByte()) {
            Character.CONTROL, Character.FORMAT, Character.SURROGATE, Character.SPACE_SEPARATOR, Character.LINE_SEPARATOR, Character.PARAGRAPH_SEPARATOR -> false
            else -> true
        }

        private fun thousands(n: Int) = Formats.number(n.toLong())
    }
}
