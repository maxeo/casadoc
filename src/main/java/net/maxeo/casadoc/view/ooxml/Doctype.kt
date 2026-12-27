package net.maxeo.casadoc.view.ooxml

import java.io.BufferedInputStream
import java.io.InputStream

/**
 * Guarda il DOCTYPE prima del lettore XML. Quelli dei file veri dicono il tipo del documento, o danno un nome breve a un indirizzo o a un segno;
 * non passano quelli in cui un nome ne richiama altri o vale un testo lungo, con cui poche righe riempirebbero la memoria. Non tutti
 * i lettori XML dei telefoni hanno un limite loro.
 */
internal class Doctype private constructor(private val next: () -> Int) {
    private class Refused : Exception()

    private var c = next()

    private fun step() = c.also { c = next() }

    private fun spaces() {
        while (c == 32 || c in 9..13) step()
    }

    /** Va dopo [end]; alla fine del testo si ferma. */
    private fun after(end: String) {
        val last = StringBuilder()
        while (c >= 0) {
            last.append(step().toChar())
            if (last.length > end.length) last.deleteCharAt(0)
            if (last.contentEquals(end)) return
        }
    }

    private fun word(): String = buildString { while (c > 32 && c.toChar() !in "\"'<>[]%" && length < 1000) append(step().toChar()) }

    private fun quoted(): String {
        val quote = step()
        return buildString {
            while (c >= 0 && c != quote) {
                append(step().toChar())
                if (length > MAX_VALUE) throw Refused()
            }
            step()
        }
    }

    /** Il resto di una dichiarazione, coi suoi testi fra virgolette. */
    private fun rest(each: (String) -> Unit = {}) {
        while (c >= 0 && c != '>'.code) if (c == '"'.code || c == '\''.code) each(quoted()) else step()
        step()
    }

    private fun entity() {
        spaces()
        val parameter = c == '%'.code
        if (parameter) step()
        spaces()
        word()
        spaces()
        // SYSTEM e PUBLIC: quello che sta fuori non si legge mai
        if (c != '"'.code && c != '\''.code) return rest()
        val value = quoted()
        if (if (parameter) value.any { it in "<&%" } else CALL.containsMatchIn(value)) throw Refused()
        rest()
    }

    private fun subset() {
        while (true) {
            spaces()
            when (step()) {
                -1, ']'.code -> return
                '%'.code -> after(";")
                '<'.code -> if (c == '?'.code) after("?>") else {
                    step()
                    if (c == '-'.code) {
                        step()
                        step()
                        after("-->")
                    } else if (word() == "ENTITY") entity() else rest()
                }
                // non è scritto bene: lo dirà il lettore, ma senza provarci
                else -> throw Refused()
            }
        }
    }

    private fun prolog() {
        if (c == 0xfeff) step()
        while (true) {
            spaces()
            if (c != '<'.code) return
            step()
            when (step()) {
                '?'.code -> after("?>")
                '!'.code -> if (c == '-'.code) {
                    step()
                    step()
                    after("-->")
                } else {
                    while (c >= 0 && c != '['.code && c != '>'.code) if (c == '"'.code || c == '\''.code) quoted() else step()
                    return if (step() == '['.code) subset() else Unit
                }
                else -> return
            }
        }
    }

    companion object {
        private const val MAX_VALUE = 1000

        /** Oltre, prima dell'inizio vero non c'è un documento. */
        private const val MAX_PROLOG = 1 shl 20

        /** Richiama un altro nome; «&#38;#60;», il modo giusto di scrivere un segno riservato, no. */
        private val CALL = Regex("&(?!#)|&#(?:0*38|[xX]0*26);(?!#)")

        /** Vero se [text] si può dare al lettore. */
        fun allows(text: String): Boolean {
            var i = 0
            return allows { if (i < text.length) text[i++].code else -1 }
        }

        /** Come sopra; [input] torna all'inizio. */
        fun allows(input: BufferedInputStream): Boolean {
            input.mark(MAX_PROLOG + 8)
            val start = ByteArray(4)
            var n = 0
            while (n < 4) {
                val got = input.read(start, n, 4 - n)
                if (got < 0) break
                n += got
            }
            input.reset()
            // UTF-16, col segno in testa o senza
            val big = start[0] == 0xfe.toByte() && start[1] == 0xff.toByte() || start[0] == 0.toByte() && start[1] != 0.toByte()
            val little = start[0] == 0xff.toByte() && start[1] == 0xfe.toByte() || start[0] != 0.toByte() && start[1] == 0.toByte()
            var skip = if (start[0] == 0xef.toByte() && start[1] == 0xbb.toByte()) 3 else 0
            while (skip > 0) skip -= input.skip(skip.toLong()).toInt().coerceAtLeast(1)
            var read = 0
            val good = allows {
                if (read >= MAX_PROLOG) throw Refused()
                read += 2
                if (!big && !little) input.read().also { read-- }
                else {
                    val a = input.read()
                    val b = input.read()
                    if (b < 0) -1 else if (big) a * 256 + b else b * 256 + a
                }
            }
            input.reset()
            return good
        }

        private fun allows(next: () -> Int): Boolean = try {
            Doctype(next).prolog()
            true
        } catch (e: Refused) {
            false
        }
    }
}
