package net.maxeo.casadoc.view.mail

import net.maxeo.casadoc.view.cfb.i32
import net.maxeo.casadoc.view.cfb.u8
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset

/** L'RTF di Outlook, compresso con LZFu (MS-OXRTFCP). */
object CompressedRtf {
    private const val COMPRESSED = 0x75465a4c
    private const val PLAIN = 0x414c454d

    /** Quello che il dizionario ha già dentro all'inizio. */
    internal const val START = "{\\rtf1\\ansi\\mac\\deff0\\deftab720{\\fonttbl;}{\\f0\\fnil \\froman \\fswiss \\fmodern \\fscript \\fdecor MS Sans SerifSymbolArialTimes New RomanCourier" +
        "{\\colortbl\\red0\\green0\\blue0\r\n\\par \\pard\\plain\\f0\\fs20\\b\\i\\u\\tab\\tx"

    fun expand(data: ByteArray, limit: Int): ByteArray {
        if (data.size < 16) return ByteArray(0)
        if (data.i32(8) == PLAIN) return data.copyOfRange(16, data.size)
        if (data.i32(8) != COMPRESSED) return ByteArray(0)
        val window = ByteArray(4096)
        START.toByteArray(Charsets.ISO_8859_1).copyInto(window)
        var write = START.length
        val out = ByteArrayOutputStream()
        fun put(b: Byte) {
            out.write(b.toInt())
            window[write] = b
            write = (write + 1) % 4096
        }
        var at = 16
        while (at < data.size && out.size() < limit) {
            val flags = data.u8(at++)
            for (bit in 0 until 8) {
                if (flags shr bit and 1 == 0) {
                    if (at >= data.size) return out.toByteArray()
                    put(data[at++])
                } else {
                    if (at + 1 >= data.size) return out.toByteArray()
                    val from = data.u8(at) shl 4 or (data.u8(at + 1) shr 4)
                    val count = (data.u8(at + 1) and 0xf) + 2
                    at += 2
                    // il segno di fine: un rimando a dove si sta scrivendo
                    if (from == write) return out.toByteArray()
                    for (i in 0 until count) put(window[(from + i) % 4096])
                }
            }
        }
        return out.toByteArray()
    }
}

/** Il corpo tirato fuori dall'RTF di Outlook: la pagina web che c'era prima della conversione (MS-OXRTFEX) o, se non c'era, il testo. */
class RtfBody private constructor(private val data: ByteArray) {
    /** Che cosa vale nel gruppo in cui si è: si eredita nei gruppi dentro. */
    private class State(var skip: Boolean, var hidden: Boolean, var fonts: Boolean, var after: Int, var font: Int) {
        fun copy() = State(skip, hidden, fonts, after, font)
    }

    val html = String(data, 0, minOf(data.size, 2000), Charsets.ISO_8859_1).contains("\\fromhtml1")
    private val out = StringBuilder()
    private val bytes = ByteArrayOutputStream()
    private var base: Charset? = null
    private val charsets = HashMap<Int, Charset?>()
    private var state = State(skip = false, hidden = false, fonts = false, after = 1, font = -1)

    // quante lettere mancano da saltare dopo un \u, che si porta dietro come scriverla per chi non lo capisce
    private var replaced = 0
    val text: String get() = out.toString()

    private fun flush() {
        if (bytes.size() == 0) return
        out.append(String(bytes.toByteArray(), charsets[state.font] ?: base ?: LATIN))
        bytes.reset()
    }

    private fun letter(b: Int) {
        if (replaced > 0) replaced--
        else if (!state.skip && !state.hidden) bytes.write(b)
    }

    private fun put(s: String) {
        flush()
        if (!state.skip && !state.hidden) out.append(s)
    }

    private fun run() {
        val stack = ArrayList<State>()
        var at = 0
        while (at < data.size) {
            val c = data.u8(at++)
            when (c.toChar()) {
                '{' -> {
                    flush()
                    replaced = 0
                    if (stack.size < MAX_DEPTH) stack += state.copy() else return
                }
                '}' -> {
                    flush()
                    replaced = 0
                    state = stack.removeLastOrNull() ?: return
                }
                '\r', '\n' -> {}
                '\\' -> at = control(at)
                else -> letter(c)
            }
        }
        flush()
    }

