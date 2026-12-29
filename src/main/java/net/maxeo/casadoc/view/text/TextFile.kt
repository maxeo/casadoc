package net.maxeo.casadoc.view.text

import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import net.maxeo.casadoc.content.Content
import net.maxeo.casadoc.content.fill

/**
 * Un file di testo diviso in parti di circa [PART] byte, che finiscono a fine riga: si legge una volta per l'indice e la codifica,
 * poi se ne tiene in memoria solo la parte che serve. Una riga lunghissima si spezza (vedi [startsInside]).
 */
internal class TextFile private constructor(val size: Long, private val stream: () -> InputStream) {
    constructor(file: Content) : this(file.size, { file.stream() })
    constructor(bytes: ByteArray) : this(bytes.size.toLong(), { bytes.inputStream() })

    val charset: Charset
    private var starts = LongArray(16)
    private var lines = LongArray(16)
    private val broken = HashSet<Int>()

    // cercare gli \r in ogni parte costa più che leggerla: si guarda una volta, facendo l'indice
    private var returns = false

    /** Quante parti ci sono: almeno una, anche se il file è vuoto. */
    var parts = 0
        private set

    init {
        val head = stream().use { s -> ByteArray(3).let { b -> b.copyOf(s.fill(b)) } }
        val wide = when {
            head.size >= 2 && head[0] == 0xff.toByte() && head[1] == 0xfe.toByte() -> Charsets.UTF_16LE
            head.size >= 2 && head[0] == 0xfe.toByte() && head[1] == 0xff.toByte() -> Charsets.UTF_16BE
            else -> null
        }
        val marked = head.size == 3 && head[0] == 0xef.toByte() && head[1] == 0xbb.toByte() && head[2] == 0xbf.toByte()
        cut(if (wide != null) 2 else if (marked) 3 else 0, 1, false)
        charset = if (wide != null) {
            indexWide(wide == Charsets.UTF_16LE)
            wide
        } else if (indexBytes() || marked) Charsets.UTF_8 else WINDOWS
        if (parts > 1 && starts[parts - 1] >= size) parts--
    }

    private fun cut(at: Long, line: Long, inside: Boolean) {
        if (parts == starts.size) {
            starts = starts.copyOf(parts * 2)
            lines = lines.copyOf(parts * 2)
        }
        starts[parts] = at
        lines[parts] = line
        if (inside) broken += parts
        parts++
    }

    /** Fa l'indice e dice se il testo è UTF-8: qualche byte rovinato in mezzo a molti giusti non cambia il giudizio. */
    private fun indexBytes(): Boolean {
        var line = 1L
        var good = 0L
        var bad = 0L
        var missing = 0
        var start = starts[0]
        each { at, x ->
            val follows = x and 0xc0 == 0x80
            if (missing > 0 && follows) {
                if (--missing == 0) good++
            } else {
                if (missing > 0) bad++
                missing = when (x) {
                    in 0..0x7f -> 0
                    in 0xc2..0xdf -> 1
                    in 0xe0..0xef -> 2
                    in 0xf0..0xf4 -> 3
                    else -> 0.also { bad++ }
                }
            }
            if (x == '\r'.code) returns = true
            if (x == '\n'.code) {
                line++
                if (at + 1 - start >= PART) {
                    start = at + 1
                    cut(start, line, false)
                }
            } else if (at - start >= LONGEST && !follows) {
                start = at
                cut(start, line, true)
            }
        }
        if (missing > 0 && good == 0L) bad++   // finisce a metà di un carattere: o è tagliato, o non è UTF-8
        return bad == 0L || good > bad * 10
    }

    private fun indexWide(little: Boolean) {
        var line = 1L
        var start = starts[0]
        var first = 0
        each { at, x ->
            if (at % 2 == 0L) first = x
            else {
                val c = (if (little) x shl 8 or first else first shl 8 or x).toChar()
                if (c == '\r') returns = true
                if (c == '\n') {
                    line++
                    if (at + 1 - start >= PART) {
                        start = at + 1
                        cut(start, line, false)
                    }
                } else if (at - 1 - start >= LONGEST && !c.isLowSurrogate()) {
                    start = at - 1
                    cut(start, line, true)
                }
            }
        }
    }

    private inline fun each(byte: (Long, Int) -> Unit) = stream().use { input ->
        val b = ByteArray(1 shl 16)
        var at = 0L
        while (true) {
            val n = input.read(b)
            if (n < 0) break
            for (i in 0 until n) {
                if (at >= starts[0]) byte(at, b[i].toInt() and 0xff)
                at++
            }
        }
    }

    private fun from(at: Long) = stream().apply {
        var left = at
        while (left > 0) left -= skip(left).also { if (it <= 0) return@apply }
    }

    /** Il testo di una parte, con gli a capo tutti uguali e senza quello in fondo. */
    fun text(part: Int): String {
        val from = starts[part]
        val b = ByteArray(((if (part + 1 < parts) starts[part + 1] else size) - from).toInt().coerceAtLeast(0))
        val n = from(from).use { f ->
            var n = 0
            while (n < b.size) {
                val x = f.read(b, n, b.size - n)
                if (x < 0) break
                n += x
            }
            n
        }
        val text = String(b, 0, n, charset)
        return (if (returns) newlines(text) else text).removeSuffix("\n")
    }

    /** Il numero della prima riga di una parte, da 1. */
    fun firstLine(part: Int) = lines[part]

    /** Se la parte comincia a metà di una riga. */
    fun startsInside(part: Int) = part in broken

    /** Tutto il testo, man mano. */
    fun reader(): BufferedReader = InputStreamReader(from(starts[0]), charset).buffered()

    /** Tutto il testo insieme: solo per i file che si è controllato che siano piccoli. */
    fun whole() = newlines(reader().use { it.readText() })

    companion object {
        const val PART = 200_000
        private const val LONGEST = 250_000
        val WINDOWS: Charset = Charset.forName("windows-1252")

        fun newlines(s: String) = if ('\r' in s) s.replace("\r\n", "\n").replace('\r', '\n') else s

        /** Un testo già in memoria: UTF-8 se lo è, altrimenti Windows-1252. */
        fun decode(b: ByteArray): String = try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString().removePrefix("\uFEFF")
        } catch (e: java.nio.charset.CharacterCodingException) {
            String(b, WINDOWS)
        }
    }
}
