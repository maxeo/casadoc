package net.maxeo.casadoc.view.rtf

import java.io.InputStream

/** Divide un RTF in pezzi: gruppi, parole di controllo e byte di testo. Il file si legge man mano. */
internal class RtfTokens(private val input: InputStream) {
    enum class Kind {
        OPEN, CLOSE,

        /** Una parola di controllo, [word], col suo numero, se c'è. */
        WORD,

        /** Un byte di testo, [byte]. */
        BYTE,
        END,
    }

    var word = ""
        private set
    var number: Int? = null
        private set
    var byte = 0
        private set

    /** Quanti byte del file si sono letti. */
    var position = 0L
        private set

    private var pushed = -2
    private val letters = StringBuilder()

    fun next(): Kind {
        while (true) {
            when (val c = read()) {
                -1 -> return Kind.END
                '{'.code -> return Kind.OPEN
                '}'.code -> return Kind.CLOSE
                '\\'.code -> return control()
                '\r'.code, '\n'.code, 0 -> {}
                '\t'.code -> return word("tab", null)
                else -> return byte(c)
            }
        }
    }

    /** Salta [count] byte, quelli di un `\bin`. */
    fun skip(count: Long) {
        var left = count
        if (left > 0 && pushed != -2) left -= if (read() < 0) return else 1
        while (left > 0) {
            val n = input.skip(left)
            // alla fine di un file «skip» può dire zero: si prova a leggere
            if (n <= 0) {
                if (read() < 0) return
                left--
            } else {
                left -= n
                position += n
            }
        }
    }

    private fun control(): Kind {
        val c = read()
        if (c < 0) return Kind.END
        if (!letter(c)) return when (c.toChar()) {
            '\\', '{', '}' -> byte(c)
            '\'' -> byte((digit(read()) shl 4) or digit(read()))
            '\r', '\n' -> word("par", null)
            else -> word(c.toChar().toString(), null)
        }
        letters.setLength(0)
        var at = c
        while (letter(at)) {
            if (letters.length < MAX_WORD) letters.append(at.toChar())
            at = read()
        }
        val negative = at == '-'.code
        if (negative) at = read()
        var value: Long? = null
        while (at >= '0'.code && at <= '9'.code) {
            value = minOf((value ?: 0) * 10 + (at - '0'.code), Int.MAX_VALUE.toLong())
            at = read()
        }
        // lo spazio dopo la parola fa parte della parola
        if (at != ' '.code && at >= 0) pushed = at
        return word(letters.toString(), value?.let { if (negative) -it.toInt() else it.toInt() })
    }

    private fun word(name: String, value: Int?): Kind {
        word = name
        number = value
        return Kind.WORD
    }

    private fun byte(value: Int): Kind {
        byte = value and 0xFF
        return Kind.BYTE
    }

    private fun read(): Int {
        val c = if (pushed != -2) pushed.also { pushed = -2 } else return input.read().also { if (it >= 0) position++ }
        return c
    }

    private fun letter(c: Int) = c >= 'a'.code && c <= 'z'.code || c >= 'A'.code && c <= 'Z'.code

    companion object {
        private const val MAX_WORD = 32

        /** Il valore di una cifra esadecimale; 0 se non lo è. */
        fun digit(c: Int): Int = Character.digit(c, 16).coerceAtLeast(0)
    }
}
