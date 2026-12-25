package net.maxeo.casadoc.edit.office

import net.maxeo.casadoc.R
import net.maxeo.casadoc.l10n.ShownProblem
import net.maxeo.casadoc.l10n.UiText

/** Un file, o un suo pezzo, che non si può modificare: [text] dice perché. */
class NotEditable(override val text: UiText) : Exception(), ShownProblem

/**
 * Scorre i segni di un XML UTF-8 sapendo a che byte stanno: per cambiarne un pezzo senza riscrivere il resto. Che sia scritto bene lo ha già
 * controllato il lettore vero, che ha aperto il file.
 */
class XmlCursor(private val b: ByteArray, var at: Int = 0) {
    enum class Kind { OPEN, CLOSE, EMPTY }

    var kind = Kind.OPEN
        private set

    /** Dove comincia il segno e dove finisce. */
    var start = 0
        private set
    val end get() = at
    private var nameEnd = 0

    /** Il nome col suo prefisso, come è scritto. */
    val name get() = String(b, nameStart, nameEnd - nameStart, Charsets.UTF_8)
    private val nameStart get() = if (kind == Kind.CLOSE) start + 2 else start + 1

    fun isNamed(name: ByteArray): Boolean = nameEnd - nameStart == name.size && name.indices.all { b[nameStart + it] == name[it] }

    /** Passa al prossimo segno, saltando testo, commenti e istruzioni; falso alla fine. */
    fun next(): Boolean {
        while (true) {
            while (at < b.size && b[at] != LT) at++
            if (at >= b.size - 1) return false
            start = at
            when (b[at + 1].toInt().toChar()) {
                '?' -> at = after("?>", at + 2)
                '!' -> at = if (starts("<!--")) after("-->", at + 4) else if (starts("<![CDATA[")) after("]]>", at + 9) else throw NotEditable(UiText(R.string.officeedit_unusual))
                else -> {
                    tag()
                    return true
                }
            }
        }
    }

    private fun tag() {
        val closing = b[at + 1] == SLASH
        at += if (closing) 2 else 1
        while (at < b.size && b[at] != GT && b[at] != SLASH && b[at] !in 0..32) at++
        nameEnd = at
        var quote: Byte = 0
        while (at < b.size && (quote != 0.toByte() || b[at] != GT)) {
            val c = b[at++]
            if (quote != 0.toByte()) {
                if (c == quote) quote = 0
            } else if (c == QUOTE || c == APOSTROPHE) quote = c
        }
        at++
        if (at > b.size) throw NotEditable(UiText(R.string.officeedit_unusual))
        kind = if (closing) Kind.CLOSE else if (b[at - 2] == SLASH) Kind.EMPTY else Kind.OPEN
    }

    fun attribute(name: String): String? = XmlText.attribute(String(b, start, at - start, Charsets.UTF_8), name)

    /** Salta fino a dopo la chiusura dell'elemento appena aperto, e dà dove comincia quella chiusura. */
    fun skip(): Int {
        if (kind == Kind.EMPTY) return at
        var depth = 1
        while (depth > 0) {
            if (!next()) throw NotEditable(UiText(R.string.officeedit_unusual))
            if (kind == Kind.OPEN) depth++ else if (kind == Kind.CLOSE) depth--
        }
        return start
    }

    private fun starts(s: String) = at + s.length <= b.size && s.indices.all { b[at + it] == s[it].code.toByte() }

    private fun after(s: String, from: Int): Int {
        at = from
        while (at < b.size) {
            if (starts(s)) return at + s.length
            at++
        }
        return b.size
    }

    private companion object {
        const val LT = '<'.code.toByte()
        const val GT = '>'.code.toByte()
        const val SLASH = '/'.code.toByte()
        const val QUOTE = '"'.code.toByte()
        const val APOSTROPHE = '\''.code.toByte()
    }
}

/** Un elemento con le posizioni dei suoi segni: comincia a [start], il contenuto va da [inner] a [innerEnd], finisce a [end]. */
class XmlSpan(val name: String, val parent: XmlSpan?, val order: Int, val start: Int, val inner: Int) {
    var innerEnd = inner
        internal set
    var end = inner
        internal set
    val children = ArrayList<XmlSpan>(2)

    /** Scritto `<nome/>`. */
    val isEmptyTag get() = innerEnd == inner && end == inner
    val ancestors get() = generateSequence(parent) { it.parent }

    fun child(name: String) = children.firstOrNull { it.name == name }

    fun descendants(): Sequence<XmlSpan> = children.asSequence().flatMap { sequenceOf(it) + it.descendants() }
}

/** Un XML intero come albero di [XmlSpan]. */
class XmlTree(val bytes: ByteArray) {
    /** Tutti gli elementi nell'ordine in cui si aprono: il numero è quello di `XmlNode.order`. */
    val all = ArrayList<XmlSpan>()

    init {
        XmlText.checkEncoding(bytes)
        val cursor = XmlCursor(bytes)
        // i nomi sono pochi e si ripetono
        val names = HashMap<String, String>()
        var open: XmlSpan? = null
        while (cursor.next()) {
            if (cursor.kind == XmlCursor.Kind.CLOSE) {
                val e = open ?: break
                e.innerEnd = cursor.start
                e.end = cursor.end
                open = e.parent
                continue
            }
            val e = XmlSpan(cursor.name.let { names.getOrPut(it) { it } }, open, all.size, cursor.start, cursor.end)
            all += e
            open?.children?.add(e)
            if (cursor.kind == XmlCursor.Kind.OPEN) open = e
        }
        if (open != null || all.isEmpty()) throw NotEditable(UiText(R.string.officeedit_unusual))
    }