    private fun control(from: Int): Int {
        var at = from
        if (at >= data.size) return at
        val c = data.u8(at).toChar()
        if (c !in 'a'..'z' && c !in 'A'..'Z') {
            at++
            when (c) {
                '\'' -> if (at + 1 < data.size) {
                    val high = Character.digit(data.u8(at), 16)
                    val low = Character.digit(data.u8(at + 1), 16)
                    at += 2
                    if (high >= 0 && low >= 0) letter(high shl 4 or low)
                }
                '\\', '{', '}' -> letter(c.code)
                '~' -> put("\u00a0")
                '_' -> put("\u2011")
                '\r', '\n' -> put("\n")
                // una destinazione che chi non la conosce deve saltare: qui serve solo quella con i pezzi di pagina
                '*' -> if (html && data.startsWith("\\htmltag", at)) {
                    flush()
                    state.skip = false
                } else if (!data.startsWith("\\fonttbl", at)) state.skip = true
            }
            return at
        }
        val start = at
        while (at < data.size && (data.u8(at).toChar() in 'a'..'z' || data.u8(at).toChar() in 'A'..'Z')) at++
        val word = String(data, start, at - start, Charsets.ISO_8859_1)
        val digits = at
        if (at < data.size && data.u8(at) == '-'.code) at++
        while (at < data.size && data.u8(at) in 48..57) at++
        val number = if (at > digits) String(data, digits, at - digits, Charsets.ISO_8859_1).toIntOrNull() else null
        if (at < data.size && data.u8(at) == 32) at++
        when (word) {
            "par", "line", "row", "sect", "page" -> put(if (html) "\r\n" else "\n")
            "tab", "cell" -> put("\t")
            "u" -> if (number != null) {
                put((number and 0xffff).toChar().toString())
                replaced = state.after
            }
            "uc" -> state.after = (number ?: 1).coerceIn(0, 10)
            "htmlrtf" -> {
                flush()
                state.hidden = number != 0
            }
            "ansicpg" -> base = MailCharsets.ofCodePage(number ?: 0)
            "f" -> {
                flush()
                state.font = number ?: 0
            }
            "fcharset" -> if (state.fonts) CODE_PAGES[number]?.let { charsets[state.font] = MailCharsets.ofCodePage(it) }
            "fonttbl" -> {
                state.skip = true
                state.fonts = true
            }
            "colortbl", "stylesheet", "info", "pict", "object", "header", "footer", "headerl", "headerr", "footerl", "footerr", "footnote", "fldinst", "filetbl", "listtable", "revtbl" -> state.skip = true
            "bin" -> at = minOf(at.toLong() + maxOf(0, number ?: 0), data.size.toLong()).toInt()
            "plain" -> flush()
            "lquote" -> put("‘")
            "rquote" -> put("’")
            "ldblquote" -> put("“")
            "rdblquote" -> put("”")
            "bullet" -> put("•")
            "endash" -> put("–")
            "emdash" -> put("—")
        }
        return at
    }

    private fun ByteArray.startsWith(s: String, at: Int) = at + s.length <= size && s.indices.all { u8(at + it) == s[it].code }

    companion object {
        private const val MAX_DEPTH = 10_000
        private val LATIN = Charset.forName("windows-1252")

        /** Dal tipo di caratteri di Windows alla sua codifica. */
        private val CODE_PAGES = mapOf(77 to 10000, 128 to 932, 129 to 949, 134 to 936, 136 to 950, 161 to 1253, 162 to 1254, 163 to 1258, 177 to 1255, 178 to 1256, 186 to 1257, 204 to 1251, 222 to 874, 238 to 1250)

        fun read(rtf: ByteArray) = RtfBody(rtf).apply { run() }
    }
}