    fun raw(from: Int, to: Int) = String(bytes, from, to - from, Charsets.UTF_8)

    fun raw(e: XmlSpan) = raw(e.start, e.end)

    fun openTag(e: XmlSpan) = raw(e.start, e.inner)

    fun attribute(e: XmlSpan, name: String) = XmlText.attribute(openTag(e), name)

    /** Il testo di un elemento che contiene solo quello. */
    fun text(e: XmlSpan) = XmlText.decode(raw(e.inner, e.innerEnd))
}

object XmlText {
    private val REFERENCE = Regex("&(#x[0-9A-Fa-f]+|#[0-9]+|[a-z]+);")
    private val NAMED = mapOf("lt" to "<", "gt" to ">", "amp" to "&", "quot" to "\"", "apos" to "'")
    private val HIDDEN = Regex("<!--.*?-->|<\\?.*?\\?>", RegexOption.DOT_MATCHES_ALL)

    fun decode(raw: String): String {
        val from = raw.indexOf("<![CDATA[")
        if (from >= 0) {
            val to = raw.indexOf("]]>", from)
            return decode(raw.substring(0, from)) + raw.substring(from + 9, to) + decode(raw.substring(to + 3))
        }
        val text = (if ('<' in raw) HIDDEN.replace(raw, "") else raw).let { if ('\r' in it) it.replace("\r\n", "\n").replace('\r', '\n') else it }
        if ('&' !in text) return text
        return REFERENCE.replace(text) { m ->
            val name = m.groupValues[1]
            when {
                name.startsWith("#x") -> String(Character.toChars(name.drop(2).toInt(16)))
                name.startsWith("#") -> String(Character.toChars(name.drop(1).toInt()))
                else -> NAMED[name] ?: m.value
            }
        }
    }

    /** [text] da mettere fra due segni; i caratteri che l'XML non ammette si tolgono. */
    fun encode(text: String): String = buildString(text.length + 16) {
        var i = 0
        while (i < text.length) {
            val c = text.codePointAt(i)
            i += Character.charCount(c)
            when {
                c == '&'.code -> append("&amp;")
                c == '<'.code -> append("&lt;")
                c == '>'.code -> append("&gt;")
                c == '\r'.code -> append("&#13;")
                c < 0x20 && c != '\t'.code && c != '\n'.code || c in 0xD800..0xDFFF || c == 0xFFFE || c == 0xFFFF -> Unit
                else -> appendCodePoint(c)
            }
        }
    }

    /** L'attributo [name], col prefisso, del segno [tag]. */
    fun attribute(tag: String, name: String): String? = place(tag, name)?.let { decode(tag.substring(it.value)) }

    /** [tag] con l'attributo [name] che vale [value], o senza se è null. I valori che si scrivono qui non hanno bisogno di essere protetti. */
    fun with(tag: String, name: String, value: String?): String {
        val at = place(tag, name)
        if (at != null) return if (value != null) tag.replaceRange(at.value, value) else tag.substring(0, at.start).trimEnd() + tag.substring(at.value.last + 2)
        if (value == null) return tag
        val end = if (tag.endsWith("/>")) tag.length - 2 else tag.length - 1
        return "${tag.substring(0, end).trimEnd()} $name=\"$value\"${tag.substring(end)}"
    }

    // dove comincia un attributo e dove sta il suo valore, senza virgolette
    private class Place(val start: Int, val value: IntRange)

    private fun place(tag: String, name: String): Place? {
        var i = 1
        while (i < tag.length && !tag[i].isWhitespace() && tag[i] != '>') i++
        while (i < tag.length) {
            while (i < tag.length && tag[i].isWhitespace()) i++
            val from = i
            while (i < tag.length && tag[i] != '=' && tag[i] != '>' && !tag[i].isWhitespace()) i++
            val found = tag.substring(from, i)
            while (i < tag.length && tag[i] != '"' && tag[i] != '\'' && tag[i] != '>') i++
            if (i >= tag.length || tag[i] == '>') return null
            val close = tag.indexOf(tag[i], i + 1)
            if (close < 0) return null
            if (found == name) return Place(from, i + 1 until close)
            i = close + 1
        }
        return null
    }

    private val ENCODING = Regex("^<\\?xml[^>]*encoding\\s*=\\s*[\"']([^\"']+)")

    /** Le posizioni valgono solo in UTF-8, che è quello che scrivono tutti. */
    fun checkEncoding(bytes: ByteArray) {
        val head = String(bytes, 0, minOf(200, bytes.size), Charsets.ISO_8859_1).removePrefix("\u00EF\u00BB\u00BF")
        val encoding = ENCODING.find(head)?.groupValues?.get(1)?.uppercase() ?: "UTF-8"
        if ('\u0000' in head || encoding != "UTF-8" && encoding != "US-ASCII") throw NotEditable(UiText(R.string.officeedit_unusual))
    }
}
